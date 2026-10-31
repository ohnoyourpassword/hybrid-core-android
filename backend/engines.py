from __future__ import annotations

import asyncio
import json
import os
import shutil
import sys
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from .config_builder import ConfigBuildError, build_singbox_config, build_xray_config
from .models import Profile
from .settings import DEFAULT_SETTINGS


class EngineError(RuntimeError):
    pass


@dataclass
class ProcessHandle:
    name: str
    process: asyncio.subprocess.Process
    log_file: Any
    config_path: Path


class EngineRuntime:
    def __init__(self, root: Path, sing_box_bin: str | None = None, xray_bin: str | None = None) -> None:
        self.root = root
        self.root.mkdir(parents=True, exist_ok=True)
        try:
            os.chmod(self.root, 0o700)
        except OSError:
            pass
        self.sing_box_bin = sing_box_bin or os.environ.get("SING_BOX_BIN", "sing-box")
        self.xray_bin = xray_bin or os.environ.get("XRAY_BIN", "xray")
        self.processes: dict[str, ProcessHandle] = {}
        self._lock = asyncio.Lock()
        self._logs = self.root / "logs"
        self._configs = self.root / "runtime"
        self._logs.mkdir(exist_ok=True)
        self._configs.mkdir(exist_ok=True)
        self._mode: str | None = None
        self._profile_id: str | None = None
        self._connected_at: float | None = None
        self._tun_enabled = False
        self._distribution: dict[str, Any] = {}

    def _binary(self, value: str) -> str:
        resolved = shutil.which(value) if os.path.sep not in value else value
        if not resolved or not Path(resolved).is_file():
            raise EngineError(f"Исполняемый файл не найден: {value}")
        return str(Path(resolved).resolve())

    def _write_config(self, name: str, config: dict[str, Any]) -> Path:
        target = self._configs / f"{name}.json"
        fd, temporary = tempfile.mkstemp(prefix=f"{name}-", suffix=".tmp", dir=self._configs)
        try:
            if hasattr(os, "fchmod"):
                os.fchmod(fd, 0o600)
            with os.fdopen(fd, "w", encoding="utf-8") as stream:
                json.dump(config, stream, ensure_ascii=False, indent=2)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, target)
            try:
                os.chmod(target, 0o600)
            except OSError:
                pass
        except Exception:
            try:
                os.unlink(temporary)
            except OSError:
                pass
            raise
        return target

    async def _run_capture(self, command: list[str], timeout: float = 20) -> tuple[int, bytes, bytes]:
        process = await asyncio.create_subprocess_exec(
            *command,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
            stdin=asyncio.subprocess.DEVNULL,
        )
        try:
            stdout, stderr = await asyncio.wait_for(process.communicate(), timeout=timeout)
        except asyncio.TimeoutError:
            process.kill()
            await process.wait()
            raise EngineError("Проверка конфигурации превысила допустимое время")
        return process.returncode or 0, stdout, stderr

    async def _validate(self, name: str, binary: str, config_path: Path, timeout: float = 20) -> None:
        if name == "sing-box":
            command = [binary, "check", "-c", str(config_path)]
        else:
            command = [binary, "run", "-test", "-c", str(config_path)]
        return_code, stdout, stderr = await self._run_capture(command, timeout=timeout)
        if return_code != 0:
            detail = (stderr or stdout).decode("utf-8", "replace")[-4000:]
            raise EngineError(f"Проверка конфигурации {name} завершилась ошибкой: {detail}")

    async def _wait_port(self, host: str, port: int, timeout: float = 8.0) -> None:
        deadline = asyncio.get_running_loop().time() + timeout
        while asyncio.get_running_loop().time() < deadline:
            for item in self.processes.values():
                if item.process.returncode is not None:
                    raise EngineError(f"Процесс {item.name} завершился до открытия локального порта")
            try:
                _, writer = await asyncio.open_connection(host, port)
                writer.close()
                await writer.wait_closed()
                return
            except OSError:
                await asyncio.sleep(0.1)
        raise EngineError(f"Локальный порт {host}:{port} не открылся за {timeout:.1f} секунд")

    async def _start_process(self, name: str, binary: str, config_path: Path, args: list[str]) -> None:
        log_path = self._logs / f"{name}.log"
        log_file = log_path.open("ab", buffering=0)
        try:
            process = await asyncio.create_subprocess_exec(
                binary,
                *args,
                stdout=log_file,
                stderr=asyncio.subprocess.STDOUT,
                stdin=asyncio.subprocess.DEVNULL,
            )
        except Exception:
            log_file.close()
            raise
        self.processes[name] = ProcessHandle(name, process, log_file, config_path)
        await asyncio.sleep(0.35)
        if process.returncode is not None:
            raise EngineError(f"{name} завершился при запуске, код {process.returncode}. Лог: {log_path}")

    @staticmethod
    def _supports_xray(profile: Profile) -> bool:
        return profile.protocol in {"vless", "vmess", "trojan", "shadowsocks"} and profile.transport.get("type", "tcp") in {"tcp", "ws", "grpc", "httpupgrade"}

    async def start(
        self,
        profile: Profile,
        mode: str,
        xray_domains: list[str] | None = None,
        enable_tun: bool = False,
        settings: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        async with self._lock:
            await self._stop_unlocked()
            if mode not in {"sing-box", "xray", "hybrid"}:
                raise EngineError("Неизвестный режим движка")
            options = settings or DEFAULT_SETTINGS
            proxy = options.get("proxy", DEFAULT_SETTINGS["proxy"])
            advanced = options.get("advanced", DEFAULT_SETTINGS["advanced"])
            tun_enabled = enable_tun or bool(options.get("tun", {}).get("enabled", False))
            xray_domains = sorted({str(domain).strip().lower().lstrip(".") for domain in (xray_domains or options.get("engine", {}).get("xray_domains", [])) if str(domain).strip()})
            if mode in {"xray", "hybrid"} and not self._supports_xray(profile):
                raise EngineError(f"Протокол {profile.protocol} или его транспорт не поддерживается Xray. Выберите sing-box.")
            if mode == "hybrid" and not xray_domains:
                raise EngineError("Для Hybrid задайте хотя бы один домен для маршрутизации через Xray")
            if mode == "hybrid" and profile.protocol in {"hysteria2", "tuic"}:
                raise EngineError("Этот профиль поддерживается sing-box, но не Xray; Hybrid для него недоступен")
            if tun_enabled and mode in {"xray", "hybrid"}:
                if mode == "xray":
                    self._validate_port_pair(int(proxy.get("mixed_port", 2080)), int(proxy.get("xray_socks_port", 2081)))
                else:
                    self._validate_port_pair(int(proxy.get("mixed_port", 2080)), int(proxy.get("xray_socks_port", 2081)))
            started: list[str] = []
            try:
                if mode == "sing-box":
                    sing_binary = self._binary(self.sing_box_bin)
                    sing_config = self._write_config(
                        "sing-box",
                        build_singbox_config(profile, enable_tun=tun_enabled, settings=options),
                    )
                    await self._validate("sing-box", sing_binary, sing_config, float(advanced.get("connect_timeout_seconds", 20)))
                    await self._start_process("sing-box", sing_binary, sing_config, ["run", "-c", str(sing_config)])
                    started.append("sing-box")
                elif mode == "xray":
                    xray_binary = self._binary(self.xray_bin)
                    xray_port = int(proxy.get("xray_socks_port", 2081)) if tun_enabled else int(proxy.get("mixed_port", 2080))
                    xray_options = dict(options)
                    if tun_enabled:
                        xray_options["dns"] = {**options.get("dns", {}), "enabled": False}
                    xray_config = self._write_config("xray", build_xray_config(profile, xray_port, xray_options))
                    await self._validate("xray", xray_binary, xray_config, float(advanced.get("connect_timeout_seconds", 20)))
                    await self._start_process("xray", xray_binary, xray_config, ["run", "-c", str(xray_config)])
                    started.append("xray")
                    await self._wait_port("127.0.0.1", xray_port, float(advanced.get("process_start_timeout_seconds", 8)))
                    if tun_enabled:
                        sing_binary = self._binary(self.sing_box_bin)
                        adapter_config = self._write_config(
                            "sing-box-tun-adapter",
                            build_singbox_config(profile, xray_port=xray_port, enable_tun=True, settings=options, socks_outbound_only=True),
                        )
                        await self._validate("sing-box", sing_binary, adapter_config, float(advanced.get("connect_timeout_seconds", 20)))
                        await self._start_process("sing-box-tun-adapter", sing_binary, adapter_config, ["run", "-c", str(adapter_config)])
                        started.append("sing-box-tun-adapter")
                else:
                    xray_binary = self._binary(self.xray_bin)
                    xray_port = int(proxy.get("xray_socks_port", 2081))
                    xray_options = dict(options)
                    xray_options["dns"] = {**options.get("dns", {}), "enabled": False}
                    xray_config = self._write_config("xray", build_xray_config(profile, xray_port, xray_options))
                    await self._validate("xray", xray_binary, xray_config, float(advanced.get("connect_timeout_seconds", 20)))
                    await self._start_process("xray", xray_binary, xray_config, ["run", "-c", str(xray_config)])
                    started.append("xray")
                    await self._wait_port("127.0.0.1", xray_port, float(advanced.get("process_start_timeout_seconds", 8)))
                    sing_binary = self._binary(self.sing_box_bin)
                    sing_config = self._write_config(
                        "sing-box",
                        build_singbox_config(profile, xray_port=xray_port, xray_domains=xray_domains, enable_tun=tun_enabled, settings=options),
                    )
                    await self._validate("sing-box", sing_binary, sing_config, float(advanced.get("connect_timeout_seconds", 20)))
                    await self._start_process("sing-box", sing_binary, sing_config, ["run", "-c", str(sing_config)])
                    started.append("sing-box")

                self._mode = mode
                self._profile_id = profile.id
                self._connected_at = time.time()
                self._tun_enabled = tun_enabled
                self._distribution = {
                    "strategy": options.get("engine", {}).get("hybrid_distribution", "domain"),
                    "xray_domains": xray_domains if mode == "hybrid" else [],
                    "whole_connection_assignment": True,
                    "description": "Доменное назначение целых соединений: совпавшие домены идут через Xray SOCKS, остальной трафик через sing-box. Это не случайная балансировка 50/50; отдельный TCP-поток не делится.",
                    "xray_connection_policy": "domain_suffix",
                    "sing_box_default": True,
                }
                return {
                    "mode": mode,
                    "running": started,
                    "profile_id": profile.id,
                    "tun_enabled": tun_enabled,
                    "connection_type": "tun" if tun_enabled else "local_proxy",
                    "hybrid_distribution": self._distribution,
                    "local_proxy": {"listen": proxy.get("listen", "127.0.0.1"), "port": proxy.get("mixed_port", 2080), "type": "mixed" if mode != "xray" or tun_enabled else "socks"},
                }
            except Exception:
                await self._stop_unlocked()
                raise

    @staticmethod
    def _validate_port_pair(first: int, second: int) -> None:
        if first == second:
            raise EngineError("Локальные порты движков должны различаться")

    async def _stop_unlocked(self) -> None:
        for name in reversed(list(self.processes)):
            handle = self.processes.pop(name)
            try:
                if handle.process.returncode is None:
                    handle.process.terminate()
                    try:
                        await asyncio.wait_for(handle.process.wait(), timeout=5)
                    except asyncio.TimeoutError:
                        handle.process.kill()
                        await handle.process.wait()
            finally:
                if not handle.log_file.closed:
                    handle.log_file.close()
        self._mode = None
        self._profile_id = None
        self._connected_at = None
        self._tun_enabled = False
        self._distribution = {}

    async def stop(self) -> None:
        async with self._lock:
            await self._stop_unlocked()

    def status(self) -> dict[str, Any]:
        result: dict[str, Any] = {}
        for name, handle in list(self.processes.items()):
            result[name] = {
                "running": handle.process.returncode is None,
                "pid": handle.process.pid,
                "return_code": handle.process.returncode,
                "config": str(handle.config_path),
            }
        alive = bool(result) and all(item["running"] for item in result.values())
        if result and not alive:
            state = "error"
        elif alive:
            state = "connected"
        else:
            state = "disconnected"
        return {
            "engines": result,
            "connected": alive,
            "state": state,
            "mode": self._mode,
            "profile_id": self._profile_id,
            "uptime_seconds": int(time.time() - self._connected_at) if alive and self._connected_at else 0,
            "tun_enabled": self._tun_enabled,
            "connection_type": "tun" if self._tun_enabled else "local_proxy",
            "hybrid_distribution": self._distribution,
        }
