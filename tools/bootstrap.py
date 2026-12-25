#!/usr/bin/env python3
"""Fetch the pinned bombadil binary, once, and check it is the one this file names.

The version and its digest appear here and nowhere else: the check calls this, and no
other file repeats either number, so there is one place to bump and one digest to trust.

    python3 tools/bootstrap.py            fetch it if it is not already here
    python3 tools/bootstrap.py --check    report whether it is here and correct

The binary is a raw release asset (no archive), x86_64 Linux, and it lives in .tools/bin,
which is ignored by git. A machine without the network and without the binary fails here
with the URL rather than somewhere later with a puzzling error.
"""
import argparse
import hashlib
import os
import stat
import sys
import urllib.error
import urllib.request

VERSION = "0.9.0"
URL = (
    "https://github.com/antithesishq/bombadil/releases/download/v%s/bombadil-x86_64-linux"
    % VERSION
)
SHA256 = "8c5d4a2963a2856931f3251630c5627b8b5e84cd1c5f02f0198f6db23c00b7a4"

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BIN = os.path.join(ROOT, ".tools", "bin", "bombadil")


def digest(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def present():
    """The binary is here and is the one this file names."""
    return os.path.isfile(BIN) and digest(BIN) == SHA256


def fetch():
    """Download it, check the digest, and only then put it in place."""
    os.makedirs(os.path.dirname(BIN), exist_ok=True)
    part = BIN + ".part"
    request = urllib.request.Request(URL, headers={"user-agent": "jin-bootstrap"})
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            with open(part, "wb") as out:
                while True:
                    chunk = response.read(1 << 16)
                    if not chunk:
                        break
                    out.write(chunk)
    except urllib.error.URLError as e:
        raise SystemExit(
            "bootstrap: could not fetch bombadil %s from %s: %s" % (VERSION, URL, e)
        )
    got = digest(part)
    if got != SHA256:
        os.unlink(part)
        raise SystemExit(
            "bootstrap: the file fetched is sha256 %s, not the %s this file pins"
            % (got, SHA256)
        )
    os.replace(part, BIN)
    os.chmod(BIN, os.stat(BIN).st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
    return BIN


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check",
        action="store_true",
        help="report whether the pinned binary is here, and change nothing",
    )
    args = parser.parse_args()
    if present():
        print("bootstrap: bombadil %s is here (%s)" % (VERSION, BIN))
        return 0
    if args.check:
        print("bootstrap: bombadil %s is not here, or is not the pinned build" % VERSION)
        return 1
    print("bootstrap: fetching bombadil %s" % VERSION)
    fetch()
    print("bootstrap: bombadil %s is here (%s)" % (VERSION, BIN))
    return 0


if __name__ == "__main__":
    sys.exit(main())
