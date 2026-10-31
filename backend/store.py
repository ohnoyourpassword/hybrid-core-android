from __future__ import annotations

import hashlib
import json
import sqlite3
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlsplit

from .models import Profile


class ProfileStore:
    def __init__(self, path: Path) -> None:
        self.path = path
        self.path.parent.mkdir(parents=True, exist_ok=True)
        try:
            self.path.parent.chmod(0o700)
        except OSError:
            pass
        with self._connect() as connection:
            connection.execute("CREATE TABLE IF NOT EXISTS profiles (id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
            connection.execute("CREATE TABLE IF NOT EXISTS subscriptions (id TEXT PRIMARY KEY, url TEXT NOT NULL, display_name TEXT NOT NULL, updated_at TEXT NOT NULL)")
            connection.execute("CREATE TABLE IF NOT EXISTS subscription_profiles (subscription_id TEXT NOT NULL, profile_id TEXT NOT NULL, PRIMARY KEY(subscription_id, profile_id), FOREIGN KEY(subscription_id) REFERENCES subscriptions(id) ON DELETE CASCADE, FOREIGN KEY(profile_id) REFERENCES profiles(id) ON DELETE CASCADE)")
        try:
            self.path.chmod(0o600)
        except OSError:
            pass

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self.path)
        connection.row_factory = sqlite3.Row
        connection.execute("PRAGMA foreign_keys = ON")
        return connection

    @staticmethod
    def subscription_id(url: str) -> str:
        return hashlib.sha256(url.encode("utf-8")).hexdigest()[:20]

    @staticmethod
    def subscription_label(url: str) -> str:
        parsed = urlsplit(url)
        return parsed.hostname or "Subscription"

    def upsert_many(self, profiles: list[Profile]) -> None:
        with self._connect() as connection:
            connection.executemany(
                "INSERT INTO profiles(id, payload) VALUES(?, ?) ON CONFLICT(id) DO UPDATE SET payload=excluded.payload",
                [(profile.id, json.dumps(profile.to_dict(), ensure_ascii=False)) for profile in profiles],
            )

    def upsert_subscription(self, url: str, profiles: list[Profile]) -> dict:
        subscription_id = self.subscription_id(url)
        updated_at = datetime.now(timezone.utc).isoformat()
        label = self.subscription_label(url)
        with self._connect() as connection:
            connection.execute(
                "INSERT INTO subscriptions(id, url, display_name, updated_at) VALUES(?, ?, ?, ?) "
                "ON CONFLICT(id) DO UPDATE SET url=excluded.url, display_name=excluded.display_name, updated_at=excluded.updated_at",
                (subscription_id, url, label, updated_at),
            )
            connection.executemany(
                "INSERT INTO profiles(id, payload) VALUES(?, ?) ON CONFLICT(id) DO UPDATE SET payload=excluded.payload",
                [(profile.id, json.dumps(profile.to_dict(), ensure_ascii=False)) for profile in profiles],
            )
            previous_ids = [row[0] for row in connection.execute(
                "SELECT profile_id FROM subscription_profiles WHERE subscription_id = ?", (subscription_id,)
            ).fetchall()]
            connection.execute("DELETE FROM subscription_profiles WHERE subscription_id = ?", (subscription_id,))
            connection.executemany(
                "INSERT OR IGNORE INTO subscription_profiles(subscription_id, profile_id) VALUES(?, ?)",
                [(subscription_id, profile.id) for profile in profiles],
            )
            if previous_ids:
                placeholders = ",".join("?" for _ in previous_ids)
                connection.execute(
                    f"DELETE FROM profiles WHERE id IN ({placeholders}) AND id NOT IN (SELECT profile_id FROM subscription_profiles)",
                    previous_ids,
                )
        return {"id": subscription_id, "name": label, "updated_at": updated_at, "count": len(profiles)}

    def list_subscriptions(self) -> list[dict]:
        with self._connect() as connection:
            rows = connection.execute(
                "SELECT s.id, s.display_name, s.updated_at, COUNT(sp.profile_id) AS profile_count "
                "FROM subscriptions s LEFT JOIN subscription_profiles sp ON sp.subscription_id=s.id "
                "GROUP BY s.id ORDER BY s.updated_at DESC"
            ).fetchall()
        return [
            {"id": row["id"], "name": row["display_name"], "updated_at": row["updated_at"], "profile_count": row["profile_count"]}
            for row in rows
        ]

    def get_subscription_url(self, subscription_id: str) -> str | None:
        with self._connect() as connection:
            row = connection.execute("SELECT url FROM subscriptions WHERE id = ?", (subscription_id,)).fetchone()
        return row["url"] if row else None

    def delete_subscription(self, subscription_id: str) -> bool:
        with self._connect() as connection:
            profile_ids = [row[0] for row in connection.execute(
                "SELECT profile_id FROM subscription_profiles WHERE subscription_id = ?", (subscription_id,)
            ).fetchall()]
            connection.execute("DELETE FROM subscription_profiles WHERE subscription_id = ?", (subscription_id,))
            cursor = connection.execute("DELETE FROM subscriptions WHERE id = ?", (subscription_id,))
            if profile_ids:
                placeholders = ",".join("?" for _ in profile_ids)
                connection.execute(
                    f"DELETE FROM profiles WHERE id IN ({placeholders}) AND id NOT IN (SELECT profile_id FROM subscription_profiles)",
                    profile_ids,
                )
            return cursor.rowcount > 0

    def get(self, profile_id: str) -> Profile | None:
        with self._connect() as connection:
            row = connection.execute("SELECT payload FROM profiles WHERE id = ?", (profile_id,)).fetchone()
        return Profile.from_dict(json.loads(row["payload"])) if row else None

    def list(self) -> list[Profile]:
        with self._connect() as connection:
            rows = connection.execute("SELECT payload FROM profiles ORDER BY rowid DESC").fetchall()
        return [Profile.from_dict(json.loads(row["payload"])) for row in rows]

    def export_data(self) -> dict:
        with self._connect() as connection:
            profile_rows = connection.execute("SELECT payload FROM profiles ORDER BY rowid").fetchall()
            subscription_rows = connection.execute("SELECT id, url, display_name, updated_at FROM subscriptions ORDER BY updated_at").fetchall()
            relation_rows = connection.execute("SELECT subscription_id, profile_id FROM subscription_profiles").fetchall()
        return {
            "version": 1,
            "profiles": [json.loads(row["payload"]) for row in profile_rows],
            "subscriptions": [dict(row) for row in subscription_rows],
            "subscription_profiles": [dict(row) for row in relation_rows],
        }

    def import_data(self, payload: dict) -> None:
        profiles = payload.get("profiles", [])
        subscriptions = payload.get("subscriptions", [])
        if not isinstance(profiles, list) or len(profiles) > 10000:
            raise ValueError("Некорректный список профилей в резервной копии")
        if not isinstance(subscriptions, list) or len(subscriptions) > 1000:
            raise ValueError("Некорректный список подписок в резервной копии")
        with self._connect() as connection:
            for item in profiles:
                profile = Profile.from_dict(item)
                connection.execute(
                    "INSERT INTO profiles(id, payload) VALUES(?, ?) ON CONFLICT(id) DO UPDATE SET payload=excluded.payload",
                    (profile.id, json.dumps(profile.to_dict(), ensure_ascii=False)),
                )
            for item in subscriptions:
                connection.execute(
                    "INSERT INTO subscriptions(id, url, display_name, updated_at) VALUES(?, ?, ?, ?) "
                    "ON CONFLICT(id) DO UPDATE SET url=excluded.url, display_name=excluded.display_name, updated_at=excluded.updated_at",
                    (item["id"], item["url"], item.get("display_name", "Subscription"), item.get("updated_at", datetime.now(timezone.utc).isoformat())),
                )
            for item in payload.get("subscription_profiles", []):
                connection.execute(
                    "INSERT OR IGNORE INTO subscription_profiles(subscription_id, profile_id) VALUES(?, ?)",
                    (item["subscription_id"], item["profile_id"]),
                )
