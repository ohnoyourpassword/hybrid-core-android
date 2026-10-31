from __future__ import annotations

import base64
import binascii
import json
import re

import yaml
from urllib.parse import parse_qs, unquote, urlsplit

from .models import Profile


class ProfileParseError(ValueError):
    pass


def _decode_b64(value: str) -> bytes:
    value = value.strip()
    value += "=" * (-len(value) % 4)
    try:
        return base64.urlsafe_b64decode(value.encode())
    except (binascii.Error, ValueError) as exc:
        raise ProfileParseError("Некорректная Base64-строка") from exc


def _one(query: dict[str, list[str]], key: str, default: str = "") -> str:
    values = query.get(key)
    return values[-1] if values else default


def _name(fragment: str, fallback: str) -> str:
    return unquote(fragment).strip() or fallback


def _host_port(netloc: str) -> tuple[str, int, str]:
    parsed = urlsplit(f"//{netloc}")
    try:
        port = parsed.port
    except ValueError as exc:
        raise ProfileParseError("Некорректный порт в ссылке") from exc
    if not parsed.hostname or port is None or not 1 <= port <= 65535:
        raise ProfileParseError("В ссылке отсутствует корректный адрес или порт")
    return parsed.hostname, port, parsed.username or ""


def _transport(network: str, query: dict[str, list[str]]) -> dict:
    network = network.lower()
    if network in {"tcp", "raw", "none", ""}:
        return {"type": "tcp"}
    if network == "ws":
        headers = {}
        host = _one(query, "host")
        if host:
            headers["Host"] = host
        return {"type": "ws", "path": _one(query, "path", "/"), "headers": headers}
    if network in {"grpc", "gun"}:
        return {"type": "grpc", "service_name": _one(query, "serviceName") or _one(query, "service_name")}
    if network == "httpupgrade":
        headers = {}
        host = _one(query, "host")
        if host:
            headers["Host"] = host
        return {"type": "httpupgrade", "path": _one(query, "path", "/"), "headers": headers}
    raise ProfileParseError(f"Транспорт {network!r} пока не поддерживается")


def parse_vless(uri: str) -> Profile:
    parsed = urlsplit(uri)
    if not parsed.username:
        raise ProfileParseError("Для VLESS требуется UUID")
    host, port, _ = _host_port(parsed.netloc)
    query = parse_qs(parsed.query, keep_blank_values=True)
    security = _one(query, "security", "none").lower()
    network = _one(query, "type", "tcp").lower()
    if network in {"none", "", "raw"}:
        network = "tcp"
    tls = {}
    if security in {"tls", "reality"}:
        tls = {
            "server_name": _one(query, "sni") or _one(query, "serverName") or host,
            "fingerprint": _one(query, "fp", "chrome"),
            "alpn": [x for x in _one(query, "alpn").split(",") if x],
            "insecure": _one(query, "allowInsecure", "0") == "1",
        }
        if security == "reality":
            tls["public_key"] = _one(query, "pbk") or _one(query, "publicKey")
            tls["short_id"] = _one(query, "sid") or _one(query, "shortId")
            tls["spider_x"] = _one(query, "spx") or "/"
            if not tls["public_key"]:
                raise ProfileParseError("Для REALITY отсутствует public key (pbk)")
    elif security != "none":
        raise ProfileParseError(f"Защита {security!r} пока не поддерживается")
    flow = _one(query, "flow")
    if flow and security not in {"tls", "reality"}:
        raise ProfileParseError("VLESS flow требует TLS или REALITY")
    if security == "reality" and network not in {"tcp", "raw", "grpc"}:
        raise ProfileParseError("REALITY совместим только с RAW/TCP или gRPC в текущем адаптере")
    credentials = {"uuid": unquote(parsed.username), "flow": flow, "encryption": _one(query, "encryption", "none")}
    return Profile.create(_name(parsed.fragment, host), "vless", host, port, credentials, security, network, tls, _transport(network, query))


def parse_trojan(uri: str) -> Profile:
    parsed = urlsplit(uri)
    if not parsed.username:
        raise ProfileParseError("Для Trojan требуется пароль")
    host, port, _ = _host_port(parsed.netloc)
    query = parse_qs(parsed.query, keep_blank_values=True)
    security = _one(query, "security", "tls").lower()
    if security not in {"tls", "none"}:
        raise ProfileParseError(f"Защита {security!r} для Trojan пока не поддерживается")
    tls = {
        "server_name": _one(query, "sni") or _one(query, "peer"),
        "fingerprint": _one(query, "fp"),
        "alpn": [x for x in _one(query, "alpn").split(",") if x],
        "insecure": _one(query, "allowInsecure", "0") == "1",
    } if security == "tls" else {}
    network = _one(query, "type", "tcp").lower()
    if network in {"none", "raw", ""}:
        network = "tcp"
    return Profile.create(_name(parsed.fragment, host), "trojan", host, port, {"password": unquote(parsed.username)}, security, network, tls, _transport(network, query))


def parse_vmess(uri: str) -> Profile:
    payload = uri.split("://", 1)[1].split("#", 1)[0]
    try:
        data = json.loads(_decode_b64(payload).decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise ProfileParseError("Некорректная VMess-конфигурация") from exc
    host = str(data.get("add", "")).strip()
    try:
        port = int(data.get("port"))
    except (TypeError, ValueError) as exc:
        raise ProfileParseError("Некорректный порт VMess") from exc
    user_id = str(data.get("id", "")).strip()
    if not host or not user_id or not 1 <= port <= 65535:
        raise ProfileParseError("В VMess-ссылке отсутствуют обязательные параметры")
    vmess_tls = str(data.get("tls", "")).lower()
    if vmess_tls == "reality":
        raise ProfileParseError("VMess + REALITY не поддерживается этим адаптером")
    security = "tls" if vmess_tls == "tls" else "none"
    network = str(data.get("net", "tcp")).lower()
    tls = {
        "server_name": str(data.get("sni") or data.get("host") or ""),
        "fingerprint": "",
        "alpn": [],
        "insecure": False,
    } if security == "tls" else {}
    query = {"path": [str(data.get("path", "/"))], "host": [str(data.get("host", ""))], "serviceName": [str(data.get("path", ""))]}
    return Profile.create(str(data.get("ps") or host), "vmess", host, port, {"uuid": user_id, "alter_id": int(data.get("aid", 0) or 0), "security": str(data.get("scy") or "auto")}, security, network, tls, _transport(network, query))


def parse_ss(uri: str) -> Profile:
    body = uri[len("ss://"):]
    body, _, fragment = body.partition("#")
    body, _, query_string = body.partition("?")
    query = parse_qs(query_string)
    if query.get("plugin"):
        raise ProfileParseError("Shadowsocks SIP003 plugins пока не поддерживаются")
    if "@" in body:
        userinfo, endpoint = body.rsplit("@", 1)
        userinfo = unquote(userinfo)
        if ":" not in userinfo:
            try:
                userinfo = _decode_b64(userinfo).decode()
            except (UnicodeDecodeError, ProfileParseError) as exc:
                raise ProfileParseError("Некорректные данные Shadowsocks") from exc
        method, password = userinfo.split(":", 1)
        host, port, _ = _host_port(endpoint)
    else:
        try:
            decoded = _decode_b64(body).decode("utf-8")
        except (UnicodeDecodeError, ProfileParseError) as exc:
            raise ProfileParseError("Некорректные данные Shadowsocks") from exc
        parsed = urlsplit(f"//{decoded}")
        if "@" not in decoded:
            raise ProfileParseError("Некорректная Shadowsocks-ссылка")
        userinfo, endpoint = decoded.rsplit("@", 1)
        method, password = userinfo.rsplit(":", 1)
        host, port, _ = _host_port(endpoint)
    if not method or not password:
        raise ProfileParseError("В Shadowsocks-ссылке отсутствует метод или пароль")
    return Profile.create(_name(fragment, host), "shadowsocks", host, port, {"method": method, "password": password}, "none", "tcp", {}, {"type": "tcp"})


def parse_hysteria2(uri: str) -> Profile:
    parsed = urlsplit(uri)
    host, port, _ = _host_port(parsed.netloc)
    query = parse_qs(parsed.query, keep_blank_values=True)
    username = unquote(parsed.username or "")
    password = unquote(parsed.password or "")
    auth = f"{username}:{password}" if password else username
    if not auth:
        raise ProfileParseError("Для Hysteria2 требуется пароль")
    obfs_type = _one(query, "obfs")
    obfs_password = _one(query, "obfs-password") or _one(query, "obfs_password")
    obfs = {"type": obfs_type, "password": obfs_password} if obfs_type else {}
    if obfs_type and obfs_type != "salamander":
        raise ProfileParseError("В этом адаптере поддерживается только Hysteria2 salamander obfuscation")
    tls = {
        "server_name": _one(query, "sni") or _one(query, "peer") or host,
        "fingerprint": _one(query, "fp"),
        "alpn": [x for x in _one(query, "alpn").split(",") if x],
        "insecure": _one(query, "insecure", "0") in {"1", "true"},
    }
    credentials = {"password": auth, "obfs": obfs}
    return Profile.create(_name(parsed.fragment, host), "hysteria2", host, port, credentials, "tls", "udp", tls, {})


def parse_tuic(uri: str) -> Profile:
    parsed = urlsplit(uri)
    host, port, _ = _host_port(parsed.netloc)
    query = parse_qs(parsed.query, keep_blank_values=True)
    user_id = unquote(parsed.username or "")
    password = unquote(parsed.password or "")
    if not user_id or not password:
        raise ProfileParseError("Для TUIC требуются UUID и пароль")
    congestion = _one(query, "congestion_control", "cubic").lower()
    if congestion not in {"cubic", "new_reno", "bbr"}:
        raise ProfileParseError("Неизвестный алгоритм congestion_control для TUIC")
    relay_mode = _one(query, "udp_relay_mode", "native").lower()
    if relay_mode not in {"native", "quic"}:
        raise ProfileParseError("Неизвестный udp_relay_mode для TUIC")
    tls = {
        "server_name": _one(query, "sni") or _one(query, "peer") or host,
        "fingerprint": _one(query, "fp", "chrome"),
        "alpn": [x for x in _one(query, "alpn").split(",") if x],
        "insecure": _one(query, "allowInsecure", "0") in {"1", "true"},
    }
    credentials = {
        "uuid": user_id,
        "password": password,
        "congestion_control": congestion,
        "udp_relay_mode": relay_mode,
        "zero_rtt_handshake": _one(query, "zero_rtt_handshake", "0") in {"1", "true"},
    }
    return Profile.create(_name(parsed.fragment, host), "tuic", host, port, credentials, "tls", "udp", tls, {})



def _parse_clash_proxy(item: dict) -> Profile:
    protocol = str(item.get("type", "")).lower()
    host = str(item.get("server", "")).strip()
    try:
        port = int(item.get("port"))
    except (TypeError, ValueError) as exc:
        raise ProfileParseError("Некорректный port в Clash YAML") from exc
    if not host or not 1 <= port <= 65535:
        raise ProfileParseError("В Clash YAML отсутствует server или port")
    name = str(item.get("name") or host)
    network = str(item.get("network", "tcp")).lower()
    security = "tls" if bool(item.get("tls", protocol in {"trojan", "hysteria2", "tuic"})) else "none"
    tls_data = item.get("tls", False)
    if isinstance(tls_data, dict):
        security = "tls" if tls_data.get("enabled", True) else "none"
    reality_options = item.get("reality-opts") or item.get("reality_opts") or {}
    if reality_options:
        security = "reality"
    tls = {
        "server_name": str(item.get("servername") or item.get("sni") or host),
        "fingerprint": str(item.get("client-fingerprint") or "chrome"),
        "alpn": item.get("alpn") or [],
        "insecure": bool(item.get("skip-cert-verify", False)),
    } if security in {"tls", "reality"} else {}
    if security == "reality":
        tls["public_key"] = str(reality_options.get("public-key") or reality_options.get("public_key") or "")
        tls["short_id"] = str(reality_options.get("short-id") or reality_options.get("short_id") or "")
        tls["spider_x"] = str(reality_options.get("spider-x") or "/")
        if not tls["public_key"]:
            raise ProfileParseError("В Clash REALITY отсутствует public-key")
    transport: dict = {"type": "tcp"}
    if network == "ws" or item.get("ws-opts"):
        ws = item.get("ws-opts") or {}
        headers = ws.get("headers") or {}
        transport = {"type": "ws", "path": str(ws.get("path") or "/"), "headers": headers}
    elif network == "grpc" or item.get("grpc-opts"):
        grpc = item.get("grpc-opts") or {}
        transport = {"type": "grpc", "service_name": str(grpc.get("grpc-service-name") or grpc.get("serviceName") or "")}
    if protocol == "vless":
        credentials = {"uuid": str(item.get("uuid", "")), "flow": str(item.get("flow", "")), "encryption": str(item.get("encryption", "none"))}
        if not credentials["uuid"]:
            raise ProfileParseError("В Clash VLESS отсутствует UUID")
    elif protocol == "vmess":
        credentials = {"uuid": str(item.get("uuid", "")), "alter_id": int(item.get("alterId", 0) or 0), "security": str(item.get("cipher", "auto"))}
    elif protocol == "trojan":
        credentials = {"password": str(item.get("password", ""))}
    elif protocol == "ss":
        protocol = "shadowsocks"
        credentials = {"method": str(item.get("cipher", "")), "password": str(item.get("password", ""))}
    elif protocol == "hysteria2":
        credentials = {"password": str(item.get("password", "")), "obfs": item.get("obfs", {}) or {}}
        if isinstance(credentials["obfs"], str):
            credentials["obfs"] = {"type": credentials["obfs"], "password": str(item.get("obfs-password", ""))}
        security = "tls"
    elif protocol == "tuic":
        credentials = {
            "uuid": str(item.get("uuid", "")),
            "password": str(item.get("password", "")),
            "congestion_control": str(item.get("congestion-controller", "cubic")),
            "udp_relay_mode": str(item.get("udp-relay-mode", "native")),
            "zero_rtt_handshake": bool(item.get("reduce-rtt", False)),
        }
        security = "tls"
    else:
        raise ProfileParseError(f"Clash proxy type {protocol!r} пока не поддерживается")
    required = {
        "vless": ("uuid",),
        "vmess": ("uuid",),
        "trojan": ("password",),
        "shadowsocks": ("method", "password"),
        "hysteria2": ("password",),
        "tuic": ("uuid", "password"),
    }.get(protocol, ())
    if any(not credentials.get(key) for key in required):
        raise ProfileParseError(f"В Clash профиле {name} отсутствуют обязательные учётные данные")
    return Profile.create(name, protocol, host, port, credentials, security, network, tls, transport)


def parse_clash_subscription(text: str) -> list[Profile]:
    try:
        data = yaml.safe_load(text)
    except yaml.YAMLError as exc:
        raise ProfileParseError("Некорректный YAML подписки") from exc
    if not isinstance(data, dict) or not isinstance(data.get("proxies"), list):
        raise ProfileParseError("YAML не содержит список proxies")
    profiles: list[Profile] = []
    errors: list[str] = []
    for index, item in enumerate(data["proxies"], 1):
        if not isinstance(item, dict):
            continue
        try:
            profile = _parse_clash_proxy(item)
            if all(existing.id != profile.id for existing in profiles):
                profiles.append(profile)
        except (ProfileParseError, TypeError, ValueError) as exc:
            errors.append(f"Proxy {index}: {exc}")
    if not profiles:
        raise ProfileParseError("В Clash YAML не найдено поддерживаемых профилей. " + "; ".join(errors[:5]))
    return profiles

def parse_profile(uri: str) -> Profile:
    value = uri.strip()
    if value.startswith("vless://"):
        return parse_vless(value)
    if value.startswith("trojan://"):
        return parse_trojan(value)
    if value.startswith("vmess://"):
        return parse_vmess(value)
    if value.startswith("ss://"):
        return parse_ss(value)
    if value.startswith(("hysteria2://", "hy2://")):
        return parse_hysteria2(value)
    if value.startswith("tuic://"):
        return parse_tuic(value)
    raise ProfileParseError("Поддерживаются VLESS, VMess, Trojan, Shadowsocks, Hysteria2 и TUIC")


def parse_subscription(text: str) -> list[Profile]:
    content = text.strip()
    if not content:
        raise ProfileParseError("Подписка пуста")
    if re.search(r"(?m)^\s*proxies\s*:", content):
        return parse_clash_subscription(content)
    if "\n" not in content and not re.match(r"^(vless|vmess|trojan|ss|hysteria2|hy2|tuic)://", content):
        try:
            content = _decode_b64(content).decode("utf-8")
        except (UnicodeDecodeError, ProfileParseError):
            pass
    profiles: list[Profile] = []
    errors: list[str] = []
    for line_number, line in enumerate(content.splitlines(), 1):
        line = line.strip()
        if not line:
            continue
        try:
            profile = parse_profile(line)
            if all(existing.id != profile.id for existing in profiles):
                profiles.append(profile)
        except ProfileParseError as exc:
            errors.append(f"Строка {line_number}: {exc}")
    if not profiles:
        detail = "; ".join(errors[:5])
        raise ProfileParseError(f"Не удалось найти поддерживаемые профили. {detail}")
    return profiles
