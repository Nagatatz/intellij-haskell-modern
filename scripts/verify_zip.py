"""Check the exact Gradle distribution before publishing its SHA-256 file."""
import hashlib
import io
import re
import subprocess
import tempfile
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

NAME = "intellij-haskell-modern"
PLUGIN_ID = "io.github.nagatatz.haskellmodern"
DESCRIPTOR = "META-INF/plugin.xml"
PROVIDER = f"{PLUGIN_ID}.lsp.HlsIntegrationProvider"
ENTRY = PROVIDER.replace(".", "/") + ".class"
INTERFACE = "com.intellij.platform.lsp.api.LspIntegrationProvider"
CLASSES = Path(__file__).resolve().parents[1] / "build/instrumented/instrumentCode"
HLS_CLASSES = {"HlsIntegrationProvider", "HlsClientDescriptor", "HlsLocator", "HlsConfig"}


def check_archive(archive):
    names = archive.namelist()
    if len(set(names)) != len(names) or archive.testzip() is not None:
        raise ValueError("Duplicate entries or broken CRC")


def check_provider(data):
    # Parse the class file without loading or executing the plugin.
    with tempfile.TemporaryDirectory() as temp:
        path = Path(temp) / "HlsIntegrationProvider.class"
        path.write_bytes(data)
        result = subprocess.run(["javap", "-c", "-s", str(path)], capture_output=True, timeout=30)
    declaration = f"class {PROVIDER} implements {INTERFACE} {{"
    signature = ("public void fileOpened(com.intellij.openapi.project.Project, "
                 f"com.intellij.openapi.vfs.VirtualFile, {INTERFACE}$LspClientStarter);")
    listing = result.stdout.decode("utf-8", errors="replace").replace("\r\n", "\n")
    method = listing.partition(signature)[2].partition("\n\n")[0]
    if (result.returncode != 0 or declaration not in listing
            or "LspClientStarter.ensureClientStarted:" not in method):
        raise ValueError("Missing or invalid HLS provider implementation")


def check_classes(jar, compiled):
    # Also validate non-extension classes, e.g. HlsClientDescriptor and its helpers.
    names = {name for name in jar.namelist() if name.endswith(".class")}
    for cls in HLS_CLASSES:
        entry = ENTRY.replace("HlsIntegrationProvider", cls)
        if entry not in names:
            raise ValueError(f"Missing HLS class: {entry}")
    # A fresh CI build supplies the exact instrumented bytes. An installed release
    # downloaded later is checked against that build's published SHA-256 instead.
    if compiled is not None:
        expected = {file.relative_to(compiled).as_posix() for file in compiled.rglob("*.class")}
        if not expected or expected != names:
            raise ValueError(f"Class inventory differs from Gradle output: {sorted(expected ^ names)}")
        for name in expected:
            if jar.read(name) != (compiled / name).read_bytes():
                raise ValueError(f"Class differs from Gradle output: {name}")


def verify(directory, version, *, compiled=CLASSES):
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
                    descriptor = ElementTree.fromstring(jar.read(DESCRIPTOR))
                    for node in descriptor.iter():
                        for value in node.attrib.values():
                            if value.startswith(PLUGIN_ID + ".") and value.replace(".", "/") + ".class" not in jar.namelist():
                                raise ValueError(f"Missing registered class: {value}")
                    check_provider(jar.read(ENTRY))
                    check_classes(jar, compiled)
                    descriptors.append(descriptor)
    if len(descriptors) != 1:
        raise ValueError("Expected one plugin descriptor")
    plugin = descriptors[0]
    if (plugin.tag != "idea-plugin" or plugin.findtext("id") != PLUGIN_ID
            or plugin.findtext("version") != version):
        raise ValueError("Unexpected plugin ID or version")
    registration = plugin.findall("./extensions[@defaultExtensionNs='com.intellij.platform.lsp']/integrationProvider")
    if [node.get("implementation") for node in registration] != [PROVIDER]:
        raise ValueError("Missing or invalid HLS provider registration")
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    checksum = f"{digest}  {archive.name}\n"
    archive.with_suffix(".zip.sha256").write_text(checksum, encoding="ascii")
    return checksum


if __name__ == "__main__":
    properties = Path("gradle.properties").read_text(encoding="utf-8")
    [version] = re.findall(r"^version\s*=\s*(\S+)$", properties, re.MULTILINE)
    print(verify(Path("build/distributions"), version), end="")
