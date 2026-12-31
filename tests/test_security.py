from __future__ import annotations

import asyncio
import copy
import json
import socket
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock, patch

import httpcore
import httpx
from fastapi import HTTPException
from fastapi.testclient import TestClient

from backend import main
from backend.crypto import SecretBox, SecretError
from backend.models import Profile
from backend.service import (
    PinnedNetworkBackend,
    SubscriptionError,
    SubscriptionService,
)
from backend.settings import SettingsError, SettingsStore
from backend.store import ProfileStore


AUTH = {"Authorization": f"Bearer {main.API_TOKEN}"}
PUBLIC_RECORD = (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("93.184.216.34", 443))


def make_profile(name: str = "Example", server: str = "edge.example") -> Profile:
    return Profile.create(
        name,
        "vless",
        server,
        443,
        {"uuid": "11111111-1111-4111-8111-111111111111"},
        "tls",
        "tcp",
        {"server_name": server},
        {"type": "tcp"},
    )


class AuthenticationTests(unittest.TestCase):
    def test_business_routes_require_bearer_token(self):
        with tempfile.TemporaryDirectory() as directory:
            original_store = main.store
            original_settings = main.settings_store
            original_log = main.event_log
            store = ProfileStore(Path(directory) / "profiles.sqlite3")
            settings_store = SettingsStore(Path(directory) / "settings.json")
            main.store = store
            main.settings_store = settings_store
            main.event_log = Path(directory) / "events.jsonl"
            try:
                with TestClient(main.app) as client:
                    self.assertEqual(client.get("/api/health").status_code, 200)
                    self.assertEqual(client.get("/api/profiles").status_code, 401)
                    self.assertEqual(
                        client.get("/api/profiles", headers={"Authorization": "Bearer wrong"}).status_code,
                        401,
                    )
                    self.assertEqual(
                        client.get("/api/profiles", headers={"Authorization": "Basic abc"}).status_code,
                        401,
                    )
                    response = client.get("/api/profiles", headers=AUTH)
                    self.assertEqual(response.status_code, 200)
                    self.assertEqual(response.json(), {"profiles": []})
            finally:
                main.store = original_store
                main.settings_store = original_settings
                main.event_log = original_log


class SecretStorageTests(unittest.TestCase):
    def test_sqlite_does_not_store_plaintext_credentials_or_subscription_urls(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            store = ProfileStore(root / "profiles.sqlite3")
            profile = make_profile()
            url = "https://subs.example.net/path?token=SUPERSECRET"
            store.upsert_subscription(url, [profile])

            with sqlite3.connect(root / "profiles.sqlite3") as connection:
                payload = connection.execute("SELECT payload FROM profiles").fetchone()[0]
                stored_url = connection.execute("SELECT url FROM subscriptions").fetchone()[0]
            serialized = payload + stored_url
            self.assertNotIn("11111111-1111-4111-8111-111111111111", serialized)
            self.assertNotIn("SUPERSECRET", serialized)
            self.assertTrue(SecretBox.is_encrypted(payload))
            self.assertTrue(SecretBox.is_encrypted(stored_url))

            self.assertEqual(store.get(profile.id).credentials["uuid"], "11111111-1111-4111-8111-111111111111")
            subscription_id = ProfileStore.subscription_id(url)
            self.assertEqual(store.get_subscription_url(subscription_id), url)
            self.assertEqual((root / "secret.key").stat().st_mode & 0o777, 0o600)

    def test_legacy_plaintext_rows_are_migrated_on_open(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            db_path = root / "profiles.sqlite3"
            profile = make_profile()
            with sqlite3.connect(db_path) as connection:
                connection.execute("CREATE TABLE profiles (id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
                connection.execute(
                    "CREATE TABLE subscriptions (id TEXT PRIMARY KEY, url TEXT NOT NULL, display_name TEXT NOT NULL, updated_at TEXT NOT NULL)"
                )
                connection.execute(
                    "CREATE TABLE subscription_profiles (subscription_id TEXT NOT NULL, profile_id TEXT NOT NULL, PRIMARY KEY(subscription_id, profile_id))"
                )
                connection.execute(
                    "INSERT INTO profiles(id, payload) VALUES(?, ?)",
                    (profile.id, json.dumps(profile.to_dict())),
                )
                connection.execute(
                    "INSERT INTO subscriptions(id, url, display_name, updated_at) VALUES(?, ?, ?, ?)",
                    ("sub1", "https://subs.example.net/token", "subs.example.net", "2026-12-25T00:00:00+00:00"),
                )

            store = ProfileStore(db_path)
            self.assertEqual(store.get(profile.id).name, profile.name)
            self.assertEqual(store.get_subscription_url("sub1"), "https://subs.example.net/token")
            with sqlite3.connect(db_path) as connection:
                payload = connection.execute("SELECT payload FROM profiles").fetchone()[0]
                url = connection.execute("SELECT url FROM subscriptions").fetchone()[0]
            self.assertTrue(SecretBox.is_encrypted(payload))
            self.assertTrue(SecretBox.is_encrypted(url))
            self.assertNotIn("11111111-1111-4111-8111-111111111111", payload)

    def test_wrong_key_cannot_decrypt_data(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            box_a = SecretBox(root / "a.key")
            box_b = SecretBox(root / "b.key")
            token = box_a.encrypt_text("secret")
            with self.assertRaises(SecretError):
                box_b.decrypt_text(token)


class BackupSecurityTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.original_store = main.store
        self.original_settings = main.settings_store
        self.original_log = main.event_log
        main.event_log = self.root / "events.jsonl"

    def tearDown(self):
        main.store = self.original_store
        main.settings_store = self.original_settings
        main.event_log = self.original_log
        self.temporary.cleanup()

    def test_encrypted_backup_roundtrip_and_no_plaintext_secrets(self):
        key_path = self.root / "secret.key"
        source_store = ProfileStore(self.root / "source.sqlite3", SecretBox(key_path))
        source_settings = SettingsStore(self.root / "source-settings.json")
        profile = make_profile()
        url = "https://subs.example.net/path?token=SUPERSECRET"
        source_store.upsert_subscription(url, [profile])

        main.store = source_store
        main.settings_store = source_settings
        exported = asyncio.run(main.backup_export())

        self.assertEqual(exported["version"], 2)
        self.assertTrue(exported["encrypted"])
        self.assertEqual(exported["data"]["algorithm"], "fernet-v1")
        serialized = json.dumps(exported)
        self.assertNotIn("11111111-1111-4111-8111-111111111111", serialized)
        self.assertNotIn("SUPERSECRET", serialized)
        self.assertNotIn("edge.example", serialized)

        target_store = ProfileStore(self.root / "target.sqlite3", SecretBox(key_path))
        target_settings = SettingsStore(self.root / "target-settings.json")
        main.store = target_store
        main.settings_store = target_settings
        backup = copy.deepcopy(exported)
        backup["settings"] = {
            "engine": {"mode": "xray", "xray_domains": ["example.org"]},
            "dns": {"type": "https", "port": 8443},
        }
        result = asyncio.run(main.backup_import(main.BackupRequest(backup=backup)))

        self.assertEqual(result["status"], "imported")
        self.assertEqual(result["profiles"], 1)
        loaded = target_store.get(profile.id)
        self.assertIsNotNone(loaded)
        self.assertEqual(loaded.credentials["uuid"], "11111111-1111-4111-8111-111111111111")
        subscription_id = ProfileStore.subscription_id(url)
        self.assertEqual(target_store.get_subscription_url(subscription_id), url)
        self.assertEqual(target_settings.get()["engine"]["mode"], "xray")
        self.assertEqual(target_settings.get()["dns"]["type"], "https")
        self.assertEqual(target_settings.get()["dns"]["port"], 8443)

    def test_backup_with_another_key_is_rejected(self):
        source_store = ProfileStore(self.root / "source.sqlite3", SecretBox(self.root / "source.key"))
        source_store.upsert_many([make_profile()])
        main.store = source_store
        main.settings_store = SettingsStore(self.root / "source-settings.json")
        exported = asyncio.run(main.backup_export())

        target_store = ProfileStore(self.root / "target.sqlite3", SecretBox(self.root / "target.key"))
        main.store = target_store
        main.settings_store = SettingsStore(self.root / "target-settings.json")
        with self.assertRaises(HTTPException) as context:
            asyncio.run(main.backup_import(main.BackupRequest(backup=exported)))
        self.assertEqual(context.exception.status_code, 400)
        self.assertIn("расшифровать", context.exception.detail)
        self.assertEqual(target_store.list(), [])

    def test_import_rolls_back_data_when_settings_apply_fails(self):
        target_store = ProfileStore(self.root / "target.sqlite3", SecretBox(self.root / "secret.key"))
        old_profile = make_profile("Old", "old.example")
        new_profile = make_profile("New", "new.example")
        target_store.upsert_many([old_profile])
        settings_store = SettingsStore(self.root / "settings.json")
        main.store = target_store
        main.settings_store = settings_store

        backup = {
            "format": "hybrid-core-backup",
            "version": 2,
            "data": {
                "algorithm": "fernet-v1",
                "token": target_store.secrets.encrypt_json({"profiles": [new_profile.to_dict()]}),
            },
            "settings": {"engine": {"mode": "xray"}},
        }
        with patch.object(settings_store, "apply", side_effect=SettingsError("disk full")):
            with self.assertRaises(HTTPException) as context:
                asyncio.run(main.backup_import(main.BackupRequest(backup=backup)))
        self.assertEqual(context.exception.status_code, 400)
        self.assertIn("disk full", context.exception.detail)
        self.assertEqual([profile.id for profile in target_store.list()], [old_profile.id])
        self.assertEqual(settings_store.get()["engine"]["mode"], "sing-box")

    def test_legacy_plaintext_backup_is_still_imported_encrypted(self):
        target_store = ProfileStore(self.root / "target.sqlite3", SecretBox(self.root / "secret.key"))
        settings_store = SettingsStore(self.root / "settings.json")
        main.store = target_store
        main.settings_store = settings_store
        profile = make_profile()
        backup = {
            "format": "hybrid-core-backup",
            "version": 1,
            "data": {"profiles": [profile.to_dict()], "subscriptions": [], "subscription_profiles": []},
        }
        result = asyncio.run(main.backup_import(main.BackupRequest(backup=backup)))
        self.assertEqual(result["profiles"], 1)
        with sqlite3.connect(self.root / "target.sqlite3") as connection:
            payload = connection.execute("SELECT payload FROM profiles").fetchone()[0]
        self.assertTrue(SecretBox.is_encrypted(payload))
        self.assertNotIn("11111111-1111-4111-8111-111111111111", payload)


class PinnedSubscriptionNetworkTests(unittest.TestCase):
    def test_rebinding_between_validation_and_connect_is_rejected(self):
        calls: list[str] = []

        async def fake_resolve(host: str, port: int, socktype: int = socket.SOCK_STREAM):
            calls.append(host)
            if len(calls) == 1:
                return [PUBLIC_RECORD]
            raise SubscriptionError("DNS вернул приватный адрес")

        service = SubscriptionService()
        with patch("backend.service.resolve_public_addresses", side_effect=fake_resolve):
            asyncio.run(service._validate_url("https://rebind.example/sub"))
            with patch.object(httpcore.AnyIOBackend, "connect_tcp", new_callable=AsyncMock) as connect:
                with self.assertRaises(httpcore.ConnectError):
                    asyncio.run(PinnedNetworkBackend().connect_tcp("rebind.example", 443))
                connect.assert_not_awaited()
        self.assertEqual(calls, ["rebind.example", "rebind.example"])

    def test_backend_connects_to_the_validated_ip_not_hostname(self):
        sentinel = object()
        with (
            patch("backend.service.resolve_public_addresses", new=AsyncMock(return_value=[PUBLIC_RECORD])),
            patch.object(httpcore.AnyIOBackend, "connect_tcp", new_callable=AsyncMock, return_value=sentinel) as connect,
        ):
            result = asyncio.run(PinnedNetworkBackend().connect_tcp("https.example", 443))
        self.assertIs(result, sentinel)
        connect.assert_awaited_once()
        self.assertEqual(connect.await_args.kwargs["host"], "93.184.216.34")
        self.assertEqual(connect.await_args.kwargs["port"], 443)

    def test_network_failures_are_reported_as_subscription_errors(self):
        service = SubscriptionService(timeout=0.5)
        with patch("backend.service.resolve_public_addresses", new=AsyncMock(return_value=[PUBLIC_RECORD])):
            failing = httpx.MockTransport(lambda request: (_ for _ in ()).throw(httpx.ConnectError("offline")))
            with self.assertRaises(SubscriptionError) as context:
                asyncio.run(SubscriptionService(transport=failing).fetch("https://subs.example.net/sub"))
            self.assertIn("Ошибка загрузки подписки", str(context.exception))

            server_error = httpx.MockTransport(lambda request: httpx.Response(503, text="unavailable"))
            with self.assertRaises(SubscriptionError):
                asyncio.run(SubscriptionService(transport=server_error).fetch("https://subs.example.net/sub"))

            oversized = httpx.MockTransport(lambda request: httpx.Response(200, content=b"x" * 64))
            with self.assertRaises(SubscriptionError) as oversize_context:
                asyncio.run(SubscriptionService(max_bytes=8, transport=oversized).fetch("https://subs.example.net/sub"))
            self.assertIn("превышает", str(oversize_context.exception))
        _ = service

    def test_default_fetch_transport_uses_pinned_backend(self):
        with (
            patch("backend.service.resolve_public_addresses", new=AsyncMock(return_value=[PUBLIC_RECORD])),
            patch.object(
                PinnedNetworkBackend,
                "connect_tcp",
                new=AsyncMock(side_effect=httpcore.ConnectError("blocked")),
            ) as connect,
        ):
            with self.assertRaises(SubscriptionError):
                asyncio.run(SubscriptionService(timeout=0.5).fetch("https://subs.example.net/sub"))
        connect.assert_awaited()
        self.assertEqual(connect.await_args.kwargs["host"], "subs.example.net")

    def test_successful_fetch_uses_injected_transport(self):
        payload = b"vless://11111111-1111-4111-8111-111111111111@edge.example:443?security=tls#Test"
        transport = httpx.MockTransport(lambda request: httpx.Response(200, content=payload))
        with patch("backend.service.resolve_public_addresses", new=AsyncMock(return_value=[PUBLIC_RECORD])):
            profiles = asyncio.run(SubscriptionService(transport=transport).fetch("https://subs.example.net/sub"))
        self.assertEqual(len(profiles), 1)
        self.assertEqual(profiles[0].name, "Test")


class PingEndpointTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.original_store = main.store
        self.store = ProfileStore(self.root / "profiles.sqlite3")
        main.store = self.store

    def tearDown(self):
        main.store = self.original_store
        self.temporary.cleanup()

    def test_ping_connects_to_validated_public_ip(self):
        profile = make_profile()
        self.store.upsert_many([profile])
        writer = MagicMock()
        writer.wait_closed = AsyncMock()
        with (
            patch("backend.main.resolve_public_addresses", new=AsyncMock(return_value=[PUBLIC_RECORD])),
            patch("backend.main.asyncio.open_connection", new=AsyncMock(return_value=(MagicMock(), writer))) as open_connection,
        ):
            result = asyncio.run(main.ping_profile(profile.id, timeout=1.0))
        self.assertTrue(result["reachable"])
        self.assertEqual(result["method"], "tcp_connect")
        open_connection.assert_awaited_once_with("93.184.216.34", 443)
        writer.close.assert_called_once()
        writer.wait_closed.assert_awaited_once()

    def test_ping_private_endpoint_never_connects(self):
        profile = make_profile(server="127.0.0.1")
        self.store.upsert_many([profile])
        with patch("backend.main.asyncio.open_connection", new_callable=AsyncMock) as open_connection:
            result = asyncio.run(main.ping_profile(profile.id, timeout=1.0))
        self.assertFalse(result["reachable"])
        self.assertEqual(result["method"], "tcp_connect")
        self.assertIn("локальные", result["error"])
        open_connection.assert_not_awaited()


class LogHandlingTests(unittest.TestCase):
    def test_tail_file_reads_large_file_in_blocks(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "events.jsonl"
            path.write_text("".join(f"line-{index}\n" for index in range(5000)), encoding="utf-8")
            self.assertEqual(main.tail_file(path, 3), ["line-4997", "line-4998", "line-4999"])
            self.assertEqual(main.tail_file(path, 1), ["line-4999"])
            self.assertEqual(main.tail_file(path, 0), [])

    def test_record_event_rotates_at_threshold(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            log_path = root / "events.jsonl"
            log_path.write_bytes(b"x" * (main.EVENT_LOG_MAX_BYTES + 1))
            with patch.object(main, "event_log", log_path):
                main.record_event("info", "after rotation")
            self.assertTrue((root / "events.jsonl.1").exists())
            content = log_path.read_text(encoding="utf-8").strip().splitlines()
            self.assertEqual(len(content), 1)
            self.assertEqual(json.loads(content[0])["message"], "after rotation")

    def test_logs_endpoint_returns_only_tail_of_large_logs(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            logs_dir = root / "runtime" / "logs"
            logs_dir.mkdir(parents=True)
            event_path = root / "events.jsonl"
            event_path.write_text("".join(f'{{"n":{i}}}\n' for i in range(3000)), encoding="utf-8")
            for name, prefix in (("sing-box", "sb"), ("xray", "xr"), ("sing-box-tun-adapter", "ad")):
                (logs_dir / f"{name}.log").write_text(
                    "".join(f"{prefix}-{i}\n" for i in range(3000)), encoding="utf-8"
                )
            original_root = main.ROOT
            original_log = main.event_log
            main.ROOT = root
            main.event_log = event_path
            try:
                with TestClient(main.app) as client:
                    response = client.get("/api/logs?limit=3", headers=AUTH)
            finally:
                main.ROOT = original_root
                main.event_log = original_log
            self.assertEqual(response.status_code, 200)
            payload = response.json()
            self.assertEqual(payload["events"], ['{"n":2997}', '{"n":2998}', '{"n":2999}'])
            self.assertEqual(payload["engines"]["sing-box"], ["sb-2997", "sb-2998", "sb-2999"])
            self.assertEqual(payload["engines"]["xray"], ["xr-2997", "xr-2998", "xr-2999"])
            self.assertEqual(payload["engines"]["sing-box-tun-adapter"], ["ad-2997", "ad-2998", "ad-2999"])


if __name__ == "__main__":
    unittest.main()
