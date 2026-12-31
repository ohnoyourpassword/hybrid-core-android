from __future__ import annotations

import asyncio
import base64
import copy
import json
import unittest

from backend.config_builder import build_singbox_config, build_xray_config
from backend.parser import ProfileParseError, parse_profile, parse_subscription
from backend.service import SubscriptionError, SubscriptionService, resolve_public_addresses
from backend.settings import DEFAULT_SETTINGS, validate_settings


class ParserRegressionTests(unittest.TestCase):
    def vmess(self, payload: object) -> str:
        encoded = base64.urlsafe_b64encode(json.dumps(payload).encode()).decode().rstrip("=")
        return "vmess://" + encoded

    def test_non_object_vmess_does_not_crash_subscription(self):
        bad = self.vmess([])
        good = "vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Good"
        with self.assertRaises(ProfileParseError):
            parse_subscription(bad)
        profiles = parse_subscription(bad + "\n" + good)
        self.assertEqual([profile.name for profile in profiles], ["Good"])

    def test_invalid_vmess_aid_does_not_crash_subscription(self):
        bad = self.vmess(
            {
                "add": "example.com",
                "port": 443,
                "id": "11111111-1111-4111-8111-111111111111",
                "aid": [1],
            }
        )
        with self.assertRaises(ProfileParseError):
            parse_subscription(bad)

    def test_clash_malformed_options_are_skipped(self):
        text = """proxies:
  - {name: Bad, type: vless, server: bad.example, port: 443, uuid: 11111111-1111-4111-8111-111111111111, ws-opts: not-a-dict}
  - {name: Good, type: vless, server: good.example, port: 443, uuid: 11111111-1111-4111-8111-111111111111}
"""
        profiles = parse_subscription(text)
        self.assertEqual([profile.name for profile in profiles], ["Good"])


class ConfigRegressionTests(unittest.TestCase):
    def setUp(self):
        self.profile = parse_profile(
            "vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Test"
        )

    def test_ipv6_only_tun_has_no_empty_address(self):
        settings = copy.deepcopy(DEFAULT_SETTINGS)
        settings["tun"].update(
            {
                "enabled": True,
                "ipv4_address": "",
                "ipv6_address": "fdfe:dcba:9876::1/126",
            }
        )
        config = build_singbox_config(self.profile, settings=validate_settings(settings))
        self.assertEqual(config["inbounds"][0]["address"], ["fdfe:dcba:9876::1/126"])

    def test_xray_allow_lan_opens_socks_inbound(self):
        settings = copy.deepcopy(DEFAULT_SETTINGS)
        settings["proxy"].update({"allow_lan": True, "listen": "0.0.0.0"})
        settings["dns"]["enabled"] = False
        validated = validate_settings(settings)
        config = build_xray_config(self.profile, socks_port=validated["proxy"]["mixed_port"], settings=validated)
        inbound = config["inbounds"][0]
        self.assertEqual(inbound["listen"], "0.0.0.0")
        self.assertEqual(inbound["settings"]["ip"], "0.0.0.0")


class NetworkRegressionTests(unittest.TestCase):
    def test_http_subscription_is_rejected(self):
        service = SubscriptionService()
        with self.assertRaises(SubscriptionError):
            asyncio.run(service._validate_url("http://example.com/sub"))

    def test_private_ping_address_is_rejected(self):
        with self.assertRaises(SubscriptionError):
            asyncio.run(resolve_public_addresses("127.0.0.1", 80))


if __name__ == "__main__":
    unittest.main()
