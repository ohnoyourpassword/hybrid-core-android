from __future__ import annotations

import json
import os
import ipaddress
from copy import deepcopy
from pathlib import Path
from typing import Any


DEFAULT_SETTINGS: dict[str, Any] = {
    "engine": {
        "mode": "sing-box",
        "hybrid_distribution": "domain",
        "xray_domains": [],
        "sing_box_path": "",
        "xray_path": "",
    },
    "tun": {
        "enabled": False,
        "interface_name": "",
        "ipv4_address": "172.19.0.1/30",
        "ipv6_address": "fdfe:dcba:9876::1/126",
        "mtu": 9000,
        "auto_route": True,
        "strict_route": True,
        "auto_redirect": False,
    },
    "dns": {
        "enabled": True,
        "type": "tls",
        "server": "1.1.1.1",
        "port": 853,
        "server_name": "cloudflare-dns.com",
        "strategy": "prefer_ipv4",
        "disable_cache": False,
    },
    "routing": {
        "direct_domains": [],
        "block_domains": [],
    },
    "subscriptions": {
        "auto_update_minutes": 0,
        "update_on_start": False,
    },
    "network": {
        "auto_detect_interface": True,
        "default_interface": "",
        "ipv6_mode": "auto",
    },
    "proxy": {
        "listen": "127.0.0.1",
        "mixed_port": 2080,
        "xray_socks_port": 2081,
        "allow_lan": False,
    },
    "advanced": {
        "log_level": "info",
        "connect_timeout_seconds": 20,
        "process_start_timeout_seconds": 8,
    },
}


class SettingsError(ValueError):
    pass


def _merge(target: dict[str, Any], incoming: dict[str, Any]) -> dict[str, Any]:
    result = deepcopy(target)
    for key, value in incoming.items():
        if key not in result:
            raise SettingsError(f"Неизвестная настройка: {key}")
        if isinstance(result[key], dict):
            if not isinstance(value, dict):
                raise SettingsError(f"Настройка {key} должна быть объектом")
            result[key] = _merge(result[key], value)
        else:
            result[key] = value
    return result


def _validate_domain_list(value: Any, name: str) -> list[str]:
    if not isinstance(value, list) or len(value) > 1000:
        raise SettingsError(f"{name} должен быть списком не более 1000 доменов")
    result: list[str] = []
    for item in value:
        if not isinstance(item, str):
            raise SettingsError(f"Некорректное значение в {name}")
        domain = item.strip().lower().lstrip(".").rstrip(".")
        if not domain or len(domain) > 253 or any(not part or len(part) > 63 for part in domain.split(".")):
            raise SettingsError(f"Некорректный домен в {name}: {item}")
        if any(not (char.isalnum() or char == "-") for part in domain.split(".") for char in part):
            raise SettingsError(f"Некорректный домен в {name}: {item}")
        result.append(domain)
    return sorted(set(result))


def validate_settings(raw: dict[str, Any]) -> dict[str, Any]:
    if not isinstance(raw, dict):
        raise SettingsError("Настройки должны быть JSON-объектом")
    value = _merge(DEFAULT_SETTINGS, raw)

    if not isinstance(value["engine"]["mode"], str) or value["engine"]["mode"] not in {"sing-box", "xray", "hybrid"}:
        raise SettingsError("engine.mode должен быть sing-box, xray или hybrid")
    if value["engine"]["hybrid_distribution"] != "domain":
        raise SettingsError("В этой версии поддерживается только доменная маршрутизация Hybrid")
    value["engine"]["xray_domains"] = _validate_domain_list(value["engine"]["xray_domains"], "engine.xray_domains")
    for key in ("sing_box_path", "xray_path"):
        if not isinstance(value["engine"][key], str) or len(value["engine"][key]) > 1024:
            raise SettingsError(f"Некорректный путь к движку: {key}")

    tun = value["tun"]
    if not isinstance(tun["enabled"], bool) or not isinstance(tun["auto_route"], bool) or not isinstance(tun["strict_route"], bool) or not isinstance(tun["auto_redirect"], bool):
        raise SettingsError("Параметры TUN должны быть логическими")
    if type(tun["mtu"]) is not int or not 576 <= tun["mtu"] <= 9000:
        raise SettingsError("MTU должен быть от 576 до 9000")
    if tun["enabled"] and tun["auto_redirect"] and not tun["auto_route"]:
        raise SettingsError("TUN auto_redirect требует включённый auto_route")
    for key, version in (("ipv4_address", 4), ("ipv6_address", 6)):
        if not isinstance(tun[key], str):
            raise SettingsError(f"Некорректный адрес TUN: {key}")
        if tun[key].strip():
            try:
                interface = ipaddress.ip_interface(tun[key])
            except ValueError as exc:
                raise SettingsError(f"Некорректный адрес TUN: {key}") from exc
            if interface.version != version:
                raise SettingsError(f"Адрес TUN {key} должен быть IPv{version}")
    if tun["enabled"] and not tun["ipv4_address"].strip() and not tun["ipv6_address"].strip():
        raise SettingsError("Для включённого TUN требуется хотя бы один IPv4 или IPv6 адрес")
    if not isinstance(tun["interface_name"], str) or len(tun["interface_name"]) > 32:
        raise SettingsError("Некорректное имя TUN-интерфейса")

    dns = value["dns"]
    if type(dns["enabled"]) is not bool or type(dns["disable_cache"]) is not bool:
        raise SettingsError("DNS enabled и disable_cache должны быть логическими")
    if not isinstance(dns["type"], str) or dns["type"] not in {"udp", "tls", "https"}:
        raise SettingsError("DNS type должен быть udp, tls или https")
    if not isinstance(dns["strategy"], str) or dns["strategy"] not in {"prefer_ipv4", "prefer_ipv6", "ipv4_only", "ipv6_only"}:
        raise SettingsError("Неизвестная DNS strategy")
    if type(dns["port"]) is not int or not 1 <= dns["port"] <= 65535:
        raise SettingsError("DNS port должен быть от 1 до 65535")
    if not isinstance(dns["server"], str) or not dns["server"].strip() or any(ch.isspace() for ch in dns["server"]):
        raise SettingsError("DNS server должен содержать адрес без пробелов")
    if not isinstance(dns["server_name"], str) or any(ch.isspace() for ch in dns["server_name"]):
        raise SettingsError("DNS server_name должен быть строкой")

    value["routing"]["direct_domains"] = _validate_domain_list(value["routing"]["direct_domains"], "routing.direct_domains")
    value["routing"]["block_domains"] = _validate_domain_list(value["routing"]["block_domains"], "routing.block_domains")

    subscriptions = value["subscriptions"]
    if type(subscriptions["update_on_start"]) is not bool:
        raise SettingsError("subscriptions.update_on_start должен быть логическим")
    if type(subscriptions["auto_update_minutes"]) is not int or not 0 <= subscriptions["auto_update_minutes"] <= 10080:
        raise SettingsError("subscriptions.auto_update_minutes должен быть от 0 до 10080")

    network = value["network"]
    if type(network["auto_detect_interface"]) is not bool:
        raise SettingsError("network.auto_detect_interface должен быть логическим")
    if not isinstance(network["default_interface"], str) or len(network["default_interface"]) > 128:
        raise SettingsError("Некорректное имя сетевого интерфейса")
    if not isinstance(network["ipv6_mode"], str) or network["ipv6_mode"] not in {"auto", "prefer_ipv4", "prefer_ipv6", "disable"}:
        raise SettingsError("Неизвестный network.ipv6_mode")

    proxy = value["proxy"]
    if not isinstance(proxy["allow_lan"], bool):
        raise SettingsError("proxy.allow_lan должен быть логическим")
    if not isinstance(proxy["listen"], str) or proxy["listen"] not in {"127.0.0.1", "0.0.0.0"}:
        raise SettingsError("Proxy listen должен быть 127.0.0.1 или 0.0.0.0")
    for key in ("mixed_port", "xray_socks_port"):
        if type(proxy[key]) is not int or not 1 <= proxy[key] <= 65535:
            raise SettingsError(f"{key} должен быть от 1 до 65535")
    if proxy["mixed_port"] == proxy["xray_socks_port"]:
        raise SettingsError("Порты mixed proxy и Xray SOCKS должны различаться")
    if proxy["allow_lan"] and proxy["listen"] == "127.0.0.1":
        proxy["listen"] = "0.0.0.0"
    if not proxy["allow_lan"] and proxy["listen"] != "127.0.0.1":
        proxy["listen"] = "127.0.0.1"

    advanced = value["advanced"]
    if not isinstance(advanced["log_level"], str) or advanced["log_level"] not in {"trace", "debug", "info", "warn", "error", "fatal", "panic"}:
        raise SettingsError("Неизвестный уровень журналирования")
    for key in ("connect_timeout_seconds", "process_start_timeout_seconds"):
        if type(advanced[key]) is not int or not 3 <= advanced[key] <= 120:
            raise SettingsError(f"{key} должен быть от 3 до 120 секунд")
    return value


class SettingsStore:
    def __init__(self, path: Path) -> None:
        self.path = path
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._settings = deepcopy(DEFAULT_SETTINGS)
        if self.path.exists():
            try:
                self._settings = validate_settings(json.loads(self.path.read_text(encoding="utf-8")))
            except (OSError, json.JSONDecodeError, SettingsError):
                self._settings = deepcopy(DEFAULT_SETTINGS)
        self.save(self._settings)

    def get(self) -> dict[str, Any]:
        return deepcopy(self._settings)

    def update(self, value: dict[str, Any]) -> dict[str, Any]:
        self._settings = validate_settings(_merge(self._settings, value))
        self.save(self._settings)
        return self.get()

    def save(self, value: dict[str, Any]) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.path.with_suffix(self.path.suffix + ".tmp")
        temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")
        try:
            os.chmod(temporary, 0o600)
        except OSError:
            pass
        os.replace(temporary, self.path)
        try:
            os.chmod(self.path, 0o600)
        except OSError:
            pass
