from __future__ import annotations

import asyncio
import ipaddress
import socket
from urllib.parse import urlsplit

import httpx

from .models import Profile
from .parser import parse_subscription


class SubscriptionError(ValueError):
    pass


class SubscriptionService:
    def __init__(self, max_bytes: int = 2_000_000, timeout: float = 15.0) -> None:
        self.max_bytes = max_bytes
        self.timeout = timeout

    async def _validate_url(self, url: str) -> None:
        parsed = urlsplit(url)
        if parsed.scheme not in {"https", "http"} or not parsed.hostname:
            raise SubscriptionError("Разрешены только HTTP- и HTTPS-ссылки подписок")
        if parsed.username is not None or parsed.password is not None:
            raise SubscriptionError("Учётные данные внутри URL подписки не допускаются")
        if parsed.fragment:
            raise SubscriptionError("URL подписки не должен содержать fragment")
        try:
            if parsed.port is not None and not 1 <= parsed.port <= 65535:
                raise SubscriptionError("Некорректный порт URL подписки")
        except ValueError as exc:
            raise SubscriptionError("Некорректный порт URL подписки") from exc
        host = parsed.hostname
        try:
            records = await asyncio.to_thread(socket.getaddrinfo, host, parsed.port or (443 if parsed.scheme == "https" else 80), type=socket.SOCK_STREAM)
        except socket.gaierror as exc:
            raise SubscriptionError("Не удалось разрешить адрес подписки") from exc
        addresses = {record[4][0].split("%", 1)[0] for record in records}
        if not addresses:
            raise SubscriptionError("Адрес подписки не разрешается в IP")
        for address in addresses:
            ip = ipaddress.ip_address(address)
            if not ip.is_global:
                raise SubscriptionError("Ссылки на локальные, приватные и служебные адреса запрещены")

    async def fetch(self, url: str) -> list[Profile]:
        current = url
        async with httpx.AsyncClient(timeout=self.timeout, follow_redirects=False, trust_env=False, headers={"User-Agent": "HybridCore/0.2"}) as client:
            for redirect_count in range(4):
                await self._validate_url(current)
                try:
                    async with client.stream("GET", current) as response:
                        if response.status_code in {301, 302, 303, 307, 308}:
                            location = response.headers.get("location")
                            if not location or redirect_count == 3:
                                raise SubscriptionError("Слишком много перенаправлений подписки")
                            current = str(response.url.join(location))
                            continue
                        response.raise_for_status()
                        content_length = response.headers.get("content-length")
                        if content_length and int(content_length) > self.max_bytes:
                            raise SubscriptionError("Подписка превышает допустимый размер")
                        chunks: list[bytes] = []
                        total = 0
                        async for chunk in response.aiter_bytes():
                            total += len(chunk)
                            if total > self.max_bytes:
                                raise SubscriptionError("Подписка превышает допустимый размер")
                            chunks.append(chunk)
                except httpx.HTTPError as exc:
                    raise SubscriptionError(f"Ошибка загрузки подписки: {exc}") from exc
                try:
                    text = b"".join(chunks).decode("utf-8-sig")
                except UnicodeDecodeError as exc:
                    raise SubscriptionError("Подписка должна быть текстом UTF-8") from exc
                return parse_subscription(text)
        raise SubscriptionError("Не удалось загрузить подписку")
