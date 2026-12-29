#!/usr/bin/env python3
"""Pass LSP frames through unchanged. Record only metadata for the synthetic fixture."""
import json
import os
import subprocess
import sys
import threading
from pathlib import Path

real = os.environ["HLS_REAL"]
if "--lsp" not in sys.argv:
    os.execv(real, [real, *sys.argv[1:]])
server = subprocess.Popen([real, *sys.argv[1:]], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
log = Path(os.environ["EVIDENCE"]) / f"hls-{server.pid}.txt"
requests = {}
methods = {"initialize", "shutdown", "textDocument/completion", "textDocument/prepareRename",
           "textDocument/rename", "textDocument/hover", "textDocument/definition",
           "textDocument/semanticTokens/full", "textDocument/semanticTokens/full/delta",
           "textDocument/semanticTokens/range"}


def record(direction, msg):
    ident = msg.get("id")
    target = ""
    if direction == "request":
        method = msg.get("method")
        if method not in methods:
            return
        params = msg.get("params") or {}
        uri = params.get("textDocument", {}).get("uri", "")
        target = next((name for name in ("Main.hs", "Lib.hs") if uri.endswith("/" + name)), "")
        requests[ident] = (method, target)
        detail = ""
        if method == "initialize":
            opts = params["initializationOptions"]["haskell"]["plugin"]["semanticTokens"]["globalOn"]
            client = params["capabilities"]["textDocument"]
            detail = f"semanticTokens={opts} client: tokens={'semanticTokens' in client} rename={'rename' in client}"
    else:
        if "method" in msg or ident not in requests:
            return
        method, target = requests.pop(ident)
        result = msg.get("result")
        detail = f"ok={result is not None or method == 'shutdown'}"
        if "error" in msg:
            detail = f"error={msg['error'].get('code')}"
        elif method == "initialize" and result:
            caps = result["capabilities"]
            detail += f" server: tokens={bool(caps.get('semanticTokensProvider'))} rename={bool(caps.get('renameProvider'))}"
        elif "semanticTokens" in method and result:
            detail += f" tokens={len(result.get('data', [])) // 5}"
        elif method == "textDocument/hover":
            detail += f" haddock={'LocalProbeHaddock' in str(result)}"
        elif method == "textDocument/completion":
            items = result.get("items", []) if isinstance(result, dict) else result or []
            detail += f" candidates={len(items)} match={any(i.get('label') == 'probeAnswerZebra' for i in items)}"
        elif method == "textDocument/rename" and result:
            count = sum(len(c.get("edits", [])) for c in result.get("documentChanges", []))
            count += sum(len(v) for v in result.get("changes", {}).values())
            detail += f" edits={count}"
    with log.open("a") as stream:
        print(direction, method, target, detail, file=stream)


def relay(src, dst, direction):
    while True:
        header = []
        for line in iter(src.readline, b""):
            header.append(line)
            if not line.strip():
                break
        if not header:
            break
        size = next(int(s.split(b":", 1)[1]) for s in header if s.lower().startswith(b"content-length:"))
        body = src.read(size)
        try:
            record(direction, json.loads(body))
        except Exception as exc:
            with log.open("a") as stream:
                print("observer error", type(exc).__name__, file=stream)
        dst.write(b"".join(header) + body)
        dst.flush()
    dst.close()


threading.Thread(target=relay, args=(sys.stdin.buffer, server.stdin, "request"), daemon=True).start()
relay(server.stdout, sys.stdout.buffer, "response")
sys.exit(server.wait())
