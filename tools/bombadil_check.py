#!/usr/bin/env python3
"""Property-based testing of the site: bombadil drives site/ in a real browser, taking random
actions, and fails when a page throws, rejects a promise it never handles, logs an error or
answers 4xx or 5xx. Nothing here describes a particular page: the defaults are the test.

This check is only for a repository that builds a site: it drives what that site
serves. A repository with no site must not wire it at all, and one that wires it
without a site fails here rather than passing with a note, because a check that
cannot run is a misconfiguration and a green from it would say nothing.

What it drives is the site served from this machine on 127.0.0.1, never the deployed URL: a
check that contacts a real site is an external-site check, and those are manual here. The
origin is the only boundary, so exploration stays inside the page's own links.

Run: python3 tools/bombadil_check.py                  sixty seconds of exploration
     python3 tools/bombadil_check.py --seconds 20     a shorter run
     python3 tools/bombadil_check.py --serve --port 4321
                                                      only serve site/, to replay a trace

Exit 0 when nothing was violated, 1 when a property was or the check itself could not run. A
violation keeps the trace it found, and the run prints the command that replays it. A run that
reached nothing fails: a green that explored nothing says nothing about the site.
"""
import argparse
import http.server
import json
import os
import socketserver
import subprocess
import sys
import threading

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASE = "web"
# The deployed site lives under the repository's name (a GitHub Pages project site), and its
# links are written that way. Serving the same files at the root as well means a link like
# /kapan/surabaya/ finds site/surabaya/ instead of a 404 the site does not have.
PREFIX = "/" + os.path.basename(ROOT) + "/"
BIN = os.path.join(ROOT, ".tools", "bin", "bombadil")
TRACE = os.path.join(ROOT, ".tools", "bombadil", "trace.bin")
DEFAULT_SECONDS = 60
# How long after bombadil's own time limit the check stops waiting for it. Bombadil stops itself
# at --time-limit; this is the backstop for a wedged browser, so a run cannot hold a job open.
GRACE_SECONDS = 120

# What a browser is told each file of the site is. The wasm and the model are sent as bytes
# rather than guessed at: a wrong type here would fail a page for a reason that is not the page.
TYPES = {
    ".css": "text/css; charset=utf-8",
    ".gif": "image/gif",
    ".html": "text/html; charset=utf-8",
    ".ics": "text/calendar; charset=utf-8",
    ".ico": "image/x-icon",
    ".jpeg": "image/jpeg",
    ".jpg": "image/jpeg",
    ".js": "text/javascript; charset=utf-8",
    ".json": "application/json",
    ".onnx": "application/octet-stream",
    ".map": "application/json",
    ".mjs": "text/javascript; charset=utf-8",
    ".png": "image/png",
    ".svg": "image/svg+xml",
    ".tflite": "application/octet-stream",
    ".txt": "text/plain; charset=utf-8",
    ".wasm": "application/wasm",
    ".webmanifest": "application/manifest+json",
    ".webp": "image/webp",
    ".woff2": "font/woff2",
    ".xml": "application/xml",
}
DEFAULT_TYPE = "application/octet-stream"


def file_for(base, url_path):
    """The file a request path names inside the site, or None when it names nothing there."""
    from urllib.parse import unquote

    try:
        rel = unquote(url_path, errors="strict")
    except UnicodeDecodeError:
        return None
    if "%" in url_path and rel == url_path:
        return None
    if rel.endswith("/"):
        rel += "index.html"
    full = os.path.normpath(os.path.join(base, rel.lstrip("/")))
    if os.path.commonpath([os.path.abspath(base), os.path.abspath(full)]) != os.path.abspath(
        base
    ):
        return None
    return full


class Handler(http.server.BaseHTTPRequestHandler):
    """Serve one site directory, saying what each file is and nothing about this machine."""

    base = BASE

    def log_message(self, *args):  # noqa: A003 - the base class's signature
        return

    def do_GET(self):  # noqa: N802 - the base class's signature
        path = self.path.split("?")[0].split("#")[0]
        if path.startswith(PREFIX):
            path = "/" + path[len(PREFIX):]
        if "%" in path:
            try:
                from urllib.parse import unquote

                unquote(path, errors="strict")
            except (UnicodeDecodeError, ValueError):
                self.send_error(400, "not a path this site serves")
                return
        full = file_for(self.base, path)
        if full is None or not os.path.isfile(full):
            body = ("not found: %s\n" % path).encode()
            self.send_response(404)
            self.send_header("content-type", "text/plain; charset=utf-8")
            self.send_header("content-length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        ext = os.path.splitext(full)[1].lower()
        with open(full, "rb") as f:
            body = f.read()
        self.send_response(200)
        self.send_header("content-type", TYPES.get(ext, DEFAULT_TYPE))
        self.send_header("content-length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def serve(root, port=0):
    """Serve the site on 127.0.0.1 and return the origin and a way to stop it."""
    base = os.path.join(root, BASE)
    handler = type("SiteHandler", (Handler,), {"base": base})
    server = Server(("127.0.0.1", port), handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    origin = "http://127.0.0.1:%d/" % server.server_address[1]

    def close():
        server.shutdown()
        server.server_close()

    return origin, close


def run(binary, url, seconds, trace, grace=GRACE_SECONDS):
    """One bombadil run, with a hard stop after the time limit plus the grace."""
    args = [
        binary,
        "browser",
        "test",
        "--headless",
        "--no-sandbox",
        "--exit-on-violation",
        "--time-limit",
        "%ds" % seconds,
        "--output-path",
        trace,
        "--output-path-overwrite",
        url,
    ]
    os.makedirs(os.path.dirname(trace), exist_ok=True)
    env = dict(os.environ)
    if not env.get("CHROME") and env.get("CHROME_PATH"):
        env["CHROME"] = env["CHROME_PATH"]
    child = subprocess.Popen(
        args, cwd=os.path.dirname(os.path.dirname(trace)), stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, env=env, text=True,
    )
    timed_out = False
    try:
        output, _ = child.communicate(timeout=seconds + grace)
    except subprocess.TimeoutExpired:
        timed_out = True
        child.kill()
        output, _ = child.communicate()
    return child.returncode, output or "", timed_out


def read_trace(binary, trace):
    """The trace bombadil wrote, as one JSON object per state. Unreadable is an empty string."""
    if not os.path.isfile(trace):
        return ""
    done = subprocess.run(
        [binary, "trace", "--json", trace], capture_output=True, text=True, check=False
    )
    return done.stdout if done.returncode == 0 else ""


def states_of(text):
    """What one run explored: how many states, which kinds of action, which locations."""
    actions = {}
    locations = set()
    states = 0
    for line in text.split("\n"):
        if not line.strip():
            continue
        state = json.loads(line)
        states += 1
        meta = state.get("metadata") or {}
        action = meta.get("action")
        names = [action] if isinstance(action, str) else list(action or {})
        for name in names:
            actions[name] = actions.get(name, 0) + 1
        url = (meta.get("state") or {}).get("url")
        if url:
            locations.add(url)
    return states, sorted(actions.items(), key=lambda kv: (-kv[1], kv[0])), sorted(locations)


def violations_of(text):
    """The property violations a trace records, in the order the run found them."""
    out = []
    for line in text.split("\n"):
        if not line.strip():
            continue
        state = json.loads(line)
        meta = state.get("metadata") or {}
        for one in meta.get("violations") or []:
            out.append((one.get("name", "?"), (meta.get("state") or {}).get("url", "")))
    return out


def summary(states, actions, locations, seconds):
    kinds = ", ".join("%d %s" % (count, name) for name, count in actions)
    return "%d states, %d %s, %s, in %ds" % (
        states,
        len(locations),
        "location" if len(locations) == 1 else "locations",
        kinds,
        seconds,
    )


def check(seconds):
    """Run the check and return the exit code."""
    if not os.path.isdir(os.path.join(ROOT, BASE)):
        print(
            "bombadil check: no %s/ directory to drive, so this check ran nothing; "
            "a pass here would say nothing about any page" % BASE
        )
        return 1
    if not any(os.scandir(os.path.join(ROOT, BASE))):
        print(
            "bombadil check: %s/ is empty, so there is no page to drive; a pass here would "
            "say nothing about any page" % BASE
        )
        return 1
    if not os.path.isfile(BIN):
        print(
            "bombadil check: %s is missing; run python3 tools/bootstrap.py first" % BIN
        )
        return 1
    try:
        origin, close = serve(ROOT)
    except OSError as e:
        print("bombadil check: could not serve %s/ on 127.0.0.1: %s" % (BASE, e))
        return 1
    try:
        code, output, timed_out = run(BIN, origin, seconds, TRACE)
    finally:
        close()
    text = read_trace(BIN, TRACE)
    broken = violations_of(text)
    if broken:
        for name, url in broken:
            print("bombadil check: %s: %s" % (url or origin, name))
        port = origin.rstrip("/").rsplit(":", 1)[1]
        print(
            "bombadil check: replay it: .tools/bin/bombadil browser test '%s' --headless "
            "--no-sandbox --reproduce %s" % (origin, os.path.relpath(TRACE, ROOT))
        )
        print(
            "bombadil check: serve the site on that port first: python3 "
            "tools/bombadil_check.py --serve --port %s" % port
        )
        return 1
    if timed_out or code not in (0, None):
        print("bombadil check: the run ended with %s%s" % (code, " (timed out)" if timed_out else ""))
        if output.strip():
            print(output.strip())
        return 1
    states, actions, locations = states_of(text)
    if not states or not actions:
        print(
            "bombadil check: the run drove nothing: %d states, %d kinds of action, so a pass "
            "here would say nothing about the site" % (states, len(actions))
        )
        if output.strip():
            print(output.strip())
        return 1
    print("bombadil check: " + summary(states, actions, locations, seconds))
    return 0


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--seconds", type=int, default=DEFAULT_SECONDS)
    parser.add_argument("--serve", action="store_true", help="only serve the site")
    parser.add_argument("--port", type=int, default=0)
    args = parser.parse_args(argv)
    if args.serve:
        try:
            origin, close = serve(ROOT, args.port)
        except OSError as e:
            print("bombadil check: could not serve %s/ on 127.0.0.1:%d: %s" % (BASE, args.port, e))
            return 1
        print("serving %s at %s" % (os.path.join(ROOT, BASE), origin))
        try:
            threading.Event().wait()
        except KeyboardInterrupt:
            close()
        return 0
    return check(args.seconds)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
