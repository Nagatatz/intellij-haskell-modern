import io
import itertools
import os
from pathlib import Path, PurePosixPath
import random
import subprocess
import tempfile
import unittest

from check_hls_route import MAIN, PROJECT, STEPS, WRAPPER, Probe, check, matches, prepare

ROOT = PurePosixPath("/work") / PROJECT
URI = ROOT.as_uri()
MAIN_URI = URI + "/Main.hs"
LIB_URI = URI + "/Lib.hs"


def exchange():
    doc = {"uri": MAIN_URI}
    return [
        (True, dict(method="initialize", id=0, params=dict(rootUri=URI, workspaceFolders=[{"uri": URI}]))),
        (False, dict(id=0, result={"capabilities": {}})),
        (True, dict(method="textDocument/didOpen", params=dict(textDocument=dict(doc, text=MAIN)))),
        (False, dict(method="textDocument/publishDiagnostics", params=dict(
            doc, diagnostics=[dict(severity=1, message="Variable not in scope: routeMissing")]))),
        (True, dict(method="textDocument/didChange", params=dict(
            textDocument=doc, contentChanges=[{"text": MAIN.replace("routeMissing", "routeAnswer")}]))),
        (False, dict(method="textDocument/publishDiagnostics", params=dict(doc, diagnostics=[]))),
        (True, dict(method="textDocument/definition", id=3, params=dict(textDocument=doc))),
        (False, dict(id=3, result=[{"uri": LIB_URI}])),
    ]


def observe(frames, cwd=True):
    stream = io.StringIO()
    probe = Probe(ROOT, stream)
    if cwd:
        probe.mark("cwd")
    for client, msg in frames:
        probe.record(client, msg)
    return tuple(stream.getvalue().splitlines())


class HlsRouteTest(unittest.TestCase):
    def test_all_subsequences(self):
        # Each of nine observations is either present once in order or missing.
        # The model accepts only the complete trace, stopping at the first missing event.
        frames = exchange()
        for mask in itertools.product([False, True], repeat=9):
            selected = [frame for present, frame in zip(mask[1:], frames) if present]
            prefix = mask.index(False) if False in mask else 9
            self.assertEqual(STEPS[:prefix], observe(selected, mask[0]), mask)
        for i in range(len(frames) - 1):
            swapped = frames.copy()
            swapped[i], swapped[i + 1] = swapped[i + 1], swapped[i]
            self.assertNotEqual(STEPS, observe(swapped), i)

    def test_protocol_correlations(self):
        frames = exchange()
        frames[0][1]["params"] = {"workspaceFolders": [{"uri": URI + "/"}]}
        frames[-1][1]["result"] = [{"targetUri": LIB_URI}]
        self.assertEqual(STEPS, observe(frames))
        for index, replacement in [
            (0, dict(params={})),
            (0, dict(params=dict(rootUri=URI, workspaceFolders=[{"uri": "file:///other"}]))),
            (0, dict(params=dict(rootUri=URI.replace("file://", "file://wsl.localhost")))),
            (1, dict(id=1)),
            (1, dict(result=None)),
            (2, dict(params=dict(textDocument=dict(uri=MAIN_URI, text="unrelated")))),
            (2, dict(params=dict(textDocument=dict(uri=MAIN_URI.replace("%2520", "%20"), text=MAIN)))),
            (3, dict(params=dict(uri=MAIN_URI, diagnostics=[dict(severity=2, message="routeMissing")]))),
            (4, dict(params=dict(textDocument={"uri": MAIN_URI}, contentChanges=[]))),
            (5, dict(params=dict(uri=LIB_URI, diagnostics=[]))),
            (6, dict(params=dict(textDocument={"uri": "file:///other/Main.hs"}))),
            (7, dict(id=4)),
            (7, dict(result=[])),
            (7, dict(result=[{"uri": "file:///other/Lib.hs"}])),
        ]:
            frames = exchange()
            frames[index][1].update(replacement)
            self.assertNotEqual(STEPS, observe(frames), (index, replacement))

    def test_target_paths(self):
        seed = 3716
        rng = random.Random(seed)
        for _ in range(500):
            segment = "".join(rng.choices("a #%?+\\あ📁é\u0301", k=rng.randint(1, 32)))
            path = ROOT / segment / "Main.hs"
            uri = path.as_uri()
            self.assertTrue(matches(uri, path), (seed, path))
            for wrong in [uri.replace("file://", "file://host"), uri.replace("file:", "https:"),
                          uri.replace("%25", "%2525"), uri + "?", uri + "#", uri.replace("%23", "#"),
                          uri.replace("%20", " "), uri.replace("/work/", "/mount/work/")]:
                self.assertFalse(matches(wrong, path), (seed, path, wrong))

    @unittest.skipUnless(os.name == "posix", "The wrapper runs on a POSIX target")
    def test_wrapper_refuses_wrong_working_directory_and_reuse(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp).resolve()
            project = prepare(directory)
            tools = directory / "tools"
            tools.mkdir()
            server = tools / WRAPPER
            server.write_text("#!/bin/sh\ncat >/dev/null\n")
            server.chmod(0o700)
            env = dict(os.environ, PATH=f"{directory}:{tools}:" + os.environ["PATH"])

            def start(cwd):
                return subprocess.run([WRAPPER, "--lsp"], input=b"", capture_output=True,
                                      env=env, cwd=cwd, timeout=10).returncode

            self.assertNotEqual(0, start(directory))
            self.assertFalse((directory / "events").exists())
            self.assertEqual(0, start(project))
            self.assertNotEqual(0, start(project))
            self.assertEqual("cwd\n", (directory / "events").read_text())

    @unittest.skipUnless(os.name == "posix", "The project runs on a POSIX target")
    def test_isolated_project_and_saved_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            project = prepare(directory)
            self.assertTrue((directory / WRAPPER).stat().st_mode & 0o100)
            with self.assertRaises(FileExistsError):
                prepare(directory)
            events = directory / "events"
            with self.assertRaisesRegex(SystemExit, "cwd"):
                check(directory)
            events.write_text("\n".join(observe(exchange())))
            with self.assertRaisesRegex(SystemExit, "saved"):
                check(directory)
            (project / "Main.hs").write_text(MAIN.replace("routeMissing", "routeAnswer"))
            check(directory)
            events.write_text("\n".join(STEPS[:-1]))
            with self.assertRaisesRegex(SystemExit, "lib"):
                check(directory)
