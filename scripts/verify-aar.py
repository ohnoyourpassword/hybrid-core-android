#!/usr/bin/env python3
"""Structural and ELF ABI validator for gomobile-generated Android AAR files."""
from __future__ import annotations

import hashlib
import sys
import zipfile
from pathlib import Path, PurePosixPath

EXPECTED_MACHINES = {
    "armeabi-v7a": (40, 1),  # EM_ARM, ELF32
    "arm64-v8a": (183, 2),   # EM_AARCH64, ELF64
    "x86": (3, 1),           # EM_386, ELF32
    "x86_64": (62, 2),       # EM_X86_64, ELF64
}


def fail(message: str) -> None:
    raise SystemExit(f"FAIL: {message}")


def parse_elf_header(data: bytes, label: str) -> tuple[int, int]:
    if len(data) < 20 or data[:4] != b"\x7fELF":
        fail(f"{label} is not an ELF shared library")
    elf_class = data[4]
    endian = data[5]
    if endian not in (1, 2):
        fail(f"{label} has an invalid ELF byte order")
    byteorder = "little" if endian == 1 else "big"
    machine = int.from_bytes(data[18:20], byteorder)
    if elf_class not in (1, 2):
        fail(f"{label} has invalid ELF class {elf_class}")
    return machine, elf_class


def find_native_entries(archive: zipfile.ZipFile) -> dict[str, list[str]]:
    result: dict[str, list[str]] = {}
    for info in archive.infolist():
        if info.is_dir() or not info.filename.endswith(".so"):
            continue
        parts = PurePosixPath(info.filename).parts
        for abi in EXPECTED_MACHINES:
            if abi in parts:
                result.setdefault(abi, []).append(info.filename)
    return result


def verify(path: Path, required_abis: list[str]) -> None:
    if not path.is_file():
        fail(f"AAR not found: {path}")
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    try:
        with zipfile.ZipFile(path) as aar:
            names = set(aar.namelist())
            if "classes.jar" not in names:
                fail(f"{path.name}: classes.jar missing")
            if "AndroidManifest.xml" not in names:
                fail(f"{path.name}: AndroidManifest.xml missing")
            native = find_native_entries(aar)
            if not native:
                fail(f"{path.name}: no ABI-scoped .so files found (expected jni/<abi>/*.so)")
            missing = [abi for abi in required_abis if abi not in native]
            if missing:
                fail(f"{path.name}: required ABI(s) missing: {', '.join(missing)}; found {', '.join(sorted(native))}")
            for abi in required_abis:
                expected_machine, expected_class = EXPECTED_MACHINES[abi]
                for member in native[abi]:
                    machine, elf_class = parse_elf_header(aar.read(member), f"{path.name}:{member}")
                    if machine != expected_machine or elf_class != expected_class:
                        fail(f"{path.name}:{member}: ELF machine/class={machine}/{elf_class}, expected {expected_machine}/{expected_class} for {abi}")
            classes_data = aar.read("classes.jar")
            with zipfile.ZipFile(__import__("io").BytesIO(classes_data)) as classes:
                class_entries = [n for n in classes.namelist() if n.endswith(".class")]
                if not class_entries:
                    fail(f"{path.name}: classes.jar contains no .class files")
                api_entries = [n for n in class_entries if n.startswith("io/nekohasekai/")]
            print(f"AAR: {path.name}")
            print(f"  SHA256: {digest}")
            print(f"  Classes: {len(class_entries)} ({len(api_entries)} under io/nekohasekai/)")
            print("  Native ABIs: " + ", ".join(f"{abi} ({len(members)} .so)" for abi, members in sorted(native.items())))
            if not api_entries:
                print("  WARNING: no classes under io/nekohasekai/; inspect generated Java package before wiring Kotlin calls.")
    except zipfile.BadZipFile:
        fail(f"{path} is not a valid ZIP/AAR archive")


def main() -> None:
    if len(sys.argv) < 3:
        raise SystemExit("Usage: verify-aar.py <file.aar> <required-abi> [required-abi ...]")
    path = Path(sys.argv[1])
    required = sys.argv[2:]
    unknown = [abi for abi in required if abi not in EXPECTED_MACHINES]
    if unknown:
        fail(f"unknown ABI name(s): {', '.join(unknown)}")
    verify(path, required)


if __name__ == "__main__":
    main()
