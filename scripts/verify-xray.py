#!/usr/bin/env python3
"""Inspect an Xray Android executable ZIP without running the binary."""
from __future__ import annotations

import hashlib
import sys
import zipfile
from pathlib import Path

EXPECTED = {
    "arm64-v8a": (183, "/system/bin/linker64"),
    "x86_64": (62, "/system/bin/linker64"),
}


def fail(message: str) -> None:
    raise SystemExit(f"FAIL: {message}")


def android_api_from_notes(data: bytes, phoff: int, phentsize: int, phnum: int) -> int | None:
    for index in range(phnum):
        start = phoff + index * phentsize
        if start + 56 > len(data):
            fail("malformed ELF program header table")
        p_type = int.from_bytes(data[start:start + 4], "little")
        if p_type != 4:  # PT_NOTE
            continue
        offset = int.from_bytes(data[start + 8:start + 16], "little")
        size = int.from_bytes(data[start + 32:start + 40], "little")
        end = min(offset + size, len(data))
        cursor = offset
        while cursor + 12 <= end:
            namesz = int.from_bytes(data[cursor:cursor + 4], "little")
            descsz = int.from_bytes(data[cursor + 4:cursor + 8], "little")
            note_type = int.from_bytes(data[cursor + 8:cursor + 12], "little")
            name_start = cursor + 12
            name_end = name_start + namesz
            desc_start = (name_end + 3) & ~3
            desc_end = desc_start + descsz
            if desc_end > end:
                break
            name = data[name_start:name_end].rstrip(b"\0")
            desc = data[desc_start:desc_end]
            if name == b"Android" and note_type == 1 and len(desc) >= 4:
                return int.from_bytes(desc[:4], "little")
            cursor = (desc_end + 3) & ~3
    return None


def inspect_elf(data: bytes, expected_machine: int, expected_interp: str, label: str) -> int:
    if len(data) < 64 or data[:4] != b"\x7fELF":
        fail(f"{label}: xray is not ELF")
    if data[4] != 2 or data[5] != 1:
        fail(f"{label}: expected 64-bit little-endian ELF")
    e_type = int.from_bytes(data[16:18], "little")
    e_machine = int.from_bytes(data[18:20], "little")
    if e_type != 3:
        fail(f"{label}: expected PIE (ET_DYN=3), got e_type={e_type}")
    if e_machine != expected_machine:
        fail(f"{label}: expected e_machine={expected_machine}, got {e_machine}")

    phoff = int.from_bytes(data[32:40], "little")
    phentsize = int.from_bytes(data[54:56], "little")
    phnum = int.from_bytes(data[56:58], "little")
    interpreter = None
    for index in range(phnum):
        start = phoff + index * phentsize
        if start + 56 > len(data):
            fail(f"{label}: malformed program header table")
        p_type = int.from_bytes(data[start:start + 4], "little")
        if p_type == 3:  # PT_INTERP
            offset = int.from_bytes(data[start + 8:start + 16], "little")
            size = int.from_bytes(data[start + 32:start + 40], "little")
            interpreter = data[offset:offset + size].rstrip(b"\0").decode("ascii", "replace")
            break
    if interpreter != expected_interp:
        fail(f"{label}: expected Android interpreter {expected_interp}, got {interpreter!r}")
    android_api = android_api_from_notes(data, phoff, phentsize, phnum)
    if android_api is None:
        fail(f"{label}: Android API note not found")
    if android_api < 24:
        fail(f"{label}: Android API note says {android_api}, expected >= 24")
    return android_api


def main() -> None:
    if len(sys.argv) != 3 or sys.argv[2] not in EXPECTED:
        raise SystemExit("Usage: verify-xray.py <xray-android.zip> <arm64-v8a|x86_64>")
    path = Path(sys.argv[1])
    abi = sys.argv[2]
    if not path.is_file():
        fail(f"archive not found: {path}")
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    try:
        with zipfile.ZipFile(path) as archive:
            candidates = [name for name in archive.namelist() if Path(name).name == "xray"]
            if len(candidates) != 1:
                fail(f"expected exactly one xray executable, found {len(candidates)}")
            member = candidates[0]
            data = archive.read(member)
    except zipfile.BadZipFile:
        fail(f"{path} is not a valid ZIP archive")
    machine, interpreter = EXPECTED[abi]
    android_api = inspect_elf(data, machine, interpreter, f"{path.name}:{member}")
    print(f"Xray archive: {path.name}")
    print(f"  SHA256: {digest}")
    print(f"  ABI: {abi}")
    print(f"  Android API note: {android_api}")
    print(f"  Size: {len(data):,} bytes")
    print(f"  ELF: 64-bit PIE; Android interpreter {interpreter}")
    print("  Note: inspected only; executable was not run or packaged into APK.")


if __name__ == "__main__":
    main()
