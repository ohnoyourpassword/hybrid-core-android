from __future__ import annotations

import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient

from backend import main
from backend.models import Profile
from backend.store import ProfileStore


class ApiContractTests(unittest.TestCase):
    def test_subscription_import_list_refresh_delete_contract(self):
        with tempfile.TemporaryDirectory() as directory:
            original_store = main.store
            original_fetch = main.subscriptions.fetch
            test_store = ProfileStore(Path(directory) / "profiles.sqlite3")
            profile = Profile.create(
                "Example NL", "vless", "edge.example", 443,
                {"uuid": "11111111-1111-4111-8111-111111111111"},
                "tls", "tcp", {"server_name": "edge.example"}, {"type": "tcp"},
            )

            async def fake_fetch(url: str):
                return [profile]

            main.store = test_store
            main.subscriptions.fetch = fake_fetch
            try:
                with TestClient(main.app) as client:
                    imported = client.post("/api/subscriptions/import", json={"url": "https://subscription.example.net/token"})
                    self.assertEqual(imported.status_code, 200)
                    self.assertEqual(imported.json()["count"], 1)
                    subscription_id = imported.json()["subscription"]["id"]

                    profiles = client.get("/api/profiles")
                    self.assertEqual(profiles.status_code, 200)
                    self.assertEqual(profiles.json()["profiles"][0]["id"], profile.id)

                    subscriptions = client.get("/api/subscriptions")
                    self.assertEqual(subscriptions.status_code, 200)
                    self.assertEqual(subscriptions.json()["subscriptions"][0]["id"], subscription_id)

                    refreshed = client.post(f"/api/subscriptions/{subscription_id}/refresh")
                    self.assertEqual(refreshed.status_code, 200)

                    deleted = client.delete(f"/api/subscriptions/{subscription_id}")
                    self.assertEqual(deleted.status_code, 200)
                    self.assertEqual(client.get("/api/profiles").json()["profiles"], [])
            finally:
                main.store = original_store
                main.subscriptions.fetch = original_fetch

    def test_settings_api_rejects_invalid_engine_mode(self):
        with TestClient(main.app) as client:
            response = client.put("/api/settings", json={"settings": {"engine": {"mode": "unknown"}}})
            self.assertEqual(response.status_code, 422)

    def test_health_and_engine_routes(self):
        with TestClient(main.app) as client:
            self.assertEqual(client.get("/api/health").status_code, 200)
            engines = client.get("/api/engines")
            self.assertEqual(engines.status_code, 200)
            self.assertIn("sing-box", engines.json())
            self.assertIn("xray", engines.json())


if __name__ == "__main__":
    unittest.main()
