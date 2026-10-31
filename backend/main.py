from __future__ import annotations

import asyncio
import json
import os
import platform
import shutil
import socket
import time
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Literal

from fastapi import FastAPI, HTTPException, Query
from pydantic import BaseModel, Field, HttpUrl

from .engines import EngineError, EngineRuntime
from .config_builder import ConfigBuildError
from .models import Profile
from .service import SubscriptionError, SubscriptionService
from .settings import SettingsError, SettingsStore
from .store import ProfileStore


ROOT = Path(os.environ.get("HYBRID_CORE_HOME", Path.home() / ".hybrid-core")).expanduser().resolve()
ROOT.mkdir(parents=True, exist_ok=True)
try:
    ROOT.chmod(0o700)
except OSError:
    pass
store = ProfileStore(ROOT / "profiles.sqlite3")
settings_store = SettingsStore(ROOT / "settings.json")
subscriptions = SubscriptionService()
runtime = EngineRuntime(ROOT / "runtime")
event_log = ROOT / "events.jsonl"
try:
    event_log.touch(exist_ok=True)
    event_log.chmod(0o600)
except OSError:
    pass


class ImportRequest(BaseModel):
    url: HttpUrl


class ConnectRequest(BaseModel):
    profile_id: str = Field(min_length=1, max_length=64)
    mode: Literal["sing-box", "xray", "hybrid"] | None = None
    xray_domains: list[str] | None = Field(default=None, max_length=1000)
    enable_tun: bool | None = None


class SettingsRequest(BaseModel):
    settings: dict[str, Any]


class BackupRequest(BaseModel):
    backup: dict[str, Any]


def record_event(level: str, message: str, **fields: Any) -> None:
    payload = {
        "time": datetime.now(timezone.utc).isoformat(),
        "level": level,
        "message": message,
        **fields,
    }
    try:
        with event_log.open("a", encoding="utf-8") as stream:
            stream.write(json.dumps(payload, ensure_ascii=False) + "\n")
    except OSError:
        pass


def tail_file(path: Path, limit: int) -> list[str]:
    if not path.exists():
        return []
    try:
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
        return lines[-limit:]
    except OSError:
        return []


async def _refresh_subscription(subscription_id: str) -> dict[str, Any]:
    url = store.get_subscription_url(subscription_id)
    if url is None:
        raise ValueError("Подписка не найдена")
    profiles = await subscriptions.fetch(url)
    return store.upsert_subscription(url, profiles)


async def _subscription_scheduler() -> None:
    initial_pass = True
    while True:
        options = settings_store.get().get("subscriptions", {})
        interval_minutes = int(options.get("auto_update_minutes", 0))
        force_update = initial_pass and bool(options.get("update_on_start", False))
        if force_update or interval_minutes > 0:
            now = datetime.now(timezone.utc)
            for item in store.list_subscriptions():
                due = force_update
                if not due and interval_minutes > 0:
                    try:
                        updated = datetime.fromisoformat(item["updated_at"])
                        due = (now - updated).total_seconds() >= interval_minutes * 60
                    except (KeyError, TypeError, ValueError):
                        due = True
                if not due:
                    continue
                try:
                    updated_item = await _refresh_subscription(item["id"])
                    record_event("info", "Подписка автоматически обновлена", subscription_id=item["id"], profile_count=updated_item["count"])
                except Exception as exc:
                    record_event("warning", "Автоматическое обновление подписки не удалось", subscription_id=item["id"], error=str(exc))
        initial_pass = False
        await asyncio.sleep(60)


@asynccontextmanager
async def lifespan(_: FastAPI):
    scheduler_task = asyncio.create_task(_subscription_scheduler())
    try:
        yield
    finally:
        scheduler_task.cancel()
        try:
            await scheduler_task
        except asyncio.CancelledError:
            pass
        await runtime.stop()


app = FastAPI(title="Hybrid Core API", version="0.2.0", lifespan=lifespan)


@app.get("/api/health")
async def health() -> dict:
    return {"status": "ok", "version": "0.2.0"}


@app.get("/api/system")
async def system_info() -> dict:
    return {
        "platform": platform.platform(),
        "python": platform.python_version(),
        "architecture": platform.machine(),
        "data_directory": str(ROOT),
    }


@app.get("/api/engines")
async def engine_info() -> dict:
    result = {}
    engine_settings = settings_store.get().get("engine", {})
    configured_paths = (
        ("sing-box", engine_settings.get("sing_box_path") or runtime.sing_box_bin),
        ("xray", engine_settings.get("xray_path") or runtime.xray_bin),
    )
    for name, configured in configured_paths:
        executable = shutil.which(configured) if os.path.sep not in configured else configured
        result[name] = {"configured_path": configured, "available": bool(executable and Path(executable).is_file()), "resolved_path": str(Path(executable).resolve()) if executable and Path(executable).is_file() else None}
    result["active"] = runtime.status()
    return result


@app.get("/api/settings")
async def get_settings() -> dict:
    return {"settings": settings_store.get()}


@app.put("/api/settings")
async def update_settings(request: SettingsRequest) -> dict:
    try:
        settings = settings_store.update(request.settings)
        record_event("info", "Настройки сохранены")
        return {"settings": settings}
    except SettingsError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc


@app.post("/api/subscriptions/import")
async def import_subscription(request: ImportRequest) -> dict:
    url = str(request.url)
    try:
        profiles = await subscriptions.fetch(url)
        subscription = store.upsert_subscription(url, profiles)
        record_event("info", "Подписка импортирована", subscription_id=subscription["id"], profile_count=len(profiles))
        return {"count": len(profiles), "profiles": [p.to_dict() for p in profiles], "subscription": subscription}
    except (SubscriptionError, ValueError) as exc:
        record_event("warning", "Ошибка импорта подписки", error=str(exc))
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.get("/api/subscriptions")
async def list_subscriptions() -> dict:
    return {"subscriptions": store.list_subscriptions()}


@app.post("/api/subscriptions/{subscription_id}/refresh")
async def refresh_subscription(subscription_id: str) -> dict:
    if store.get_subscription_url(subscription_id) is None:
        raise HTTPException(status_code=404, detail="Подписка не найдена")
    try:
        url = store.get_subscription_url(subscription_id)
        profiles = await subscriptions.fetch(url)
        subscription = store.upsert_subscription(url, profiles)
        record_event("info", "Подписка обновлена", subscription_id=subscription_id, profile_count=len(profiles))
        return {"count": len(profiles), "profiles": [p.to_dict() for p in profiles], "subscription": subscription}
    except (SubscriptionError, ValueError) as exc:
        record_event("warning", "Ошибка обновления подписки", subscription_id=subscription_id, error=str(exc))
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.delete("/api/subscriptions/{subscription_id}")
async def delete_subscription(subscription_id: str) -> dict:
    if not store.delete_subscription(subscription_id):
        raise HTTPException(status_code=404, detail="Подписка не найдена")
    record_event("info", "Подписка удалена", subscription_id=subscription_id)
    return {"status": "deleted", "id": subscription_id}


@app.get("/api/profiles")
async def list_profiles() -> dict:
    return {"profiles": [profile.to_dict() for profile in store.list()]}


@app.get("/api/profiles/{profile_id}/ping")
async def ping_profile(profile_id: str, timeout: float = Query(default=3.0, ge=0.5, le=10.0)) -> dict:
    profile = store.get(profile_id)
    if profile is None:
        raise HTTPException(status_code=404, detail="Профиль не найден")
    started = time.perf_counter()
    try:
        if profile.protocol in {"hysteria2", "tuic"}:
            await asyncio.wait_for(asyncio.get_running_loop().getaddrinfo(profile.server, profile.port, type=socket.SOCK_DGRAM), timeout=timeout)
            return {"profile_id": profile_id, "reachable": None, "latency_ms": round((time.perf_counter() - started) * 1000, 1), "method": "dns_resolution", "note": "UDP endpoint is not probed; only DNS resolution was measured."}
        await asyncio.wait_for(asyncio.get_running_loop().getaddrinfo(profile.server, profile.port, type=socket.SOCK_STREAM), timeout=timeout)
        _, writer = await asyncio.wait_for(asyncio.open_connection(profile.server, profile.port), timeout=timeout)
        writer.close()
        await writer.wait_closed()
    except (OSError, asyncio.TimeoutError) as exc:
        return {"profile_id": profile_id, "reachable": False, "latency_ms": None, "method": "tcp_connect", "error": str(exc)}
    return {"profile_id": profile_id, "reachable": True, "latency_ms": round((time.perf_counter() - started) * 1000, 1), "method": "tcp_connect"}


@app.post("/api/connect")
async def connect(request: ConnectRequest) -> dict:
    profile = store.get(request.profile_id)
    if profile is None:
        raise HTTPException(status_code=404, detail="Профиль не найден")
    current_settings = settings_store.get()
    mode = request.mode or current_settings["engine"]["mode"]
    domains = request.xray_domains if request.xray_domains is not None else current_settings["engine"]["xray_domains"]
    enable_tun = request.enable_tun if request.enable_tun is not None else current_settings["tun"]["enabled"]
    engine_settings = current_settings.get("engine", {})
    if engine_settings.get("sing_box_path"):
        runtime.sing_box_bin = engine_settings["sing_box_path"]
    else:
        runtime.sing_box_bin = os.environ.get("SING_BOX_BIN", "sing-box")
    if engine_settings.get("xray_path"):
        runtime.xray_bin = engine_settings["xray_path"]
    else:
        runtime.xray_bin = os.environ.get("XRAY_BIN", "xray")
    try:
        result = await runtime.start(profile, mode, domains, enable_tun, current_settings)
        record_event("info", "Подключение запущено", mode=mode, profile_id=profile.id, engines=result["running"])
        return result
    except (EngineError, ConfigBuildError, ValueError, OSError) as exc:
        record_event("error", "Не удалось запустить подключение", mode=mode, profile_id=profile.id, error=str(exc))
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@app.post("/api/disconnect")
async def disconnect() -> dict:
    await runtime.stop()
    record_event("info", "Соединение отключено")
    return {"status": "disconnected"}


@app.get("/api/status")
async def status() -> dict:
    return runtime.status()


@app.get("/api/logs")
async def logs(limit: int = Query(default=200, ge=1, le=2000)) -> dict:
    payload = {
        "events": tail_file(event_log, limit),
        "engines": {
            "sing-box": tail_file(ROOT / "runtime" / "logs" / "sing-box.log", limit),
            "xray": tail_file(ROOT / "runtime" / "logs" / "xray.log", limit),
            "sing-box-tun-adapter": tail_file(ROOT / "runtime" / "logs" / "sing-box-tun-adapter.log", limit),
        },
    }
    return payload


@app.post("/api/backup/export")
async def backup_export() -> dict:
    record_event("info", "Создана резервная копия")
    return {
        "format": "hybrid-core-backup",
        "version": 1,
        "includes_secrets": True,
        "warning": "Файл содержит адреса подписок и учётные данные серверов. Храните его как пароль.",
        "settings": settings_store.get(),
        "data": store.export_data(),
    }


@app.post("/api/backup/import")
async def backup_import(request: BackupRequest) -> dict:
    backup = request.backup
    if backup.get("format") != "hybrid-core-backup" or backup.get("version") != 1:
        raise HTTPException(status_code=400, detail="Неизвестный формат резервной копии")
    try:
        store.import_data(backup.get("data", {}))
        if "settings" in backup:
            settings_store.update(backup["settings"])
    except (ValueError, KeyError, TypeError, SettingsError) as exc:
        raise HTTPException(status_code=400, detail=f"Некорректная резервная копия: {exc}") from exc
    record_event("info", "Резервная копия импортирована")
    return {"status": "imported", "profiles": len(store.list()), "subscriptions": len(store.list_subscriptions())}

