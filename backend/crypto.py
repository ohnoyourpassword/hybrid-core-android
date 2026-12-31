from __future__ import annotations

import json
import os
from pathlib import Path
from typing import Any

from cryptography.fernet import Fernet, InvalidToken


class SecretError(ValueError):
    """Raised when encrypted data or the encryption key is invalid."""


class SecretBox:
    """Authenticated symmetric encryption for data stored or exported by the backend."""

    PREFIX = "enc:v1:"

    def __init__(self, key_path: Path | None = None, key: bytes | str | None = None) -> None:
        if key is None:
            configured = os.environ.get("HYBRID_CORE_MASTER_KEY", "").strip()
            key = configured if configured else None
        if key is not None:
            raw_key = key.encode("utf-8") if isinstance(key, str) else key
        else:
            if key_path is None:
                raise SecretError("Не задан путь к ключу шифрования")
            raw_key = self._load_or_create_key(key_path)
        try:
            self._fernet = Fernet(raw_key.strip())
        except (TypeError, ValueError) as exc:
            raise SecretError("Некорректный ключ шифрования HYBRID_CORE_MASTER_KEY/secret.key") from exc

    @staticmethod
    def _load_or_create_key(path: Path) -> bytes:
        path.parent.mkdir(parents=True, exist_ok=True)
        try:
            path.parent.chmod(0o700)
        except OSError:
            pass
        if path.exists():
            try:
                raw = path.read_bytes().strip()
            except OSError as exc:
                raise SecretError(f"Не удалось прочитать ключ шифрования: {path}") from exc
            if raw:
                try:
                    path.chmod(0o600)
                except OSError:
                    pass
                return raw
        key = Fernet.generate_key()
        try:
            descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        except FileExistsError:
            try:
                raw = path.read_bytes().strip()
            except OSError as exc:
                raise SecretError(f"Не удалось прочитать ключ шифрования: {path}") from exc
            if not raw:
                raise SecretError(f"Файл ключа шифрования пуст: {path}") from None
            return raw
        except OSError as exc:
            raise SecretError(f"Не удалось создать ключ шифрования: {path}") from exc
        try:
            with os.fdopen(descriptor, "wb") as stream:
                stream.write(key + b"\n")
                stream.flush()
                os.fsync(stream.fileno())
        except OSError as exc:
            raise SecretError(f"Не удалось записать ключ шифрования: {path}") from exc
        try:
            path.chmod(0o600)
        except OSError:
            pass
        return key

    def encrypt_bytes(self, value: bytes) -> bytes:
        return self._fernet.encrypt(value)

    def decrypt_bytes(self, token: bytes) -> bytes:
        try:
            return self._fernet.decrypt(token)
        except InvalidToken as exc:
            raise SecretError("Не удалось расшифровать данные: неверный ключ или повреждённые данные") from exc

    def encrypt_text(self, value: str) -> str:
        token = self.encrypt_bytes(value.encode("utf-8")).decode("ascii")
        return self.PREFIX + token

    def decrypt_text(self, value: str) -> str:
        if not isinstance(value, str) or not value.startswith(self.PREFIX):
            raise SecretError("Ожидались зашифрованные данные")
        try:
            token = value[len(self.PREFIX):].encode("ascii")
        except UnicodeEncodeError as exc:
            raise SecretError("Повреждённые зашифрованные данные") from exc
        return self.decrypt_bytes(token).decode("utf-8")

    @classmethod
    def is_encrypted(cls, value: object) -> bool:
        return isinstance(value, str) and value.startswith(cls.PREFIX)

    def decrypt_storage(self, value: str) -> str:
        """Decode stored values, accepting legacy plaintext rows for migration."""
        if self.is_encrypted(value):
            return self.decrypt_text(value)
        return value

    def encrypt_json(self, value: Any) -> str:
        return self.encrypt_text(json.dumps(value, ensure_ascii=False, separators=(",", ":")))

    def decrypt_json(self, value: str) -> Any:
        return json.loads(self.decrypt_text(value))
