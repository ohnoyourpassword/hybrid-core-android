from __future__ import annotations

import sys
from typing import Any

from .models import Profile
from .settings import DEFAULT_SETTINGS


class ConfigBuildError(ValueError):
    pass


def _sing_transport(profile: Profile) -> dict[str, Any]:
    kind = profile.transport.get("type", "tcp")
    if kind == "tcp":
        return {}
    if kind == "ws":
        result = {"type": "ws", "path": profile.transport.get("path", "/")}
        headers = profile.transport.get("headers") or {}
        if headers:
            result["headers"] = headers
        return result
    if kind == "grpc":
        return {"type": "grpc", "service_name": profile.transport.get("service_name", "")}
    if kind == "httpupgrade":
        result = {"type": "httpupgrade", "path": profile.transport.get("path", "/")}
        headers = profile.transport.get("headers") or {}
        if headers:
            result["headers"] = headers
        return result
    raise ConfigBuildError(f"Неподдерживаемый транспорт: {kind}")


def _sing_tls(profile: Profile) -> dict[str, Any]:
    if profile.security == "none":
        return {}
    tls: dict[str, Any] = {"enabled": True}
    server_name = profile.tls.get("server_name")
    if server_name:
        tls["server_name"] = server_name
    alpn = profile.tls.get("alpn") or []
    if alpn:
        tls["alpn"] = alpn
    if profile.tls.get("insecure"):
        tls["insecure"] = True
    fingerprint = profile.tls.get("fingerprint")
    if fingerprint:
        tls["utls"] = {"enabled": True, "fingerprint": fingerprint}
    if profile.security == "reality":
        if profile.protocol != "vless":
            raise ConfigBuildError("REALITY в этом адаптере поддержан только для VLESS")
        tls["reality"] = {
            "enabled": True,
            "public_key": profile.tls["public_key"],
            "short_id": profile.tls.get("short_id", ""),
        }
    return tls


def build_singbox_outbound(profile: Profile, tag: str = "primary") -> dict[str, Any]:
    if profile.protocol == "vless":
        outbound: dict[str, Any] = {
            "type": "vless", "tag": tag, "server": profile.server,
            "server_port": profile.port, "uuid": profile.credentials["uuid"],
            "tls": _sing_tls(profile),
        }
        if profile.credentials.get("flow"):
            outbound["flow"] = profile.credentials["flow"]
    elif profile.protocol == "trojan":
        outbound = {
            "type": "trojan", "tag": tag, "server": profile.server,
            "server_port": profile.port, "password": profile.credentials["password"],
            "tls": _sing_tls(profile),
        }
    elif profile.protocol == "shadowsocks":
        outbound = {
            "type": "shadowsocks", "tag": tag, "server": profile.server,
            "server_port": profile.port, "method": profile.credentials["method"],
            "password": profile.credentials["password"],
        }
    elif profile.protocol == "vmess":
        outbound = {
            "type": "vmess", "tag": tag, "server": profile.server,
            "server_port": profile.port, "uuid": profile.credentials["uuid"],
            "security": profile.credentials.get("security", "auto"),
            "alter_id": profile.credentials.get("alter_id", 0),
            "tls": _sing_tls(profile),
        }
    elif profile.protocol == "hysteria2":
        outbound = {
            "type": "hysteria2", "tag": tag, "server": profile.server,
            "server_port": profile.port, "password": profile.credentials["password"],
            "tls": _sing_tls(profile),
        }
        obfs = profile.credentials.get("obfs") or {}
        if obfs:
            outbound["obfs"] = obfs
    elif profile.protocol == "tuic":
        outbound = {
            "type": "tuic", "tag": tag, "server": profile.server,
            "server_port": profile.port, "uuid": profile.credentials["uuid"],
            "password": profile.credentials["password"], "tls": _sing_tls(profile),
            "congestion_control": profile.credentials.get("congestion_control", "cubic"),
            "udp_relay_mode": profile.credentials.get("udp_relay_mode", "native"),
            "zero_rtt_handshake": profile.credentials.get("zero_rtt_handshake", False),
        }
    else:
        raise ConfigBuildError(f"Протокол {profile.protocol} не поддержан sing-box")
    transport = _sing_transport(profile)
    if transport:
        outbound["transport"] = transport
    return outbound


def _xray_stream(profile: Profile) -> dict[str, Any]:
    stream: dict[str, Any] = {"network": profile.network or "tcp", "security": profile.security or "none"}
    if profile.security == "tls":
        tls = {"allowInsecure": bool(profile.tls.get("insecure", False))}
        if profile.tls.get("server_name"):
            tls["serverName"] = profile.tls["server_name"]
        if profile.tls.get("alpn"):
            tls["alpn"] = profile.tls["alpn"]
        if profile.tls.get("fingerprint"):
            tls["fingerprint"] = profile.tls["fingerprint"]
        stream["tlsSettings"] = tls
    elif profile.security == "reality":
        stream["realitySettings"] = {
            "serverName": profile.tls.get("server_name", ""),
            "publicKey": profile.tls["public_key"],
            "shortId": profile.tls.get("short_id", ""),
            "fingerprint": profile.tls.get("fingerprint", "chrome"),
            "spiderX": profile.tls.get("spider_x", "/"),
        }
    transport = profile.transport
    kind = transport.get("type", "tcp")
    if kind == "ws":
        stream["wsSettings"] = {"path": transport.get("path", "/"), "headers": transport.get("headers", {})}
    elif kind == "grpc":
        stream["grpcSettings"] = {"serviceName": transport.get("service_name", ""), "multiMode": False}
    elif kind == "httpupgrade":
        stream["httpupgradeSettings"] = {"path": transport.get("path", "/"), "host": (transport.get("headers") or {}).get("Host", "")}
    elif kind != "tcp":
        raise ConfigBuildError(f"Неподдерживаемый транспорт Xray: {kind}")
    return stream


def build_xray_outbound(profile: Profile) -> dict[str, Any]:
    if profile.protocol == "vless":
        user = {"id": profile.credentials["uuid"], "encryption": profile.credentials.get("encryption", "none")}
        if profile.credentials.get("flow"):
            user["flow"] = profile.credentials["flow"]
        return {"tag": "xray-server", "protocol": "vless", "settings": {"vnext": [{"address": profile.server, "port": profile.port, "users": [user]}]}, "streamSettings": _xray_stream(profile)}
    if profile.protocol == "trojan":
        return {"tag": "xray-server", "protocol": "trojan", "settings": {"servers": [{"address": profile.server, "port": profile.port, "password": profile.credentials["password"]}]}, "streamSettings": _xray_stream(profile)}
    if profile.protocol == "shadowsocks":
        return {"tag": "xray-server", "protocol": "shadowsocks", "settings": {"servers": [{"address": profile.server, "port": profile.port, "method": profile.credentials["method"], "password": profile.credentials["password"]}]}}
    if profile.protocol == "vmess":
        return {"tag": "xray-server", "protocol": "vmess", "settings": {"vnext": [{"address": profile.server, "port": profile.port, "users": [{"id": profile.credentials["uuid"], "alterId": profile.credentials.get("alter_id", 0), "security": profile.credentials.get("security", "auto")}]}]}, "streamSettings": _xray_stream(profile)}
    raise ConfigBuildError(f"Протокол {profile.protocol} не поддерживается Xray")


def _dns_config(settings: dict[str, Any]) -> dict[str, Any] | None:
    dns = settings.get("dns", {})
    if not dns.get("enabled", True):
        return None
    dns_type = dns.get("type", "tls")
    network = settings.get("network", DEFAULT_SETTINGS["network"])
    strategy = dns.get("strategy", "prefer_ipv4")
    ipv6_mode = network.get("ipv6_mode", "auto")
    if ipv6_mode == "prefer_ipv4":
        strategy = "prefer_ipv4"
    elif ipv6_mode == "prefer_ipv6":
        strategy = "prefer_ipv6"
    elif ipv6_mode == "disable":
        strategy = "ipv4_only"
    item: dict[str, Any] = {
        "type": dns_type,
        "tag": "remote-dns",
        "server": dns.get("server", "1.1.1.1"),
        "server_port": int(dns.get("port", 853 if dns_type == "tls" else 443 if dns_type == "https" else 53)),
    }
    if dns_type == "tls":
        item["tls"] = {"enabled": True, "server_name": dns.get("server_name") or dns["server"]}
    elif dns_type == "https":
        item["path"] = "/dns-query"
        item["tls"] = {"enabled": True, "server_name": dns.get("server_name") or dns["server"]}
    result: dict[str, Any] = {
        "servers": [item],
        "final": "remote-dns",
        "strategy": strategy,
    }
    if dns.get("disable_cache"):
        result["disable_cache"] = True
    return result


def _tun_inbound(settings: dict[str, Any]) -> dict[str, Any]:
    tun = settings.get("tun", {})
    addresses = [tun.get("ipv4_address", "172.19.0.1/30")]
    if tun.get("ipv6_address"):
        addresses.append(tun["ipv6_address"])
    inbound: dict[str, Any] = {
        "type": "tun",
        "tag": "tun-in",
        "address": addresses,
        "mtu": int(tun.get("mtu", 9000)),
        "auto_route": bool(tun.get("auto_route", True)),
        "strict_route": bool(tun.get("strict_route", True)),
    }
    if tun.get("interface_name"):
        inbound["interface_name"] = tun["interface_name"]
    if sys.platform.startswith("linux") and tun.get("auto_redirect"):
        inbound["auto_redirect"] = True
    return inbound


def build_singbox_config(
    profile: Profile,
    xray_port: int = 2081,
    xray_domains: list[str] | None = None,
    enable_tun: bool = False,
    settings: dict[str, Any] | None = None,
    socks_outbound_only: bool = False,
) -> dict[str, Any]:
    options = DEFAULT_SETTINGS | (settings or {})
    proxy = options.get("proxy", DEFAULT_SETTINGS["proxy"])
    routing = options.get("routing", DEFAULT_SETTINGS["routing"])
    tun = options.get("tun", DEFAULT_SETTINGS["tun"])
    use_tun = enable_tun or bool(tun.get("enabled", False))
    listen = proxy.get("listen", "127.0.0.1")
    mixed_port = int(proxy.get("mixed_port", 2080))

    if socks_outbound_only:
        primary = {"type": "socks", "tag": "xray-adapter", "server": "127.0.0.1", "server_port": xray_port, "version": "5"}
        outbounds = [primary]
        final_outbound = "xray-adapter"
    else:
        outbounds = [build_singbox_outbound(profile, "singbox-primary"), {"type": "direct", "tag": "direct"}, {"type": "block", "tag": "block"}]
        final_outbound = "singbox-primary"

    domains = sorted({d.strip().lstrip(".").lower() for d in (xray_domains or []) if d.strip()})
    direct_domains = routing.get("direct_domains", [])
    block_domains = routing.get("block_domains", [])
    rules: list[dict[str, Any]] = [{"action": "sniff"}]

    if options.get("dns", {}).get("enabled", True) and use_tun:
        rules.append({"protocol": ["dns"], "action": "hijack-dns"})

    if block_domains and not socks_outbound_only:
        rules.append({"domain_suffix": block_domains, "action": "route", "outbound": "block"})
    if direct_domains and not socks_outbound_only:
        rules.append({"domain_suffix": direct_domains, "action": "route", "outbound": "direct"})
    if domains and not socks_outbound_only:
        outbounds.insert(1, {"type": "socks", "tag": "via-xray", "server": "127.0.0.1", "server_port": xray_port, "version": "5"})
        rules.append({"domain_suffix": domains, "action": "route", "outbound": "via-xray"})

    inbounds: list[dict[str, Any]] = []
    if use_tun:
        inbounds.append(_tun_inbound(options))
    if not socks_outbound_only:
        inbounds.append({"type": "mixed", "tag": "mixed-in", "listen": listen, "listen_port": mixed_port})
    elif not use_tun:
        inbounds.append({"type": "mixed", "tag": "mixed-in", "listen": "127.0.0.1", "listen_port": mixed_port})

    network = options.get("network", DEFAULT_SETTINGS["network"])
    route_config: dict[str, Any] = {
        "rules": rules,
        "final": final_outbound,
        "auto_detect_interface": bool(network.get("auto_detect_interface", True)),
    }
    if network.get("default_interface"):
        route_config["default_interface"] = network["default_interface"]
    config: dict[str, Any] = {
        "log": {"level": options.get("advanced", {}).get("log_level", "info"), "timestamp": True},
        "inbounds": inbounds,
        "outbounds": outbounds,
        "route": route_config,
    }
    dns = _dns_config(options)
    if dns:
        config["dns"] = dns
    return config


def build_xray_config(
    profile: Profile,
    socks_port: int = 2081,
    settings: dict[str, Any] | None = None,
) -> dict[str, Any]:
    options = DEFAULT_SETTINGS | (settings or {})
    proxy = options.get("proxy", DEFAULT_SETTINGS["proxy"])
    inbound = {
        "tag": "local-socks",
        "listen": proxy.get("listen", "127.0.0.1") if socks_port == int(proxy.get("mixed_port", 2080)) else "127.0.0.1",
        "port": socks_port,
        "protocol": "socks",
        "settings": {"auth": "noauth", "udp": True, "ip": "127.0.0.1"},
        "sniffing": {"enabled": True, "destOverride": ["http", "tls", "quic"], "routeOnly": False},
    }
    configured_level = options.get("advanced", {}).get("log_level", "info")
    xray_level = {
        "trace": "debug",
        "debug": "debug",
        "info": "info",
        "warn": "warning",
        "error": "error",
        "fatal": "error",
        "panic": "error",
    }.get(configured_level, "warning")
    config: dict[str, Any] = {
        "log": {"loglevel": xray_level},
        "inbounds": [inbound],
        "outbounds": [build_xray_outbound(profile)],
        "routing": {"domainStrategy": "IPIfNonMatch", "rules": []},
    }
    dns = options.get("dns", {})
    if dns.get("enabled", True):
        server = dns.get("server", "1.1.1.1")
        dns_type = dns.get("type", "udp")
        port = int(dns.get("port", 53))
        if dns_type == "https":
            dns_address = f"https://{server}:{port}/dns-query"
        elif dns_type == "udp":
            dns_address = f"{server}:{port}"
        elif dns_type == "tls":
            dns_address = "localhost"
        else:
            raise ConfigBuildError(f"DNS type {dns_type!r} не поддерживается Xray")
        strategy = dns.get("strategy")
        ipv6_mode = options.get("network", DEFAULT_SETTINGS["network"]).get("ipv6_mode", "auto")
        if ipv6_mode == "prefer_ipv4":
            strategy = "prefer_ipv4"
        elif ipv6_mode == "prefer_ipv6":
            strategy = "prefer_ipv6"
        elif ipv6_mode == "disable":
            strategy = "ipv4_only"
        query_strategy = "UseIPv4" if strategy == "ipv4_only" else "UseIPv6" if strategy == "ipv6_only" else "UseIP"
        config["dns"] = {"servers": [dns_address], "queryStrategy": query_strategy}
    return config
