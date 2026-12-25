#!/usr/bin/env python3
"""コミットに対応する ARM64 の成果物だけを検証して取り込む。"""
import argparse
import hashlib
import json
from pathlib import Path
from engine_elf import LOADER_ASSET, verify_elf
from zn_payload import MAX_METADATA, MAX_ZIP, MODULE_ID, ZIP_NAME, verify_zn
import subprocess

ROOT = Path(__file__).resolve().parent.parent

def git(engine, *args):
    return subprocess.check_output(["git", "-C", str(engine), *args], text=True).strip()

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--engine", type=Path, required=True)
    args = parser.parse_args()
    engine = args.engine.resolve()
    assert not git(engine, "status", "--porcelain"), "Commit engine sources first"
    source = git(engine, "rev-parse", "HEAD")
    files = {
        "libzygisk.so": engine / "loader/build/intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out/lib/arm64-v8a/libzygisk.so",
        "zygiskd64": engine / "zygiskd/build/intermediates/rust/release/jniLibs/arm64-v8a/zygiskd",
    }
    output = ROOT / "app/src/main/assets/engine"
    build = engine / "zn-module/build"
    with (build / "zn.properties").open("rb") as stream:
        metadata = stream.read(MAX_METADATA + 1)
    with (build / ZIP_NAME).open("rb") as stream:
        payload = stream.read(MAX_ZIP + 1)
    verify_zn(metadata, payload, source)
    binaries = {}
    properties = ["api=1", "abi=arm64-v8a", "source=" + source, "asset.libzygisk.so=" + LOADER_ASSET]
    for name, path in files.items():
        with path.open("rb") as stream:
            data = stream.read(16777217)
        verify_elf(data, name)
        assert source[:7].encode() in data, "Rebuild engine binaries after the source commit"
        assert 0 < len(data) <= 16777216
        binaries[LOADER_ASSET if name == "libzygisk.so" else name] = data
        properties.append("sha256." + name + "=" + hashlib.sha256(data).hexdigest())
    # 両方の検証が完了してから、検証に使ったバイト列を保存する。
    (output / "arm64-v8a").mkdir(parents=True, exist_ok=True)
    for name, data in binaries.items():
        (output / "arm64-v8a" / name).write_bytes(data)
    # 古い生成物が残っていると、同じローダーが非圧縮でも収録される。
    (output / "arm64-v8a/libzygisk.so").unlink(missing_ok=True)
    (output / "zn").mkdir(exist_ok=True)
    (output / "zn" / ZIP_NAME).write_bytes(payload)
    (output / "zn/zn.properties").write_bytes(metadata)
    (output / "engine.properties").write_text("\n".join(properties) + "\n")
    (ROOT / "engine-source.json").write_text(json.dumps({"repository": "https://github.com/Android-Mods-Tools/app-isolation-engine", "commit": source, "api": 1, "znModule": MODULE_ID, "upstreamRepository": "https://github.com/OnyxZygisk/OnyxZygisk", "upstream": "820b68b31527c41d5decf4a47765167ebe795dc8"}, indent=2) + "\n")
    print("Imported verified ARM64 engine from " + source)

if __name__ == "__main__":
    main()
