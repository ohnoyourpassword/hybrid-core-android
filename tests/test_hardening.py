from __future__ import annotations

import asyncio
import ipaddress
import tempfile
import unittest
from pathlib import Path

from backend.parser import parse_subscription
from backend.service import SubscriptionError, SubscriptionService
from backend.settings import DEFAULT_SETTINGS, SettingsError, SettingsStore, validate_settings


class SubscriptionParserHardeningTests(unittest.TestCase):
    def test_clash_yaml_without_literal_dash_name_pattern(self):
        text = """proxies:\n  - {name: NL-1, type: vless, server: edge.example, port: 443, uuid: 11111111-1111-4111-8111-111111111111, network: tcp, tls: true}\n"""
        parsed = parse_subscription(text)
        self.assertEqual(len(parsed), 1)
        self.assertEqual(parsed[0].name, "NL-1")

    def test_subscription_with_multiple_uri_lines(self):
        text = "\n".join([
            "vless://11111111-1111-4111-8111-111111111111@one.example:443?security=tls#One",
            "trojan://secret@two.example:443?sni=two.example#Two",
        ])
        parsed = parse_subscription(text)
        self.assertEqual({item.protocol for item in parsed}, {"vless", "trojan"})


class SettingsHardeningTests(unittest.TestCase):
    def test_defaults_validate(self):
        validated = validate_settings({})
        self.assertEqual(validated["engine"]["mode"], "sing-box")

    def test_invalid_tun_address_rejected(self):
        with self.assertRaises(SettingsError):
            validate_settings({"tun": {"ipv4_address": "not-an-interface"}})

    def test_wrong_tun_address_family_rejected(self):
        with self.assertRaises(SettingsError):
            validate_settings({"tun": {"ipv4_address": "fd00::1/126"}})

    def test_tun_auto_redirect_requires_auto_route_when_enabled(self):
        with self.assertRaises(SettingsError):
            validate_settings({"tun": {"enabled": True, "auto_redirect": True, "auto_route": False}})

    def test_disabled_tun_may_have_empty_addresses(self):
        settings = validate_settings({"tun": {"enabled": False, "ipv4_address": "", "ipv6_address": ""}})
        self.assertFalse(settings["tun"]["enabled"])

    def test_enabled_tun_requires_at_least_one_address(self):
        with self.assertRaises(SettingsError):
            validate_settings({"tun": {"enabled": True, "ipv4_address": "", "ipv6_address": ""}})

    def test_unsupported_hybrid_algorithm_rejected(self):
        with self.assertRaises(SettingsError):
            validate_settings({"engine": {"hybrid_distribution": "manual"}})

    def test_malformed_types_return_validation_error(self):
        for payload in (
            {"engine": {"mode": []}},
            {"dns": {"type": []}},
            {"proxy": {"mixed_port": True}},
            {"advanced": {"log_level": []}},
        ):
            with self.subTest(payload=payload), self.assertRaises(SettingsError):
                validate_settings(payload)

    def test_new_engine_network_and_subscription_defaults(self):
        validated = validate_settings({})
        self.assertEqual(validated["engine"]["sing_box_path"], "")
        self.assertEqual(validated["subscriptions"]["auto_update_minutes"], 0)
        self.assertTrue(validated["network"]["auto_detect_interface"])

    def test_settings_store_roundtrip(self):
        with tempfile.TemporaryDirectory() as directory:
            store = SettingsStore(Path(directory) / "settings.json")
            updated = store.update({"engine": {"mode": "hybrid", "xray_domains": ["example.org"]}})
            self.assertEqual(updated["engine"]["mode"], "hybrid")
            loaded = SettingsStore(Path(directory) / "settings.json").get()
            self.assertEqual(loaded["engine"]["xray_domains"], ["example.org"])


class SubscriptionUrlHardeningTests(unittest.TestCase):
    def test_embedded_credentials_rejected_before_dns(self):
        service = SubscriptionService()
        with self.assertRaises(SubscriptionError):
            asyncio.run(service._validate_url("https://user:password@example.com/sub"))

    def test_fragment_rejected(self):
        service = SubscriptionService()
        with self.assertRaises(SubscriptionError):
            asyncio.run(service._validate_url("https://example.com/sub#token"))

    def test_localhost_rejected(self):
        service = SubscriptionService()
        with self.assertRaises(SubscriptionError):
            asyncio.run(service._validate_url("http://localhost:8765/sub"))


if __name__ == "__main__":
    unittest.main()


class XrayConfigCompatibilityTests(unittest.TestCase):
    def test_xray_log_levels_are_mapped_to_supported_values(self):
        from backend.config_builder import build_xray_config
        from backend.parser import parse_profile
        profile = parse_profile("vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Test")
        for level, expected in (("trace", "debug"), ("warn", "warning"), ("fatal", "error")):
            settings = {**DEFAULT_SETTINGS, "dns": {**DEFAULT_SETTINGS["dns"], "enabled": False},
                        "advanced": {**DEFAULT_SETTINGS["advanced"], "log_level": level}}
            config = build_xray_config(profile, settings=settings)
            self.assertEqual(config["log"]["loglevel"], expected)


class XrayDnsCompatibilityTests(unittest.TestCase):
    def test_xray_uses_doh_with_custom_port(self):
        from backend.config_builder import build_xray_config
        from backend.parser import parse_profile
        from backend.settings import DEFAULT_SETTINGS
        profile = parse_profile("vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Test")
        settings = {**DEFAULT_SETTINGS, "dns": {**DEFAULT_SETTINGS["dns"], "type": "https", "port": 8443}}
        config = build_xray_config(profile, settings=settings)
        self.assertEqual(config["dns"]["servers"], ["https://1.1.1.1:8443/dns-query"])

    def test_xray_uses_system_dns_for_dot_setting_instead_of_mislabeling_it_as_doh(self):
        from backend.config_builder import build_xray_config
        from backend.parser import parse_profile
        from backend.settings import DEFAULT_SETTINGS
        profile = parse_profile("vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Test")
        config = build_xray_config(profile, settings=DEFAULT_SETTINGS)
        self.assertEqual(config["dns"]["servers"], ["localhost"])
