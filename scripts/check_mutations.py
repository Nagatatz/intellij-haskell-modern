"""Release-candidate evidence. Work on one mutant at a time and restore source."""
from pathlib import Path
import subprocess
from xml.etree import ElementTree

root = Path("src/main/kotlin/io/github/nagatatz/haskellmodern")
mutations = [
    ("hackage/HackageSources", "require(isLocal(parent))", "require(true)", "HackageSourcesTest.remoteDestinationHasNoSideEffects"),
    ("hackage/HackageSources", "require(isLocal(destination))", "require(true)", "HackageSourcesTest.remoteDestinationHasNoSideEffects"),
    ("hackage/HackageSources", '"get", packageId', '"get", "wrong"', "HackageSourcesTest.packageAndDestinationAreSeparateArguments"),
    ("hackage/HackageSources", '"--destdir=$directory"', '"--destdir=."', "HackageSourcesTest.packageAndDestinationAreSeparateArguments"),
    ("hackage/HackageSources", '!path.startsWith(root)', 'false', "HackageSourcesTest.pathsStayInsideEachDownload"),
    ("hackage/HackageSources", 'it.toRealPath() == it', 'true', "HackageSourcesTest.skipLinksAndRecheckAfterSelection"),
    ("hackage/HackageSources", 'Files.isRegularFile(it, NOFOLLOW_LINKS)', 'Files.isRegularFile(it)', "HackageSourcesTest.skipLinksAndRecheckAfterSelection"),
]
for name, before, after, test in mutations:
    source = root / (name + ".kt")
    original = source.read_text()
    assert original.count(before) == 1
    cls, method = test.split(".")
    report = Path(f"build/test-results/test/TEST-io.github.nagatatz.haskellmodern.{cls}.xml")
    report.unlink(missing_ok=True)
    try:
        source.write_text(original.replace(before, after))
        result = subprocess.run(["./gradlew", "--max-workers=2", "--console=plain", "test", "--tests", "*" + test],
                                text=True, capture_output=True)
        if not result.returncode or not report.exists():
            raise RuntimeError(test + result.stdout[-1200:] + result.stderr[-1200:])
        failure = ElementTree.parse(report).find(f"./testcase[@name='{method}']/failure")
        assert failure is not None, (test, result.stdout[-1200:])
        if failure.get("type") == "com.intellij.platform.testFramework.core.FileComparisonFailedError":
            assert cls == "EditorIntegrationTest" and method in ("testPragmaCompletionWithinWords", "testCompletionResumesAfterIndentedProse")
            assert "EditorIntegrationTest.complete" in (failure.text or "")
        else:
            assert failure.get("type") in ("java.lang.AssertionError", "org.junit.ComparisonFailure",
                                           "junit.framework.AssertionFailedError", "junit.framework.ComparisonFailure"), (test, result.stdout[-1200:])
        print(f"KILLED: {name}: {before} -> {after} by {test}", flush=True)
    finally:
        source.write_text(original)
