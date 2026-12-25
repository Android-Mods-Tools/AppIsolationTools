#!/usr/bin/env python3
"""秘密鍵を公開せずに配布用 APK を作成し検証する。"""
import argparse
import hashlib
import json
import os
import re
from pathlib import Path
import subprocess
import tempfile
import zipfile
import io

from engine_elf import LOADER_ASSET, verify_elf
from zn_payload import MAX_METADATA, MAX_ZIP, MODULE_ID, ZIP_NAME, read_entry, verify_zn

ROOT = Path(__file__).resolve().parent.parent
TOOLS = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk")) / "build-tools/37.0.0"


def run(*args):
    return subprocess.run([str(a) for a in args], cwd=ROOT, capture_output=True, text=True, check=True).stdout


def verify_entries(archive):
    jar_signature = re.compile(r"META-INF/(?:MANIFEST[.]MF|[^/]+[.](?:SF|RSA|DSA|EC)|SIG-[^/]+)", re.IGNORECASE)
    for entry in archive.infolist():
        if jar_signature.fullmatch(entry.filename):
            raise ValueError("JAR 署名ファイルが残っています: " + entry.filename)
        if re.fullmatch(r"classes[0-9]*[.]dex", entry.filename) and entry.compress_type != zipfile.ZIP_DEFLATED:
            raise ValueError("DEX が圧縮されていません: " + entry.filename)
    if "classes.dex" not in archive.namelist():
        raise ValueError("classes.dex がありません")
    prefix = "assets/engine/arm64-v8a/"
    if prefix + "libzygisk.so" in archive.namelist():
        raise ValueError("旧形式のローダーが残っています")
    if archive.getinfo(prefix + LOADER_ASSET).compress_type != zipfile.ZIP_DEFLATED:
        raise ValueError("ローダーが圧縮されていません")


def validate(apk):
    badging = run(TOOLS / "aapt2", "dump", "badging", apk)
    assert "name='dev.ryuya.appisolationtools'" in badging and "targetSdkVersion:'37'" in badging
    assert "minSdkVersion:'35'" in badging
    assert "application-debuggable" not in badging and "android.permission.INTERNET" not in badging
    with zipfile.ZipFile(apk) as archive:
        verify_entries(archive)
        metadata = read_entry(archive, "assets/engine/engine.properties", MAX_METADATA)
        properties = dict(line.split("=", 1) for line in metadata.decode().splitlines())
        assert properties["abi"] == "arm64-v8a" and properties["asset.libzygisk.so"] == LOADER_ASSET
        pin = json.loads((ROOT / "engine-source.json").read_text())
        assert properties["api"] == "1" and properties["source"] == pin["commit"]
        assert pin["znModule"] == MODULE_ID
        verify_zn(read_entry(archive, "assets/engine/zn/zn.properties", MAX_METADATA),
                  read_entry(archive, "assets/engine/zn/" + ZIP_NAME, MAX_ZIP), pin["commit"])
        for name in ("libzygisk.so", "zygiskd64"):
            asset = LOADER_ASSET if name == "libzygisk.so" else name
            data = read_entry(archive, "assets/engine/arm64-v8a/" + asset, 16 * 1024 * 1024)
            assert hashlib.sha256(data).hexdigest() == properties["sha256." + name]
            # 配備済みの外部ビルドと同一のローダーだけは、再ビルドまで警告に留める。
            legacy = name == "libzygisk.so" and properties["sha256." + name] == (
                "ff0f5c18ab76dc79811fd11b43ed9f4fb8a1d2c5bb4b556396e8a43c4fcfc2f8"
            )
            verify_elf(data, name, allow_legacy=legacy)
    manifest = run(TOOLS / "aapt2", "dump", "xmltree", "--file", "AndroidManifest.xml", apk)
    assert "E: service" not in manifest and "E: receiver" not in manifest
    assert not any(s in manifest.lower() for s in ("testactivity", "probeactivity", "fixtureactivity", "instrumentation", "xposed"))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--source-ref", default="HEAD")
    p.add_argument("--skip-tests", action="store_true")
    p.add_argument("--check-release-apk", type=Path)
    args = p.parse_args()
    if args.check_release_apk:
        validate(args.check_release_apk.resolve())
        print("Release APK structure verified")
        return
    run("git", "diff", "--exit-code", args.source_ref, "--", ".")
    assert not run("git", "ls-files", "--others", "--exclude-standard").strip(), "Commit sources first"
    print("Building release, tests, lint and dependency catalog", flush=True)
    tasks = [":app:assembleRelease", ":app:lintRelease", ":app:writeRuntimeDependencyList"]
    if not args.skip_tests: tasks.append(":app:testDebugUnitTest")
    run(ROOT / "gradlew", *tasks)
    run("python3", "tools/legal_catalog.py", "--check")
    output = ROOT / "app/build/outputs/apk/release"
    metadata = json.loads((output / "output-metadata.json").read_text())
    assert metadata["variantName"] == "release" and len(metadata["elements"]) == 1
    item = metadata["elements"][0]
    version = item["versionName"]
    unsigned = output / item["outputFile"]
    validate(unsigned)
    signing = ROOT / ".signing"
    assert (signing / "release.keystore").is_file() and (signing / "password").is_file()
    dist = ROOT / "dist"
    dist.mkdir(exist_ok=True)
    apk = dist / f"AppIsolationTools-{version}-release.apk"
    with tempfile.TemporaryDirectory() as temp:
        aligned = Path(temp) / "aligned.apk"
        run(TOOLS / "zipalign", "-P", "16", "-f", "4", unsigned, aligned)
        run(TOOLS / "apksigner", "sign", "--v1-signing-enabled", "false", "--ks", signing / "release.keystore", "--ks-key-alias", "appisolationtools-release", "--ks-pass", "file:" + str(signing / "password"), "--debuggable-apk-permitted", "false", "--out", apk, aligned)
    signature = run(TOOLS / "apksigner", "verify", "--verbose", "--print-certs", apk)
    certificate = (ROOT / "release-certificate.sha256").read_text().strip()
    assert certificate in signature
    run(TOOLS / "zipalign", "-c", "-P", "16", "4", apk)
    validate(apk)
    proof = dist / f"AppIsolationTools-{version}-signature.txt"
    proof.write_text(signature)
    source = dist / f"AppIsolationTools-{version}-source.zip"
    run("git", "archive", "--format=zip", "--prefix=AppIsolationTools/", "--output=" + str(source), args.source_ref)
    engine = ROOT.parent / "OnyxZygisk"
    pin = json.loads((ROOT / "engine-source.json").read_text())
    # 作業ツリーが進んでいても固定コミットのソースを収録する。
    run("git", "-C", engine, "cat-file", "-e", pin["commit"] + "^{commit}")
    assert not run("git", "-C", engine, "status", "--porcelain").strip()
    with zipfile.ZipFile(source, "a", compression=zipfile.ZIP_DEFLATED) as archive:
        def add_repository(folder, prefix, ref):
            content = subprocess.check_output(["git", "-C", str(folder), "archive", "--format=zip", ref])
            with zipfile.ZipFile(io.BytesIO(content)) as nested:
                for name in nested.namelist():
                    if not name.endswith("/"):
                        archive.writestr(prefix + name, nested.read(name))
        add_repository(engine, "OnyxZygisk/", pin["commit"])
        submodule = engine / "loader/src/external/csoloader"
        gitlink = run("git", "-C", engine, "ls-tree", pin["commit"], "--", "loader/src/external/csoloader").split()
        assert gitlink[:2] == ["160000", "commit"], "Expected pinned loader submodule"
        commit = gitlink[2]
        run("git", "-C", submodule, "cat-file", "-e", commit + "^{commit}")
        add_repository(submodule, "OnyxZygisk/loader/src/external/csoloader/", commit)
    sums = dist / f"SHA256SUMS-{version}.txt"
    sums.write_text("".join(hashlib.sha256(f.read_bytes()).hexdigest() + "  " + f.name + "\n" for f in [apk, source, proof]))
    print("Signed release verified: " + apk.name)


if __name__ == "__main__":
    main()
