import contextlib
import io
import itertools
import os
from pathlib import Path, PurePosixPath
import random
import subprocess
import tempfile
import unittest
from urllib.parse import quote

from check_hls_route import MAIN, PROJECT, STEPS, WRAPPER, Probe, check, matches, prepare

ROOT = PurePosixPath("/work") / PROJECT
URI = "file://" + quote(str(ROOT))
MAIN_URI = URI + "/Main.hs"
LIB_URI = URI + "/Lib.hs"


def exchange():
    doc = {"uri": MAIN_URI}
    return [
        (True, dict(method="initialize", id=0, params=dict(rootUri=URI, workspaceFolders=[{"uri": URI}]))),
        (False, dict(id=0, result={"capabilities": {}})),
        (True, dict(method="textDocument/didOpen", params=dict(textDocument=dict(doc, text=MAIN, version=1)))),
        (False, dict(method="textDocument/publishDiagnostics", params=dict(
            doc, diagnostics=[dict(severity=1, message="Variable not in scope: routeMissing")]))),
        (True, dict(method="textDocument/didChange", params=dict(
            textDocument=dict(doc, version=2), contentChanges=[{"text": MAIN.replace("routeMissing", "routeAnswer")}]))),
        (False, dict(method="textDocument/publishDiagnostics", params=dict(doc, diagnostics=[]))),
        (True, dict(method="textDocument/definition", id=3, params=dict(textDocument=doc, position=dict(line=3, character=15)))),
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
            (2, dict(params=dict(textDocument=dict(uri=URI + "%2FMain.hs", text=MAIN, version=1)))),
            (2, dict(params=dict(textDocument=dict(uri=MAIN_URI.replace("%2520", "%20"), text=MAIN, version=1)))),
            (3, dict(params=dict(uri=MAIN_URI, diagnostics=[dict(severity=2, message="routeMissing")]))),
            (4, dict(params=dict(textDocument=dict(uri=MAIN_URI, version=2), contentChanges=[]))),
            (5, dict(params=dict(uri=LIB_URI, diagnostics=[]))),
            (6, dict(params=dict(textDocument={"uri": "file:///other/Main.hs"}, position=dict(line=3, character=15)))),
            (7, dict(id=4)),
            (7, dict(result=[])),
            (7, dict(result=[{"uri": "file:///other/Lib.hs"}])),
        ]:
            frames = exchange()
            frames[index][1].update(replacement)
            self.assertNotEqual(STEPS, observe(frames), (index, replacement))

    def test_edit_reaches_hls_before_matching_diagnostics(self):
        for changes in [[{"text": MAIN}], [{"text": "routeAnswer"}],
                        [dict(range=dict(start=dict(line=3, character=12), end=dict(line=3, character=25)),
                              text="routeAnswer")]]:
            frames = exchange()
            frames[4][1]["params"]["contentChanges"] = changes
            self.assertEqual(STEPS[:5], observe(frames))
        for index, stale in [(3, 0), (5, 1)]:
            frames = exchange()
            frames[index][1]["params"]["version"] = stale
            self.assertNotEqual(STEPS, observe(frames))

        frames = exchange()
        frames[3][1]["params"]["version"] = 1
        frames[5][1]["params"]["version"] = 2
        self.assertEqual(STEPS, observe(frames))
        # Omit the diagnostic version so its own guard cannot hide a stale edit.
        del frames[5][1]["params"]["version"]
        frames[4][1]["params"]["textDocument"]["version"] = 1
        self.assertNotEqual(STEPS, observe(frames))
        frames = exchange()
        frames.insert(5, (True, dict(method="textDocument/didChange", params=dict(
            textDocument=dict(uri=MAIN_URI, version=3), contentChanges=[{"text": MAIN}]))))
        self.assertNotEqual(STEPS, observe(frames))

        frames = exchange()
        frames[4][1]["params"]["contentChanges"] = [
            dict(range=dict(start=dict(line=3, character=13), end=dict(line=3, character=25)), text="routeAnswer")
        ]
        self.assertEqual(STEPS, observe(frames))

        # The second edit uses the intermediate document's coordinates.
        frames = exchange()
        frames[4][1]["params"]["contentChanges"] = [
            dict(range=dict(start=dict(line=3, character=18), end=dict(line=3, character=25)), text=""),
            dict(range=dict(start=dict(line=3, character=18), end=dict(line=3, character=18)), text="Answer"),
        ]
        self.assertEqual(STEPS, observe(frames))
        frames[4][1]["params"]["contentChanges"] = [
            dict(range=dict(start=dict(line=2, character=0), end=dict(line=4, character=0)),
                 text="main :: IO ()\nmain = print routeAnswer\n")
        ]
        self.assertEqual(STEPS, observe(frames))
        frames[4:5] = [
            (True, dict(method="textDocument/didChange", params=dict(
                textDocument=dict(uri=MAIN_URI, version=v), contentChanges=[{"text": MAIN.replace("Missing", suffix)}])))
            for v, suffix in [(2, "A"), (3, "Answer")]
        ]
        self.assertEqual(STEPS, observe(frames))

    def test_one_open_document_per_trial(self):
        close = (True, dict(method="textDocument/didClose", params=dict(textDocument=dict(uri=MAIN_URI))))
        reopen = (True, dict(method="textDocument/didOpen", params=dict(
            textDocument=dict(uri=MAIN_URI, version=3, text=MAIN.replace("routeMissing", "routeAnswer")))))
        other = (True, dict(method="textDocument/didClose", params=dict(textDocument=dict(uri=LIB_URI))))
        frames = exchange()
        frames[5][1]["params"]["version"] = 2
        # Include the gap between the definition request and its response.
        for gap in range(3, len(frames)):
            for interruption in [[close], [reopen], [close, reopen]]:
                trace = frames[:gap] + interruption + frames[gap:]
                self.assertEqual(STEPS[:gap + 1], observe(trace), (gap, interruption))
            self.assertEqual(STEPS, observe(frames[:gap] + [other] + frames[gap:]))
        self.assertEqual(STEPS, observe(frames + [close]))

    def test_other_request_cannot_supply_the_response(self):
        for request, response in [(0, 1), (6, 7)]:
            frames = exchange()
            frames[response][1]["id"] = 4
            frames.insert(response, (True, dict(frames[request][1], id=4)))
            self.assertNotEqual(STEPS, observe(frames))
            frames[response + 1][1]["id"] = frames[request][1]["id"]
            self.assertEqual(STEPS, observe(frames))
        frames = exchange()
        frames[6][1]["params"]["position"] = dict(line=1, character=8)  # import Lib
        self.assertNotEqual(STEPS, observe(frames))
        frames.insert(6, exchange()[6])
        frames[7][1]["id"] = frames[8][1]["id"] = 4
        self.assertNotEqual(STEPS, observe(frames))

    def test_target_paths(self):
        seed = 3716
        rng = random.Random(seed)
        for _ in range(500):
            segment = "".join(rng.choices("a #%?+\\あ📁é\u0301", k=rng.randint(1, 32)))
            path = ROOT / segment / "Main.hs"
            uri = "file://" + quote(str(path))
            self.assertTrue(matches(uri, path), (seed, path))
            for wrong in [uri.replace("file://", "file://host"), uri.replace("file:", "https:"),
                          uri.replace("%25", "%2525"), uri + "?", uri + "#", uri.replace("%23", "#"),
                          uri.replace("%20", " "), uri.replace("/work/", "/mount/work/"),
                          uri.replace("/Main.hs", "%2FMain.hs"), uri.replace("/Main.hs", "%2fMain.hs")]:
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
            with contextlib.redirect_stdout(io.StringIO()):
                check(directory)
            events.write_text("\n".join(STEPS[:-1]))
            with self.assertRaisesRegex(SystemExit, "lib"):
                check(directory)
