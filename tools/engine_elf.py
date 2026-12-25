"""内蔵する ARM64 ELF の読み込み区間とページ整列を検証する。"""
import struct
import sys

LOADER_ASSET = "libzygisk.so.bin"
PAGE_SIZE = 16 * 1024
PROGRAM = struct.Struct("<II6Q")


def verify_elf(data, name, *, allow_legacy=False):
    if len(data) < 64 or data[:6] != b"\x7fELF\x02\x01" or data[18:20] != b"\xb7\x00":
        raise ValueError(name + " は AArch64 ELF64 ではありません")
    offset, = struct.unpack_from("<Q", data, 32)
    size, count = struct.unpack_from("<HH", data, 54)
    if offset < 64 or size != PROGRAM.size or offset + size * count > len(data):
        raise ValueError(name + " のプログラムヘッダーが不正です")
    alignments = []
    for index in range(count):
        kind, _, start, address, _, length, memory, alignment = PROGRAM.unpack_from(data, offset + index * size)
        if kind != 1:  # PT_LOAD のみがページ整列の対象。
            continue
        if (length > memory or start + length > len(data) or alignment < 4096
                or alignment & (alignment - 1) or start % alignment != address % alignment):
            raise ValueError(name + " の PT_LOAD が不正です")
        alignments.append(alignment)
    if not alignments:
        raise ValueError(name + " に PT_LOAD がありません")
    if min(alignments) < PAGE_SIZE:
        message = f"{name} の PT_LOAD は 16 KiB 未整列です（最小 {min(alignments)} バイト）"
        if not allow_legacy:
            raise ValueError(message)
        print("警告: " + message, file=sys.stderr)
