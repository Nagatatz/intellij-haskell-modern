#!/usr/bin/env python3
"""Prepare a disposable POSIX HLS project, or exercise it with Starter and Driver."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import threading
from urllib.parse import unquote, urlsplit

PROJECT = "経路 # %20"
WRAPPER = "haskell-language-server-wrapper"
MAIN = "module Main where\nimport Lib\nmain :: IO ()\nmain = print routeMissing\n"
LIB = "module Lib where\nrouteAnswer :: Int\nrouteAnswer = 42\n"
STEPS = ("cwd", "root", "ready", "open", "diagnostic", "change", "clear", "definition", "lib")


def prepare(directory):
    project = directory / PROJECT
    project.mkdir()
    (project / "Main.hs").write_text(MAIN, encoding="utf-8")
    (project / "Lib.hs").write_text(LIB, encoding="utf-8")
    (project / "hie.yaml").write_text("cradle:\n  direct:\n    arguments: [-i.]\n", encoding="utf-8")
    wrapper = directory / WRAPPER
    shutil.copyfile(__file__, wrapper)
    wrapper.chmod(0o700)
    return project


def matches(uri, path):
    """Compare exactly one decoding with the target's path, never a basename or a host path."""
    if not isinstance(uri, str) or re.search(r"[?#\x00-\x20]|%(?![0-9a-fA-F]{2})", uri):
        return False
    try:
        parts = urlsplit(uri)
        return (parts.scheme == "file" and not parts.netloc
                and unquote(parts.path, errors="strict") == str(path))
    except ValueError:
        return False


class Probe:
    """One initialize and one navigation in the same HLS process, in protocol order."""

    def __init__(self, project, events):
        self.project = project
        self.events = events
        self.index = 0
        self.pending = None

    def mark(self, step):
        if self.index < len(STEPS) and step == STEPS[self.index]:
            print(step, file=self.events, flush=True)
            self.index += 1

    def record(self, client, message):
        method = message.get("method")
        params = message.get("params") or {}
        ident = message.get("id")
        if client:
            doc = params.get("textDocument", {})
            if method == "initialize" and ident is not None:
                roots = [item.get("uri") for item in params.get("workspaceFolders") or []]
                if params.get("rootUri") is not None:
                    roots.append(params["rootUri"])
                if roots and all(matches(root, self.project) or matches(root, f"{self.project}/") for root in roots):
                    self.pending = ident
                    self.mark("root")
            elif matches(doc.get("uri"), self.project / "Main.hs"):
                if method == "textDocument/didOpen" and doc.get("text") == MAIN:
                    self.mark("open")
                elif method == "textDocument/didChange" and params.get("contentChanges"):
                    self.mark("change")
                elif method == "textDocument/definition" and ident is not None:
                    self.pending = ident
                    self.mark("definition")
        elif method == "textDocument/publishDiagnostics" and matches(params.get("uri"), self.project / "Main.hs"):
            diagnostics = params.get("diagnostics")
            if diagnostics == []:
                self.mark("clear")
            elif any(d.get("severity") == 1 and "routeMissing" in d.get("message", "") for d in diagnostics or []):
                self.mark("diagnostic")
        elif method is None and ident is not None and ident == self.pending:
            self.pending = None
            result = message.get("result")
            if isinstance(result, dict) and "capabilities" in result:
                self.mark("ready")
            elif result:
                for location in result if isinstance(result, list) else [result]:
                    uri = location.get("targetUri", location.get("uri"))
                    if matches(uri, self.project / "Lib.hs"):
                        self.mark("lib")


def observe(directory):
    # Exclude our own wrapper from the search without changing the server's environment.
    path = os.pathsep.join(p for p in os.get_exec_path() if Path(p).resolve() != directory)
    real = shutil.which(WRAPPER, path=path)
    if not real or Path(real).samefile(__file__):
        sys.exit("Install the real HLS wrapper on the target PATH.")
    if "--lsp" not in sys.argv:
        os.execv(real, [real, *sys.argv[1:]])

    # Never pool evidence across restarts, and never serve an unrelated project.
    project = directory / PROJECT
    if Path.cwd() != project:
        sys.exit("Wrong HLS working directory.")
    with (directory / "events").open("x", encoding="ascii") as events:
        probe = Probe(project, events)
        probe.mark("cwd")
        server = subprocess.Popen([real, *sys.argv[1:]], stdin=subprocess.PIPE, stdout=subprocess.PIPE)

        def relay(source, destination, client):
            try:
                while True:
                    header = []
                    for line in iter(source.readline, b""):
                        header.append(line)
                        if not line.strip():
                            break
                    if not header:
                        break
                    size = next(int(h.split(b":", 1)[1]) for h in header if h.lower().startswith(b"content-length:"))
                    body = source.read(size)
                    probe.record(client, json.loads(body))
                    destination.write(b"".join(header) + body)
                    destination.flush()
            finally:
                destination.close()

        threading.Thread(target=relay, args=(sys.stdin.buffer, server.stdin, True), daemon=True).start()
        relay(server.stdout, sys.stdout.buffer, False)
        return server.wait()


def check(directory):
    events = directory / "events"
    observed = events.read_text(encoding="ascii").splitlines() if events.exists() else []
    for index, step in enumerate(STEPS):
        if observed[index:index + 1] != [step]:
            sys.exit(f"Missing HLS checkpoint: {step}")
    project = directory / PROJECT
    if ((project / "Main.hs").read_text(encoding="utf-8") != MAIN.replace("routeMissing", "routeAnswer")
            or (project / "Lib.hs").read_text(encoding="utf-8") != LIB):
        sys.exit("Unexpected saved project contents.")
    print("HLS protocol and saved files OK:", *STEPS)


def test():
    if not shutil.which(WRAPPER):
        sys.exit("Install the HLS wrapper on PATH.")
    with tempfile.TemporaryDirectory(prefix="hls-route-") as tmp:
        directory = Path(tmp).resolve()
        project = prepare(directory)
        env = dict(os.environ, PATH=str(directory) + os.pathsep + os.environ["PATH"], HLS_ROUTE_PROJECT=str(project))
        result = subprocess.call([
            "xvfb-run", "-a", "-s", "-screen 0 1920x1080x24",
            "./gradlew", "--no-daemon", "--max-workers=2", "testUi", "--rerun", "--tests", "HlsRouteUiTest",
        ], env=env)
        if result:
            sys.exit(result)
        check(directory)


if __name__ == "__main__":
    if Path(__file__).name == WRAPPER:
        sys.exit(observe(Path(__file__).resolve().parent))
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    commands.add_parser("check").add_argument("directory", type=Path)
    commands.add_parser("test")
    args = parser.parse_args()
    if args.command == "prepare":
        directory = Path(tempfile.mkdtemp(prefix="hls-route-")).resolve()
        print("Project:", prepare(directory))
        print("HLS executable:", directory / WRAPPER)
        print("Check directory:", directory)
    elif args.command == "check":
        check(args.directory)
    else:
        test()
