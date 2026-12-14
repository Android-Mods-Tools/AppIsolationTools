"""取り込み時と配布時に同じ条件で内蔵モジュールを検証する。"""
import hashlib
import io
import re
from zipfile import ZipFile

MODULE_ID = "app_isolation_zn"
ZIP_NAME = MODULE_ID + ".zip"
MAX_METADATA = 4096
MAX_ZIP = 8 * 1024 * 1024
MAX_EXPANDED = 16 * 1024 * 1024
BINARIES = {"zygisk/arm64-v8a.so": "sha256.so", "bin/zn-umount-sync": "sha256.sync"}


def check(condition, message):
    if not condition:
        raise ValueError(message)


def read_entry(archive, name, limit):
    matches = [item for item in archive.infolist() if item.filename == name]
    check(len(matches) == 1 and 0 < matches[0].file_size <= limit, "不正な項目 " + name)
    with archive.open(matches[0]) as stream:
        data = stream.read(limit + 1)
    check(len(data) == matches[0].file_size, "サイズ不一致 " + name)
    return data


def verify_zn(metadata, payload, source):
    check(0 < len(metadata) <= MAX_METADATA and 0 < len(payload) <= MAX_ZIP, "サイズの上限を超えています")
    props = {}
    for line in metadata.decode().splitlines():
        if not line.strip():
            continue
        key, value = line.split("=", 1)
        check(key.strip() not in props, "キーが重複しています")
        props[key.strip()] = value.strip()
    check(props["api"] == "1" and props["abi"] == "arm64-v8a", "API または ABI が不正です")
    check(props["moduleId"] == MODULE_ID and props["version"], "モジュールの識別情報が不正です")
    check(re.fullmatch(r"[0-9]+", props["versionCode"]) and 0 < int(props["versionCode"]) <= 2147483647,
          "版番号が不正です")
    check(re.fullmatch(r"[0-9a-f]{40}", source) and props["source"] == source, "ZN のソース版が一致しません")
    for key in ("sha256.zip", *BINARIES.values()):
        check(re.fullmatch(r"[0-9a-f]{64}", props.get(key, "")), key + " が未指定または不正です")
    check(hashlib.sha256(payload).hexdigest() == props["sha256.zip"], "ZIP のハッシュが一致しません")
    with ZipFile(io.BytesIO(payload)) as archive:
        entries = archive.infolist()
        check(len(entries) <= 128 and sum(item.file_size for item in entries) <= MAX_EXPANDED,
              "展開サイズまたは項目数が上限を超えています")
        check(all(not item.filename.startswith("/") and ".." not in item.filename.split("/") for item in entries),
              "ZIP 内のパスが不正です")
        for name, key in BINARIES.items():
            data = read_entry(archive, name, MAX_EXPANDED)
            check(hashlib.sha256(data).hexdigest() == props[key], name + " のハッシュが一致しません")
            check(len(data) >= 64 and data[:6] == b"\x7fELF\x02\x01" and data[18:20] == b"\xb7\x00",
                  name + " は AArch64 ELF64 ではありません")
            check(source[:7].encode() in data, name + " にソース版がありません")
