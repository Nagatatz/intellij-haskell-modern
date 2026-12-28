import hashlib
import io
import subprocess
import tempfile
import unittest
from itertools import product
from pathlib import Path
from xml.etree import ElementTree
from zipfile import BadZipFile, ZipFile

from verify_zip import DESCRIPTOR, ENTRY, NAME, PLUGIN_ID, verify


class ZipVerificationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        directory = Path(__file__).resolve().parents[1] / "build/distributions"
        [archive] = directory.glob(f"{NAME}-*.zip")
        with ZipFile(archive) as package:
            for path in package.namelist():
                if not path.endswith(".jar"):
                    continue
                with ZipFile(io.BytesIO(package.read(path))) as jar:
                    if ENTRY in jar.namelist():
                        cls.contents = {entry: jar.read(entry) for entry in jar.namelist()}
                        cls.provider = cls.contents[ENTRY]
                        return
        raise AssertionError("No HLS implementation in built plugin")

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.archive = self.directory / f"{NAME}-0.1.0.zip"

    def package(self, version="0.1.0", plugin=PLUGIN_ID, entry=True, descriptor=True, register=True):
        data = io.BytesIO()
        with ZipFile(data, "w") as jar:
            for name, content in self.contents.items():
                if name not in (ENTRY, DESCRIPTOR):
                    jar.writestr(name, content)
            if entry:
                jar.writestr(ENTRY, self.provider)
            if descriptor:
                root = ElementTree.fromstring(self.contents[DESCRIPTOR])
                root.find("id").text = plugin
                root.find("version").text = version
                if not register:
                    root.remove(root.find("./extensions[@defaultExtensionNs='com.intellij.platform.lsp']"))
                jar.writestr(DESCRIPTOR, ElementTree.tostring(root))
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

    def test_unregistered_provider(self):
        self.package(register=False)
        with self.assertRaisesRegex(ValueError, "provider registration"):
            verify(self.directory, "0.1.0")

    def test_empty_stub_is_not_an_implementation(self):
        source = self.directory / "HlsIntegrationProvider.java"
        source.write_text(
            f"package {PLUGIN_ID}.lsp;\n"
            "public class HlsIntegrationProvider { public void fileOpened() {} }\n",
            encoding="utf-8",
        )
        subprocess.run(["javac", "-proc:none", str(source)], check=True)
        self.provider = source.with_suffix(".class").read_bytes()
        self.package()
        with self.assertRaisesRegex(ValueError, "provider implementation"):
            verify(self.directory, "0.1.0")

    def test_missing_descriptor_code_is_rejected_even_without_build_directory(self):
        self.contents = self.contents.copy()
        del self.contents[ENTRY.replace("HlsIntegrationProvider", "HlsClientDescriptor")]
        self.package()
        with self.assertRaisesRegex(ValueError, "HlsClientDescriptor"):
            verify(self.directory, "0.1.0", compiled=None)
        self.assertFalse(self.archive.with_suffix(".zip.sha256").exists())

    def test_unregistered_helper_must_match_compiled_bytes(self):
        self.contents = self.contents.copy()
        helper = ENTRY.replace("HlsIntegrationProvider", "HlsLocator$Located")
        original = self.contents.pop(helper)
        self.package()
        with self.assertRaisesRegex(ValueError, "Class inventory"):
            verify(self.directory, "0.1.0")
        self.contents[helper] = original[:4]
        self.package()
        with self.assertRaisesRegex(ValueError, "Class differs"):
            verify(self.directory, "0.1.0")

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
