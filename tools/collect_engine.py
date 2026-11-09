#!/usr/bin/env python3
"""Import a clean, pinned ARM64 build. Target-app APKs are never inputs."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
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
    (output / "arm64-v8a").mkdir(parents=True, exist_ok=True)
    properties = ["api=1", "abi=arm64-v8a", "source=" + source]
    for name, path in files.items():
        data = path.read_bytes()
        assert data[:6] == b"\x7fELF\x02\x01" and int.from_bytes(data[18:20], "little") == 183
        assert source[:7].encode() in data, "Rebuild engine binaries after the source commit"
        assert 0 < len(data) <= 16777216
        shutil.copy2(path, output / "arm64-v8a" / name)
        properties.append("sha256." + name + "=" + hashlib.sha256(data).hexdigest())
    (output / "engine.properties").write_text("\n".join(properties) + "\n")
    (ROOT / "engine-source.json").write_text(json.dumps({"repository": "https://github.com/ryuya0124/app-isolation-engine", "commit": source, "api": 1, "upstreamRepository": "https://github.com/OnyxZygisk/OnyxZygisk", "upstream": "820b68b31527c41d5decf4a47765167ebe795dc8"}, indent=2) + "\n")
    print("Imported verified ARM64 engine from " + source)

if __name__ == "__main__":
    main()
