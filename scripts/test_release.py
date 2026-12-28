"""Exercise release gates with a local substitute for gh. No network or credentials."""
import os
import shutil
import subprocess
import unittest
from pathlib import Path

import test_verify_zip
from verify_zip import verify

ROOT = Path(__file__).resolve().parents[1]
FAKES = r"""
git() {
  case "$*" in
    'rev-parse --show-toplevel') pwd ;;
    'rev-parse HEAD') echo "$HEAD_SHA" ;;
    'status --porcelain') echo "$CHANGES" ;;
    *) exit 50 ;;
  esac
}
gh() {
  echo "$*" >> "$FIXTURE/log"
  case "$1 $2" in
    'api '*/commits/main) echo "$REMOTE_SHA" ;;
    'api '*/commits/v*) echo "$TAG_SHA" ;;
    'api '*/actions/workflows/*) echo "$RUN" ;;
    'api '*/git/matching-refs/*) echo "$EXISTING_TAG" ;;
    'run download')
      [[ $3 == 123 && $7 == "plugin-$HEAD_SHA" ]] || exit 51
      cp "$FIXTURE/"*.zip* "$9/"
      ;;
    'release create')
      [[ $3 == v0.1.0 && $7 == "$HEAD_SHA" ]] || exit 52
      ;;
    'release download')
      mkdir "$7"
      cp "$FIXTURE/"*.zip* "$7/"
      if [[ $CORRUPT == yes ]]; then echo extra >> "$7/"*.zip; fi
      ;;
    *) exit 53 ;;
  esac
}
source scripts/release.sh
"""


class ReleaseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        test_verify_zip.ZipVerificationTest.setUpClass()

    def setUp(self):
        fixture = test_verify_zip.ZipVerificationTest()
        fixture.setUp()
        self.addCleanup(fixture.doCleanups)
        fixture.package()
        self.directory = fixture.directory
        verify(self.directory, "0.1.0")
        self.project = self.directory / "checkout"
        (self.project / "scripts").mkdir(parents=True)
        for script in ["release.sh", "verify_zip.py"]:
            shutil.copy(ROOT / "scripts" / script, self.project / "scripts")
        (self.project / "gradle.properties").write_text("version = 0.1.0\n")
        (self.project / "docs/releases").mkdir(parents=True)
        (self.project / "docs/releases/v0.1.0.md").write_text(f"## Haskell Modern 0.1.0\n{fixture.archive.name}")
        (self.project / "README.md").write_text(f"[preview](/releases/tag/v0.1.0)\n{fixture.archive.name}")
        (self.project / "CHANGELOG.md").write_text("## [0.1.0] - 2026-12-28\n")

    def invoke(self, *args, **changes):
        log = self.directory / "log"
        log.write_text("")
        env = dict(os.environ, FIXTURE=str(self.directory), HEAD_SHA="a" * 40,
                   REMOTE_SHA="a" * 40, TAG_SHA="a" * 40, RUN="123", EXISTING_TAG="", CHANGES="", CORRUPT="no")
        env.update(changes)
        result = subprocess.run(["bash", "-c", FAKES, "test", *args], env=env, cwd=self.project,
                                text=True, capture_output=True)
        return result, log.read_text()

    def test_dry_run_and_explicit_publish(self):
        result, calls = self.invoke()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertNotIn("release create", calls)
        result, calls = self.invoke("--publish")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("release create", calls)
        self.assertIn("release download", calls)

    def test_no_publication_for_failed_or_stale_inputs(self):
        for changes in ({"REMOTE_SHA": "b" * 40}, {"RUN": ""}, {"EXISTING_TAG": "refs/tags/v0.1.0"},
                        {"CHANGES": " M README.md"}):
            with self.subTest(changes=changes):
                result, calls = self.invoke("--publish", **changes)
                self.assertNotEqual(0, result.returncode)
                self.assertNotIn("release create", calls)
        next(self.directory.glob("*.sha256")).write_text("bad checksum")
        result, calls = self.invoke("--publish")
        self.assertNotEqual(0, result.returncode)
        self.assertNotIn("release create", calls)

    def test_stale_release_documentation_blocks_publication(self):
        for file in ("README.md", "CHANGELOG.md", "docs/releases/v0.1.0.md"):
            path = self.project / file
            original = path.read_text()
            with self.subTest(file=file):
                path.write_text(original.replace("0.1.0", "0.0.1"))
                result, calls = self.invoke("--publish")
                self.assertNotEqual(0, result.returncode)
                self.assertNotIn("release create", calls)
                path.write_text(original)

    def test_recheck_published_tag_and_artifacts(self):
        for changes in ({"TAG_SHA": "b" * 40}, {"CORRUPT": "yes"}):
            with self.subTest(changes=changes):
                result, calls = self.invoke("--publish", **changes)
                self.assertIn("release create", calls)
                self.assertNotEqual(0, result.returncode)
