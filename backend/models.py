from __future__ import annotations

from dataclasses import asdict, dataclass, field
from typing import Any
import hashlib
import json


@dataclass(slots=True)
class Profile:
    id: str
    name: str
    protocol: str
    server: str
    port: int
    credentials: dict[str, Any] = field(default_factory=dict)
    security: str = "none"
    network: str = "tcp"
    tls: dict[str, Any] = field(default_factory=dict)
    transport: dict[str, Any] = field(default_factory=dict)
    source: str = "uri"

    @classmethod
    def create(
        cls,
        name: str,
        protocol: str,
        server: str,
        port: int,
        credentials: dict[str, Any] | None = None,
        security: str = "none",
        network: str = "tcp",
        tls: dict[str, Any] | None = None,
        transport: dict[str, Any] | None = None,
        source: str = "uri",
    ) -> "Profile":
        identity = json.dumps(
            {
                "name": name,
                "protocol": protocol,
                "server": server,
                "port": port,
                "credentials": credentials or {},
                "security": security,
                "network": network,
                "tls": tls or {},
                "transport": transport or {},
            },
            sort_keys=True,
            ensure_ascii=False,
        ).encode()
        profile_id = hashlib.sha256(identity).hexdigest()[:20]
        return cls(
            id=profile_id,
            name=name or f"{server}:{port}",
            protocol=protocol,
            server=server,
            port=port,
            credentials=credentials or {},
            security=security,
            network=network,
            tls=tls or {},
            transport=transport or {},
            source=source,
        )

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, value: dict[str, Any]) -> "Profile":
        return cls(**value)
