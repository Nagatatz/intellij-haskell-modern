"""Check the exact Gradle distribution before publishing its SHA-256 file."""
import hashlib
import io
import re
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

NAME = "intellij-haskell-modern"
PLUGIN_ID = "io.github.nagatatz.haskellmodern"
DESCRIPTOR = "META-INF/plugin.xml"
ENTRY = PLUGIN_ID.replace(".", "/") + "/lsp/HlsIntegrationProvider.class"


def check_archive(archive):
    names = archive.namelist()
    if len(set(names)) != len(names) or archive.testzip() is not None:
        raise ValueError("Duplicate entries or broken CRC")


def verify(directory, version):
    archive = directory / f"{NAME}-{version}.zip"
    if list(directory.glob("*.zip")) != [archive]:
        raise ValueError(f"Expected exactly {archive}. Clean stale distributions first.")
    descriptors = []
    with ZipFile(archive) as package:
        check_archive(package)
        for path in package.namelist():
            if not re.fullmatch(f"{NAME}/lib/[^/]+[.]jar", path):
                continue
            with ZipFile(io.BytesIO(package.read(path))) as jar:
                check_archive(jar)
                if DESCRIPTOR in jar.namelist():
                    if not jar.read(ENTRY).startswith(b"\xca\xfe\xba\xbe"):
                        raise ValueError(f"Invalid class in {path}")
                    descriptors.append(ElementTree.fromstring(jar.read(DESCRIPTOR)))
    if len(descriptors) != 1:
        raise ValueError("Expected one plugin descriptor")
    plugin = descriptors[0]
    if (plugin.tag != "idea-plugin" or plugin.findtext("id") != PLUGIN_ID
            or plugin.findtext("version") != version):
        raise ValueError("Unexpected plugin ID or version")
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    checksum = f"{digest}  {archive.name}\n"
    archive.with_suffix(".zip.sha256").write_text(checksum, encoding="ascii")
    return checksum


if __name__ == "__main__":
    properties = Path("gradle.properties").read_text(encoding="utf-8")
    [version] = re.findall(r"^version\s*=\s*(\S+)$", properties, re.MULTILINE)
    print(verify(Path("build/distributions"), version), end="")
