"""Release-candidate evidence. Work on one mutant at a time and restore source."""
from pathlib import Path
import subprocess
from xml.etree import ElementTree

root = Path("src/main/kotlin/io/github/nagatatz/haskellmodern")
mutations = [
    ("hackage/HackageSources", "require(isLocal(parent))", "require(true)", "HackageSourcesTest.remoteDestinationHasNoSideEffects"),
    ("hackage/HackageSources", "require(isLocal(destination))", "require(true)", "HackageSourcesTest.remoteDestinationHasNoSideEffects"),
    ("run/CabalResults", "location(next, standalone = true)", "location(next, standalone = false)", "CabalResultsTest.positionPrefixDoesNotHideChildResult"),
    ("run/CabalResults", "!pending && failurePosition == null", "!pending", "CabalResultsTest.locatedFailureOwnsItsDetails"),
    ("run/CabalResults", "if (group)", "if (group && match == null)", "CabalResultsTest.groupsEndingInResultMarkers"),
    ("lsp/HlsLocator", "working == null -> continue", "true -> continue", "HlsCompatibilityTest.loginPathDoesNotFallBackToIdePath"),
    ("run/CabalResults", "if (failed != expectedFailures)", "if (false)", "CabalResultsTest.namesAreNotSummaryMarkers"),
    ("lsp/HlsLocator", "for (directory in path.split(sep))", "for (directory in path.split(sep).asReversed())", "HlsCompatibilityTest.loginPathDoesNotFallBackToIdePath"),
    ("run/CabalResults", "groups.last().first >= indent", "groups.last().first > indent", "CabalResultsTest.exhaustiveTwoGroups"),
    ("run/CabalResults", "-> Outcome.PENDING", "-> Outcome.PASS", "CabalResultsTest.exhaustiveTwoGroups"),
    ("run/CabalResults", 'it.groupValues[1] + ":1:"', 'it.groupValues[1] + ":2:"', "CabalResultsTest.sampleSuitesAndPositions"),
    ("run/CabalResults", "if (results.size != total)", "if (false)", "CabalResultsTest.sampleSuitesAndPositions"),
    ("run/Cabal", "== TEST && options.none", "== TEST && options.any", "CabalResultsTest.olderSpecdocAndExplicitOptions"),
    ("editor/HlsCompatibility", "actual == version", "actual != version", "HlsCompatibilityTest.wrapperCompilerIsIgnored"),
    ("editor/HlsCompatibility", "locate(expected) ?: ", "", "HlsCompatibilityTest.selectionModel"),
    ("editor/HlsCompatibility", "lines.drop(header + 1)", "lines.take(header)", "HlsCompatibilityTest.selectionModel"),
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
    ("hackage/HackageSources", '"get", packageId', '"get", "wrong"', "HackageSourcesTest.packageAndDestinationAreSeparateArguments"),
    ("hackage/HackageSources", '"--destdir=$directory"', '"--destdir=."', "HackageSourcesTest.packageAndDestinationAreSeparateArguments"),
    ("hackage/HackageSources", '!path.startsWith(root)', 'false', "HackageSourcesTest.pathsStayInsideEachDownload"),
    ("hackage/HackageSources", 'it.toRealPath() == it', 'true', "HackageSourcesTest.skipLinksAndRecheckAfterSelection"),
    ("hackage/HackageSources", 'Files.isRegularFile(it, NOFOLLOW_LINKS)', 'Files.isRegularFile(it)', "HackageSourcesTest.skipLinksAndRecheckAfterSelection"),
    ("editor/HaskellCompletions", "if (fieldIndent >= 0 && indent > fieldIndent) continue", "", "EditorIntegrationTest.testCompletionResumesAfterIndentedProse"),
    ("editor/HaskellCompletions", "if (end > start) context.document.deleteString(start, end)", "if (end > start) Unit", "EditorIntegrationTest.testPragmaCompletionWithinWords"),
    ("editor/HaskellCompletions", "if (fieldIndent >= 0) continue", "if (fieldIndent >= 0) { if ('}' in content && depth > 0) depth--; continue }", "EditorIntegrationTest.testFieldSuggestionsAreAbsentInValuesAndOtherContexts"),
    ("editor/HaskellCompletions", "if (insideExplicitSection(doc, line)) return null", "", "EditorIntegrationTest.testFieldSuggestionsAreAbsentInValuesAndOtherContexts"),
    ("editor/ToolchainAction", "if (configured.isNotBlank())", "if (false)", "EditorSupportTest.configuredPathFailureIsDistinctFromAutomaticLookup"),
    ("run/CabalRunConfiguration", ".withParameters(command.arguments(target, arguments))", ".withParameters(emptyList<String>())", "CabalIntegrationTest.testLaunchProperties"),
    ("editor/HaskellCompletions", "if (header.matchesAt(content, 0)) return null", 'if (header.matchesAt(content, 0)) return "library"', "EditorIntegrationTest.testFieldSuggestionsAreAbsentInValuesAndOtherContexts"),
    ("editor/HaskellCompletions", "if (level >= depth) continue", 'if (content.startsWith("library ")) return "library" else if (level >= depth) continue', "EditorIntegrationTest.testFieldSuggestionsAreAbsentInValuesAndOtherContexts"),
    ("editor/HaskellCompletions", '"flag" -> listOf("description", "default", "manual")', '"flag" -> componentFields', "EditorIntegrationTest.testFieldSuggestionsAreAbsentInValuesAndOtherContexts"),
    ("run/Cabal", "8 - visual % 8", "4 - visual % 4", "CabalRunTest.diagnosticOffsetsMatchExpandedPrefix"),
    ("editor/ToolchainAction", "takeIf { trusted(it) }", "takeIf { true }", "EditorIntegrationTest.testToolchainActionRequiresATrustedProject"),
    ("run/Cabal", "return nearestPackage", "return null", "CabalRunTest.exhaustiveThreeDirectoryModel"),
    ("run/Cabal", "row - 1, col - 1", "row, col - 1", "CabalRunTest.ghcLocationProperties"),
    ("editor/HaskellCompletions", "-> projectFields", "-> packageFields", "EditorSupportTest.cabalFieldBoundaries"),
    ("editor/HaskellCompletions", "body.takeLastWhile { it.isLetterOrDigit() || it == '-' }", "body.takeLastWhile { it.isLetterOrDigit() }", "EditorSupportTest.pragmaBoundaries"),
    ("lsp/HlsClientDescriptor", "(options.inlayHints)", "(!options.inlayHints)", "HlsCapabilitiesTest.allCapabilityCombinations"),
    ("lsp/HlsClientDescriptor", "(options.codeLens)", "(!options.codeLens)", "HlsCapabilitiesTest.allCapabilityCombinations"),
    ("hoogle/LocalHoogleIndex", '"generate", "--local"', '"generate"', "HoogleIndexTest.pathsAndArgumentsAreIndependent"),
    ("hoogle/LocalHoogleIndex", "output.isCancelled ->", "false ->", "HoogleIndexTest.onlySuccessfulCompletionReportsSuccess"),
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
