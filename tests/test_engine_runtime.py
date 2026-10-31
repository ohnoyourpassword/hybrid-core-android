from __future__ import annotations

import asyncio
import json
import os
import tempfile
import textwrap
import unittest
from pathlib import Path

from backend.engines import EngineRuntime
from backend.parser import parse_profile
from backend.settings import DEFAULT_SETTINGS


FAKE_ENGINE = r'''#!/usr/bin/env python3
import json
import socket
import sys
import time
from pathlib import Path

args = sys.argv[1:]
if not args:
    raise SystemExit(2)
if args[0] == "check" or "-test" in args:
    raise SystemExit(0)
try:
    config_path = Path(args[args.index("-c") + 1])
    config = json.loads(config_path.read_text(encoding="utf-8"))
except Exception:
    raise SystemExit(3)
listeners = []
for inbound in config.get("inbounds", []):
    port = inbound.get("listen_port", inbound.get("port"))
    if port:
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind((inbound.get("listen", "127.0.0.1"), int(port)))
        sock.listen(8)
        sock.settimeout(0.2)
        listeners.append(sock)
try:
    while True:
        for listener in listeners:
            try:
                connection, _ = listener.accept()
                connection.close()
            except socket.timeout:
                pass
        time.sleep(0.03)
finally:
    for listener in listeners:
        listener.close()
'''


@unittest.skipIf(os.name == "nt", "Fake engine fixture uses POSIX executable scripts")
class EngineRuntimeIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.sing_binary = self.root / "fake-sing-box"
        self.xray_binary = self.root / "fake-xray"
        for path in (self.sing_binary, self.xray_binary):
            path.write_text(textwrap.dedent(FAKE_ENGINE), encoding="utf-8")
            path.chmod(0o700)
        self.profile = parse_profile(
            "vless://11111111-1111-4111-8111-111111111111@edge.example:443?security=tls&sni=edge.example#Test"
        )
        self.settings = json.loads(json.dumps(DEFAULT_SETTINGS))
        self.settings["proxy"]["mixed_port"] = 28380
        self.settings["proxy"]["xray_socks_port"] = 28381
        self.settings["dns"]["enabled"] = False

    def tearDown(self):
        self.temporary.cleanup()

    def test_singbox_mode_launches_and_stops(self):
        async def scenario():
            runtime = EngineRuntime(self.root / "runtime", str(self.sing_binary), str(self.xray_binary))
            result = await runtime.start(self.profile, "sing-box", settings=self.settings)
            self.assertEqual(result["running"], ["sing-box"])
            self.assertTrue(runtime.status()["connected"])
            await runtime.stop()
            self.assertFalse(runtime.status()["connected"])
        asyncio.run(scenario())

    def test_xray_mode_launches_local_socks(self):
        async def scenario():
            runtime = EngineRuntime(self.root / "runtime-xray", str(self.sing_binary), str(self.xray_binary))
            result = await runtime.start(self.profile, "xray", settings=self.settings)
            self.assertEqual(result["running"], ["xray"])
            self.assertEqual(result["local_proxy"]["type"], "socks")
            await runtime.stop()
        asyncio.run(scenario())

    def test_hybrid_launches_both_and_uses_whole_connection_policy(self):
        async def scenario():
            runtime = EngineRuntime(self.root / "runtime-hybrid", str(self.sing_binary), str(self.xray_binary))
            result = await runtime.start(
                self.profile,
                "hybrid",
                ["example.org"],
                False,
                self.settings,
            )
            self.assertEqual(set(result["running"]), {"xray", "sing-box"})
            self.assertTrue(result["hybrid_distribution"]["whole_connection_assignment"])
            self.assertEqual(result["hybrid_distribution"]["xray_connection_policy"], "domain_suffix")
            self.assertIn("не случайная балансировка 50/50", result["hybrid_distribution"]["description"])
            await runtime.stop()
        asyncio.run(scenario())


if __name__ == "__main__":
    unittest.main()
