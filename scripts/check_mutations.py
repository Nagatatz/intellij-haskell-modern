"""Release-candidate evidence. Work on one mutant at a time and restore source."""
from pathlib import Path
import subprocess
from xml.etree import ElementTree

root = Path("src/main/kotlin/io/github/nagatatz/haskellmodern")
mutations = [
    ("hackage/CabalDependencies", "if (editing && read(line) == null) return null", "", "HackageEditorTest.testEveryCaretLineAroundStanzaBoundary"),
    ("hackage/CabalDependencies", "editing && header.text.startsWith", "false && header.text.startsWith", "HackageEditorTest.testSharedAndContinuedFields"),
    ("hackage/CabalDependencies", "editing = false", "editing = true", "HackageEditorTest.testCompletionFromLocalIndex"),
    ("hackage/HackageIndex", "a[i] > b[i]", "a[i] < b[i]", "HackageIndexTest.allVersionSubsets"),
    ("hackage/HackageIndex", "a.size > b.size", "a.size < b.size", "HackageIndexTest.allVersionSubsets"),
    ("hackage/HackageIndex", ".take(limit)", "", "HackageIndexTest.randomPrefixSearch"),
    ("hackage/HackageIndex", "toLong() + 1", "toLong() + 2", "HackageIndexTest.offlineRevisionsAndRanges"),
    ("hackage/CabalDependencies", "if (section.dependencies.any { it.contains(pkg.name) })", "if (false)", "HackageEditorTest.testRejectUncertainAndDuplicateEdits"),
    ("hackage/CabalDependencies", 'if (editing && key == "import") return null', "", "HackageEditorTest.testRejectUncertainAndDuplicateEdits"),
    ("hackage/CabalDependencies", "previous.isEmpty() || previous.endsWith(',')", "true", "HackageEditorTest.testCompletionFromLocalIndex"),
    ("hackage/CabalDependencies", "line downTo 0", "0..line", "HackageEditorTest.testStanzaAndUndo"),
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
