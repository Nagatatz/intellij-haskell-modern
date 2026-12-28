import hashlib
import io
import subprocess
import tempfile
import unittest
from itertools import product
from pathlib import Path
from zipfile import BadZipFile, ZipFile

from verify_zip import DESCRIPTOR, ENTRY, NAME, PLUGIN_ID, verify


class ZipVerificationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as temp:
            source = Path(temp) / "HlsIntegrationProvider.java"
            source.write_text(
                f"package {PLUGIN_ID}.lsp;\n"
                "public class HlsIntegrationProvider { public void fileOpened() {} }\n",
                encoding="utf-8",
            )
            subprocess.run(["javac", "-proc:none", str(source)], check=True)
            cls.provider = source.with_suffix(".class").read_bytes()

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.archive = self.directory / f"{NAME}-0.1.0.zip"

    def package(self, version="0.1.0", plugin=PLUGIN_ID, entry=True, descriptor=True):
        data = io.BytesIO()
        with ZipFile(data, "w") as jar:
            if entry:
                jar.writestr(ENTRY, self.provider)
            if descriptor:
                jar.writestr(DESCRIPTOR, f"<idea-plugin><id>{plugin}</id><version>{version}</version></idea-plugin>")
        with ZipFile(self.archive, "w") as package:
            package.writestr(f"{NAME}/lib/plugin.jar", data.getvalue())

    def test_only_the_complete_distribution_is_accepted(self):
        for version, plugin, entry, descriptor in product((True, False), repeat=4):
            with self.subTest(version=version, plugin=plugin, entry=entry, descriptor=descriptor):
                self.package("0.1.0" if version else "0.1.1", PLUGIN_ID if plugin else "other", entry, descriptor)
                checksum = self.archive.with_suffix(".zip.sha256")
                if version and plugin and entry and descriptor:
                    expected = hashlib.sha256(self.archive.read_bytes()).hexdigest()
                    verify(self.directory, "0.1.0")
                    self.assertEqual(checksum.read_text(), f"{expected}  {self.archive.name}\n")
                    checksum.unlink()
                else:
                    with self.assertRaises((ValueError, KeyError)):
                        verify(self.directory, "0.1.0")
                    self.assertFalse(checksum.exists())

    def test_truncated_class_with_valid_magic_and_crc(self):
        self.provider = self.provider[:4]
        self.package()
        with self.assertRaisesRegex(ValueError, "HLS provider"):
            verify(self.directory, "0.1.0")
        self.assertFalse(self.archive.with_suffix(".zip.sha256").exists())

    def test_broken_zip(self):
        self.archive.write_bytes(b"not a ZIP")
        with self.assertRaises(BadZipFile):
            verify(self.directory, "0.1.0")

    def test_stale_zip(self):
        self.package()
        stale = self.directory / "old.zip"
        stale.touch()
        with self.assertRaises(ValueError):
            verify(self.directory, "0.1.0")
        self.archive.unlink()
        with self.assertRaises(ValueError):
            verify(self.directory, "0.1.0")
