"""Run the opt-in Linux UI test with a transparent observer for its synthetic Main.hs."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import threading


def run_test():
    real = shutil.which("haskell-language-server-wrapper")
    if not real:
        sys.exit("Install the HLS wrapper on PATH before running this test.")
    with tempfile.TemporaryDirectory() as directory:
        wrapper = Path(directory, "haskell-language-server-wrapper")
        wrapper.write_text(f"#!{sys.executable}\n" + Path(__file__).read_text())
        wrapper.chmod(0o700)
        events = Path(directory, "events")
        events.touch()
        env = dict(os.environ, PATH=directory + os.pathsep + os.environ["PATH"],
                   HINTS_SERVER=real, HINTS_EVENTS=str(events))
        return subprocess.call([
            "xvfb-run", "-a", "-s", "-screen 0 1920x1080x24",
            "./gradlew", "--no-daemon", "--max-workers=2", "testUi", "--tests", "HlsHintsUiTest",
        ], env=env)


def observe():
    real = os.environ["HINTS_SERVER"]
    if "--lsp" not in sys.argv:
        os.execv(real, [real, *sys.argv[1:]])
    server = subprocess.Popen([real, *sys.argv[1:]], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    pending = {}

    def event(name):
        with open(os.environ["HINTS_EVENTS"], "a") as stream:
            print(server.pid, name, file=stream)

    def record(request, msg):
        ident = msg.get("id")
        if request:
            method = msg.get("method")
            if method == "initialize":
                pending[ident] = method
            elif method in ("textDocument/codeLens", "textDocument/hover"):
                if msg["params"]["textDocument"]["uri"].endswith("/Main.hs"):
                    pending[ident] = method
                    event(method)
        elif "method" not in msg and ident in pending:
            method = pending.pop(ident)
            result = msg.get("result")
            if result is None:
                return
            if method == "initialize":
                event("ready")
            elif method == "textDocument/hover":
                event("hovered")
            else:
                evaluate = any(":eval:" in (lens.get("command") or {}).get("command", "") for lens in result)
                event("eval" if evaluate else "no-eval")

    def relay(src, dst, request):
        while True:
            header = []
            for line in iter(src.readline, b""):
                header.append(line)
                if not line.strip():
                    break
            if not header:
                break
            size = next(int(line.split(b":", 1)[1]) for line in header if line.lower().startswith(b"content-length:"))
            body = src.read(size)
            record(request, json.loads(body))
            dst.write(b"".join(header) + body)
            dst.flush()
        dst.close()

    threading.Thread(target=relay, args=(sys.stdin.buffer, server.stdin, True), daemon=True).start()
    relay(server.stdout, sys.stdout.buffer, False)
    return server.wait()


if __name__ == "__main__":
    sys.exit(observe() if Path(sys.argv[0]).name == "haskell-language-server-wrapper" else run_test())
