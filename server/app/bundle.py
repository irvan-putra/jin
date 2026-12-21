"""Encrypted checkpoint bundle for the hosted bot (server side only).

A bundle is one zip with exactly three members:
  manifest.json   non-secret metadata + sha256 of both ENCRYPTED payloads
                  (never an address, never account content)
  account.backup  core export_backup output (a tar holding the SQLCipher-
                  encrypted account database + blob files), itself wrapped
                  in Fernet so the bundle carries no plaintext payload
  state.bin       Fernet-encrypted tar.gz of the bot's own state
                  (bot_state.json + ops-*.db per-chat stores) - the core
                  backup does NOT carry these (owner binding, chat list,
                  op history live only here)

One operator-held code protects everything. Key separation (one code,
three distinct uses):
  - core SQLCipher passphrase = the code itself (required by import_backup)
  - state cipher key  = SHA-256(code | STATE_DOMAIN), Fernet
  - backup wrap key   = SHA-256(code | WRAP_DOMAIN), Fernet
So the two ciphers never share raw key material. The code comes from the
environment (JIN_TRANSFER_CODE) and is never logged.

Grounding (chatmail core v2.69.0 src/imex.rs):
  - export_backup(context, dir, passphrase): destination is a DIRECTORY;
    core picks the filename; empty passphrase would export UNENCRYPTED
    (never done here); non-empty encrypts the exported database
    (export_database: "Exports the database to *dest*, encrypted using
    *passphrase*", SQLCipher ATTACH ... KEY).
  - import_backup(path, passphrase) restores into a FRESH account.
  - Blobs inside the backup tar are not individually encrypted; that is
    why the whole tar is Fernet-wrapped here.

The manifest format tag and the two domain strings are the on-disk contract
of bundles already stored in the state database, so they are unchanged.
"""

import base64
import hashlib
import io
import json
import os
import re
import shutil
import tarfile
import time
import zipfile

FORMAT = "dcmig/1"
STATE_DOMAIN = b"|jin-migration-state-v1"
WRAP_DOMAIN = b"|jin-migration-wrap-v1"
STAGING_DIR = ".import-staging"
BACKUP_TMP = ".import-backup.tmp"
_STATE_NAMES = ("bot_state.json",)
_STATE_GLOB = re.compile(r"^ops-\d+\.db$")
_SAFE_MEMBER = re.compile(r"^[A-Za-z0-9._-]+$")


class BundleError(Exception):
    pass


def _fernet(code, domain):
    from cryptography.fernet import Fernet
    try:
        raw = hashlib.sha256(code.encode("ascii") + domain).digest()
        return Fernet(base64.urlsafe_b64encode(raw))
    except Exception:
        raise BundleError("malformed transfer code")


def _encrypt(code, domain, payload):
    return _fernet(code, domain).encrypt(payload)


def _decrypt(code, domain, blob):
    try:
        return _fernet(code, domain).decrypt(blob)
    except BundleError:
        raise
    except Exception:
        raise BundleError("wrong transfer code or corrupt payload")


def _sha256(b):
    return hashlib.sha256(b).hexdigest()


# -- bot state archive -------------------------------------------------------

def state_members(files_dir):
    """Only the bot's own persisted state. Excludes: accounts/ (core backup
    carries it), logs, invite files (bearer QRs), marker files."""
    names = [n for n in _STATE_NAMES
             if os.path.isfile(os.path.join(files_dir, n))]
    for n in sorted(os.listdir(files_dir)):
        if _STATE_GLOB.match(n) and os.path.isfile(os.path.join(files_dir, n)):
            names.append(n)
    return names


def build_state_tar(files_dir):
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tar:
        for name in state_members(files_dir):
            tar.add(os.path.join(files_dir, name), arcname=name)
    return buf.getvalue()


def stage_state(tar_bytes, staging_dir):
    """Extract into a staging dir with a strict allowlist on member names
    (flat files only; no paths, no traversal, no links/devices)."""
    if os.path.isdir(staging_dir):
        shutil.rmtree(staging_dir)
    os.makedirs(staging_dir)
    with tarfile.open(fileobj=io.BytesIO(tar_bytes), mode="r:gz") as tar:
        members = tar.getmembers()
        for m in members:
            if not m.isfile() or not _SAFE_MEMBER.match(m.name):
                raise BundleError("unsafe member in state archive: %r" % m.name)
        for m in members:
            src = tar.extractfile(m)
            with open(os.path.join(staging_dir, m.name), "wb") as dst:
                shutil.copyfileobj(src, dst)
    st = os.path.join(staging_dir, "bot_state.json")
    if os.path.exists(st):
        try:
            with open(st) as f:
                json.load(f)
        except Exception:
            raise BundleError("staged bot_state.json does not parse")


def commit_state(staging_dir, files_dir):
    """Move staged files into place. All-or-nothing: existing files are
    first moved aside and restored if any move fails; nothing is deleted
    until every file landed."""
    backups = []
    try:
        for name in sorted(os.listdir(staging_dir)):
            src = os.path.join(staging_dir, name)
            if not os.path.isfile(src):
                continue
            dst = os.path.join(files_dir, name)
            if os.path.exists(dst):
                bak = dst + ".pre-import"
                os.replace(dst, bak)
                backups.append((dst, bak))
            os.replace(src, dst)
    except Exception:
        for dst, bak in reversed(backups):
            try:
                if os.path.isfile(dst):
                    os.unlink(dst)
                os.replace(bak, dst)
            except OSError:
                pass
        raise BundleError("commit failed; previous files restored")
    for dst, bak in backups:
        try:
            os.unlink(bak)
        except OSError:
            pass
    shutil.rmtree(staging_dir, ignore_errors=True)


# -- bundle ------------------------------------------------------------------

def build_bundle(backup_path, files_dir, out_path, code):
    """Wrap a core backup + bot state into one bundle zip. Returns (path, code)."""
    with open(backup_path, "rb") as f:
        backup_raw = f.read()
    wrapped = _encrypt(code, WRAP_DOMAIN, backup_raw)
    state_blob = _encrypt(code, STATE_DOMAIN, build_state_tar(files_dir))
    manifest = {
        "format": FORMAT,
        "created_at": int(time.time()),
        "backup_sha256": _sha256(wrapped),
        "backup_bytes": len(wrapped),
        "state_sha256": _sha256(state_blob),
        "state_bytes": len(state_blob),
    }
    with zipfile.ZipFile(out_path, "w", zipfile.ZIP_STORED) as z:
        z.writestr("manifest.json", json.dumps(manifest, indent=1))
        z.writestr("account.backup", wrapped)
        z.writestr("state.bin", state_blob)
    return out_path, code


def parse_bundle(path):
    """Verify structure + hashes BEFORE trusting any byte of the payload."""
    try:
        with zipfile.ZipFile(path) as z:
            names = set(z.namelist())
            if names != {"manifest.json", "account.backup", "state.bin"}:
                raise BundleError("not a checkpoint bundle (members %s)"
                                  % sorted(names))
            manifest = json.loads(z.read("manifest.json"))
            backup = z.read("account.backup")
            blob = z.read("state.bin")
    except BundleError:
        raise
    except Exception as e:
        raise BundleError("unreadable bundle: %s" % e)
    if manifest.get("format") != FORMAT:
        raise BundleError("unsupported bundle format %r" % manifest.get("format"))
    if _sha256(backup) != manifest.get("backup_sha256"):
        raise BundleError("account.backup payload corrupted (hash mismatch)")
    if _sha256(blob) != manifest.get("state_sha256"):
        raise BundleError("state.bin payload corrupted (hash mismatch)")
    return {"manifest": manifest, "backup": backup, "state_blob": blob}


# -- restore (fresh container boot) ------------------------------------------

def restore_bundle(files_dir, bundle_path, code, rpc_factory):
    """Verify -> decrypt -> stage -> import account -> verify identity ->
    commit state. Any failure before commit leaves the install untouched;
    a failed account import removes the half-imported account."""
    from bot_runtime import _account_addr, save_state
    parsed = parse_bundle(bundle_path)
    backup_raw = _decrypt(code, WRAP_DOMAIN, parsed["backup"])
    state_tar = _decrypt(code, STATE_DOMAIN, parsed["state_blob"])
    staging = os.path.join(files_dir, STAGING_DIR)
    rpc, dc = rpc_factory(None, files_dir)
    acct = None
    tmp = os.path.join(files_dir, BACKUP_TMP)
    try:
        if [a for a in dc.get_all_accounts() if a.is_configured()]:
            raise BundleError(
                "this install already has a configured bot account - "
                "refusing to overwrite it")
        stage_state(state_tar, staging)
        staged_addr = None
        st_path = os.path.join(staging, "bot_state.json")
        if os.path.exists(st_path):
            with open(st_path) as f:
                staged_addr = (json.load(f).get("bot_addr") or "") or None
        acct = dc.add_account()
        with open(tmp, "wb") as f:
            f.write(backup_raw)
        acct.import_backup(tmp, code)
        if not acct.is_configured():
            raise BundleError("import left the account unconfigured")
        addr = _account_addr(acct)
        if staged_addr and addr and staged_addr != addr:
            raise BundleError(
                "identity mismatch: state belongs to a different bot address")
    except Exception:
        if acct is not None:
            try:
                acct.remove()   # no half-imported account left behind
            except Exception:
                pass
        shutil.rmtree(staging, ignore_errors=True)
        raise
    finally:
        try:
            rpc.close()
        except Exception:
            pass
        try:
            os.unlink(tmp)
        except OSError:
            pass
    commit_state(staging, files_dir)
    if not os.path.exists(os.path.join(files_dir, "bot_state.json")):
        save_state(files_dir, provisioned=True, bot_addr=addr)
    return addr
