"""外部ビルドや署名鍵がなくても、取り込みと配布の境界条件を検証する。"""
import contextlib
import io
import struct
import unittest
import zipfile

from engine_elf import LOADER_ASSET, verify_elf
from package_release import verify_entries


def elf(*alignments):
    data = bytearray(64 + len(alignments) * 56)
    data[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<H", data, 18, 183)
    struct.pack_into("<Q", data, 32, 64)
    struct.pack_into("<HH", data, 54, 56, len(alignments))
    for index, alignment in enumerate(alignments):
        struct.pack_into("<II6Q", data, 64 + 56 * index, 1, 4, 0, 0, 0, len(data), len(data), alignment)
    return data


class EnginePackagingTest(unittest.TestCase):
    def test_all_load_segments_must_be_aligned(self):
        verify_elf(elf(16384, 65536), "loader")
        for data in (elf(), elf(4096), elf(16384, 4096), elf(24576), elf(16384)[:-1]):
            with self.assertRaises(ValueError):
                verify_elf(data, "loader")

    def test_legacy_exception_only_relaxes_page_size(self):
        with contextlib.redirect_stderr(io.StringIO()) as warning:
            verify_elf(elf(4096), "loader", allow_legacy=True)
        self.assertIn("4096", warning.getvalue())
        invalid = elf(16384)
        struct.pack_into("<Q", invalid, 64 + 16, 4096)
        with self.assertRaises(ValueError):
            verify_elf(invalid, "loader", allow_legacy=True)

    def check_archive(self, extra="", dex=zipfile.ZIP_DEFLATED, loader=zipfile.ZIP_DEFLATED):
        with zipfile.ZipFile(io.BytesIO(), "w") as archive:
            archive.writestr("classes.dex", b"dex", compress_type=dex)
            archive.writestr("assets/engine/arm64-v8a/" + LOADER_ASSET, elf(16384), compress_type=loader)
            if extra:
                archive.writestr(extra, b"old")
            verify_entries(archive)

    def test_no_jar_signatures_or_old_loader(self):
        self.check_archive("META-INF/services/example")
        for name in ("META-INF/MANIFEST.MF", "META-INF/key.SF", "META-INF/key.RSA", "META-INF/key.dsa",
                     "META-INF/key.EC", "META-INF/SIG-key", "assets/engine/arm64-v8a/libzygisk.so"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                self.check_archive(name)

    def test_compressed_dex_and_loader_required(self):
        for options in (dict(dex=zipfile.ZIP_STORED), dict(loader=zipfile.ZIP_STORED), dict(extra="classes2.dex")):
            with self.assertRaises(ValueError):
                self.check_archive(**options)


if __name__ == "__main__":
    unittest.main()
