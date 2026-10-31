import base64
import json
import unittest

from backend.config_builder import build_singbox_config, build_xray_config
from backend.parser import parse_profile, parse_subscription
from backend.settings import DEFAULT_SETTINGS


class ParserTests(unittest.TestCase):
    def test_vless_reality(self):
        profile = parse_profile("vless://11111111-1111-4111-8111-111111111111@example.com:443?security=reality&type=tcp&sni=example.org&fp=chrome&pbk=abc123&sid=1234&flow=xtls-rprx-vision#NL")
        self.assertEqual(profile.protocol, "vless")
        self.assertEqual(profile.security, "reality")
        self.assertEqual(profile.tls["public_key"], "abc123")
        self.assertEqual(profile.credentials["flow"], "xtls-rprx-vision")

    def test_trojan(self):
        profile = parse_profile("trojan://secret@example.com:443?sni=example.org#DE")
        self.assertEqual(profile.protocol, "trojan")
        self.assertEqual(profile.credentials["password"], "secret")

    def test_vmess(self):
        payload = {"ps": "Test", "add": "example.com", "port": "443", "id": "11111111-1111-4111-8111-111111111111", "aid": "0", "net": "tcp", "tls": "tls"}
        encoded = base64.urlsafe_b64encode(json.dumps(payload).encode()).decode().rstrip("=")
        profile = parse_profile(f"vmess://{encoded}")
        self.assertEqual(profile.protocol, "vmess")
        self.assertEqual(profile.server, "example.com")

    def test_subscription_base64(self):
        raw = "vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#One"
        encoded = base64.b64encode(raw.encode()).decode()
        self.assertEqual(len(parse_subscription(encoded)), 1)

    def test_hysteria2(self):
        profile = parse_profile("hysteria2://secret@example.com:443?sni=example.org&obfs=salamander&obfs-password=pass#HY2")
        self.assertEqual(profile.protocol, "hysteria2")
        self.assertEqual(profile.credentials["password"], "secret")
        self.assertEqual(profile.credentials["obfs"]["type"], "salamander")

    def test_tuic(self):
        profile = parse_profile("tuic://11111111-1111-4111-8111-111111111111:secret@example.com:443?congestion_control=bbr&sni=example.org#TUIC")
        self.assertEqual(profile.protocol, "tuic")
        self.assertEqual(profile.credentials["congestion_control"], "bbr")

    def test_unsupported_xray_protocol(self):
        from backend.config_builder import ConfigBuildError, build_xray_outbound
        profile = parse_profile("hy2://secret@example.com:443?sni=example.org#HY2")
        with self.assertRaises(ConfigBuildError):
            build_xray_outbound(profile)


class ConfigTests(unittest.TestCase):
    def test_hybrid_routes_only_selected_domains_to_xray(self):
        profile = parse_profile("vless://11111111-1111-4111-8111-111111111111@example.com:443?security=reality&sni=example.org&pbk=abc123#Test")
        config = build_singbox_config(profile, xray_domains=["example.net", ".example.org"])
        xray_rule = next(rule for rule in config["route"]["rules"] if rule.get("outbound") == "via-xray")
        self.assertEqual(xray_rule["domain_suffix"], ["example.net", "example.org"])
        self.assertEqual(config["route"]["final"], "singbox-primary")
        self.assertEqual(next(item for item in config["outbounds"] if item["tag"] == "via-xray")["type"], "socks")
        xray_options = {**DEFAULT_SETTINGS, "dns": {**DEFAULT_SETTINGS["dns"], "enabled": False}}
        xray = build_xray_config(profile, settings=xray_options)
        self.assertEqual(xray["inbounds"][0]["port"], 2081)
        self.assertEqual(xray["outbounds"][0]["protocol"], "vless")

    def test_tun_settings_and_dns(self):
        from backend.settings import DEFAULT_SETTINGS
        options = {key: value.copy() if isinstance(value, dict) else value for key, value in DEFAULT_SETTINGS.items()}
        options["tun"] = {**DEFAULT_SETTINGS["tun"], "enabled": True}
        options["dns"] = {**DEFAULT_SETTINGS["dns"], "enabled": True}
        profile = parse_profile("vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Test")
        config = build_singbox_config(profile, settings=options)
        self.assertEqual(config["inbounds"][0]["type"], "tun")
        self.assertEqual(config["dns"]["servers"][0]["type"], "tls")


if __name__ == "__main__":
    unittest.main()
