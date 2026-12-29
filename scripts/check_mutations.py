"""Issue 16. Verify policy on real IntelliJ PSI, then apply isolated source mutations."""
from pathlib import Path
from xml.etree import ElementTree
import itertools
import subprocess

directory = "kotlin/io/github/nagatatz/haskellmodern"
code = Path("src/main", directory, "lsp/HlsClientDescriptor.kt")
test = Path("src/test", directory, "HlsFileCapabilitiesTest.kt")
original, base = code.read_text(), test.read_text()
method = "testFilePolicyForAllSettings"
report = Path("build/test-results/test/TEST-io.github.nagatatz.haskellmodern.HlsFileCapabilitiesTest.xml")
command = ["./gradlew", "--max-workers=2", "--console=plain", "test", "--tests", "*HlsFileCapabilitiesTest"]


def run_baseline():
    report.unlink(missing_ok=True)
    subprocess.run(command, check=True)
    suite = ElementTree.parse(report)
    assert suite.find(f"./testcase[@name='{method}']") is not None
    assert suite.find("./testcase[@name='testSemanticToggleKeepsRenameAndPreviousClientPolicy']") is not None
    assert suite.getroot().get("tests") == "2" and suite.getroot().get("skipped") == "0"
    return suite


run_baseline()
print("BASELINE: both methods passed, seed=16029, steps=300", flush=True)

# Add only an observation to the model test. Use the real customization methods and PSI.
probe = """
                val r = (client.renameCustomizer as LspRenameSupport).shouldRunRename(file)
                val s = (client.semanticTokensCustomizer as? LspSemanticTokensSupport)?.shouldAskServerForSemanticTokens(file) ?: false
                println("OBS $mask ${file.name} $r $s")
"""
line = '                checkFile(client, file, haskell, settings.semanticTokensEnabled, "mask=$mask")'
assert base.count(line) == 1
try:
    test.write_text(base.replace(line, line + probe))
    observed = {}
    for text in run_baseline().findtext("system-out").splitlines():
        if text.startswith("OBS "):
            _, mask, file, rename, semantic = text.split()
            assert rename in ("true", "false") and semantic in ("true", "false")
            observed[file, int(mask)] = (rename == "true", semantic == "true")
finally:
    test.write_text(base)
files = ("Main.hs", "A.hs-boot", "B.hsig", "C.hsc", "demo.cabal", "cabal.project", "notes.txt")
states = range(16)
assert set(observed) == set(itertools.product(files, states))
for file, before, after in itertools.product(files, states, states):
    is_haskell = file.endswith((".hs", ".hs-boot", ".hsig", ".hsc"))
    rename, tokens = observed[file, before]
    new_rename, new_tokens = observed[file, after]
    assert rename == new_rename == is_haskell, (file, before, after)
    assert tokens == (is_haskell and bool(before & 1)), (file, before)
    assert (tokens != new_tokens) == (is_haskell and bool((before ^ after) & 1)), (file, before, after)
print("MODEL: 112 observed states, 1792 ordered same-file transitions checked, no counterexample", flush=True)

mutants = []
for feature, gate in (("rename", "shouldRunRename"), ("tokens", "shouldAskServerForSemanticTokens")):
    before = gate + "(psiFile: PsiFile): Boolean = psiFile is HaskellFile"
    for mutation in ("false", "true", f"super.{gate}(psiFile)"):
        mutants.append((feature, before, before.replace("psiFile is HaskellFile", mutation)))
for condition in ("false", "true", "!options.semanticTokens"):
    mutants.append(("toggle", "if (options.semanticTokens)", f"if ({condition})"))

for tag, before, after in mutants:
    assert original.count(before) == 1
    report.unlink(missing_ok=True)
    try:
        code.write_text(original.replace(before, after))
        result = subprocess.run(command, text=True, capture_output=True)
        if result.returncode == 0 or not report.exists():
            raise RuntimeError(after + result.stdout[-1400:] + result.stderr[-1000:])
        failure = ElementTree.parse(report).find(f"./testcase[@name='{method}']/failure")
        assert failure is not None and failure.get("type") in (
            "junit.framework.AssertionFailedError", "java.lang.AssertionError", "junit.framework.ComparisonFailure",
        ), (after, result.stdout[-1000:])
        assert "mask=" in failure.get("message", "") and "checkFile" in failure.text, failure
        print("KILLED", tag, after, failure.get("message")[:125], flush=True)
    finally:
        code.write_text(original)
print("MUTATIONS: 9/9 killed by the targeted assertion", flush=True)
