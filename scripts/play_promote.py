#!/usr/bin/env python3
"""Put an uploaded Play release on the closed testing (Alpha) track.

The release workflow uploads each tag's AAB to the internal track; this then makes the same
version code the whole Alpha track: one edit (insert, tracks.update alpha, commit) that replaces
whatever Alpha held. Standard library only, plus the `openssl` CLI to sign the service account's
JWT (RS256), so nothing unpinned runs next to the Play credentials.

The service account JSON comes from the PLAY_SERVICE_ACCOUNT_JSON environment variable (or
--service-account FILE when run by hand). It is never logged; its private key is written only to a
0600 temporary file (in $RUNNER_TEMP on Actions) for openssl, and deleted right after signing.

Rerunning for a version Alpha already holds succeeds without changing anything. Alpha holding a
higher version code is an error: promote by hand instead (docs/play.md).

    PLAY_SERVICE_ACCOUNT_JSON="$(cat key.json)" \\
      python3 scripts/play_promote.py --version 0.1.11 --notes whatsnew-en-US
    python3 scripts/play_promote.py --version 0.1.11 --notes whatsnew-en-US --dry-run
"""

import argparse
import base64
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

PACKAGE = "dev.wooloo.mobile"
TRACK = "alpha"
LANGUAGE = "en-US"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
TOKEN_URI = "https://oauth2.googleapis.com/token"
API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications"
NOTES_LIMIT = 500


class PromoteError(Exception):
    pass


def version_code(version):
    """The version code Gradle gives VERSION: major * 1,000,000 + minor * 1,000 + patch."""
    match = re.fullmatch(r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", version)
    if not match:
        raise PromoteError(f"version must look like 1.2.3, got {version!r}")
    major, minor, patch = (int(part) for part in match.groups())
    if minor > 999 or patch > 999:
        raise PromoteError(f"version {version} has a minor or patch above 999")
    code = major * 1_000_000 + minor * 1_000 + patch
    if not 1 <= code <= 2_100_000_000:
        raise PromoteError(f"version code {code} for {version} is outside Google Play's range")
    return code


def read_notes(path):
    with open(path, encoding="utf-8") as f:
        text = f.read().strip()
    if not text:
        raise PromoteError(f"{path} is empty")
    if len(text) > NOTES_LIMIT:
        raise PromoteError(f"{path} has {len(text)} characters; Play allows {NOTES_LIMIT}")
    return text


def track_body(version, code, notes):
    return {
        "track": TRACK,
        "releases": [{
            "name": version,
            "versionCodes": [str(code)],
            "status": "completed",
            "releaseNotes": [{"language": LANGUAGE, "text": notes}],
        }],
    }


def jwt_claims(account, now):
    return {
        "iss": account["client_email"],
        "scope": SCOPE,
        "aud": account.get("token_uri") or TOKEN_URI,
        "iat": now,
        "exp": now + 3600,
    }


def _b64url(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def openssl_sign(private_key_pem, data):
    """RS256 with the `openssl` CLI; the key lives only in a 0600 temporary file while it runs."""
    fd, path = tempfile.mkstemp(prefix="play-key-", dir=os.environ.get("RUNNER_TEMP"))
    try:
        with os.fdopen(fd, "w") as f:
            f.write(private_key_pem)
        result = subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", path],
            input=data, capture_output=True, check=False,
        )
    finally:
        os.remove(path)
    if result.returncode != 0 or not result.stdout:
        raise PromoteError("openssl could not sign the service account JWT")
    return result.stdout


def make_jwt(account, now, sign=openssl_sign):
    header = _b64url(json.dumps({"alg": "RS256", "typ": "JWT"}, separators=(",", ":")).encode())
    payload = _b64url(json.dumps(jwt_claims(account, now), separators=(",", ":")).encode())
    signing_input = f"{header}.{payload}".encode("ascii")
    return f"{header}.{payload}.{_b64url(sign(account['private_key'], signing_input))}"


def urllib_transport(method, url, headers, data):
    """Returns (status, body bytes). HTTP errors come back as a status, never as an exception."""
    request = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()


class Play:
    def __init__(self, transport, token=None):
        self.transport = transport
        self.token = token

    def call(self, method, url, body=None, form=None):
        headers = {}
        data = None
        if form is not None:
            data = urllib.parse.urlencode(form).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        elif body is not None:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        status, raw = self.transport(method, url, headers, data)
        if not 200 <= status < 300:
            # The response may echo the request, never the token; keep it short anyway.
            detail = raw.decode("utf-8", "replace")[:500] if raw else ""
            raise PromoteError(f"{method} {url.split('?')[0]} failed with HTTP {status}: {detail}")
        if not raw:
            return {}
        try:
            return json.loads(raw)
        except ValueError:
            raise PromoteError(f"{method} {url.split('?')[0]} returned HTTP {status} with a body that is not JSON") from None

    def authorize(self, account, now, sign=openssl_sign, mask=False):
        assertion = make_jwt(account, now, sign)
        reply = self.call("POST", account.get("token_uri") or TOKEN_URI, form={
            "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
            "assertion": assertion,
        })
        token = reply.get("access_token")
        if not token:
            raise PromoteError("the token endpoint returned no access token")
        if mask:
            print(f"::add-mask::{token}", flush=True)
        self.token = token


def already_promoted(track, body):
    """Alpha already holds exactly this release."""
    def key(release):
        notes = {n.get("language"): n.get("text") for n in release.get("releaseNotes", [])}
        return (release.get("name"), [str(c) for c in release.get("versionCodes", [])],
                release.get("status"), notes)
    return [key(r) for r in track.get("releases", [])] == [key(r) for r in body["releases"]]


def highest_code(track):
    codes = [int(c) for r in track.get("releases", []) for c in r.get("versionCodes", [])]
    return max(codes, default=0)


def promote(play, version, notes, package=PACKAGE, log=print):
    code = version_code(version)
    body = track_body(version, code, notes)
    edits = f"{API}/{package}/edits"
    edit = play.call("POST", edits, body={}).get("id")
    if not edit:
        raise PromoteError("Play created an edit without an id")
    committed = False
    try:
        current = play.call("GET", f"{edits}/{edit}/tracks/{TRACK}")
        if already_promoted(current, body):
            log(f"{TRACK} already holds {version} ({code}); nothing to do")
            return False
        higher = highest_code(current)
        if higher > code:
            raise PromoteError(
                f"{TRACK} holds version code {higher}, higher than {version} ({code}); "
                "promote by hand in Play Console if that is intended")
        play.call("PUT", f"{edits}/{edit}/tracks/{TRACK}", body=body)
        play.call("POST", f"{edits}/{edit}:commit")
        committed = True
        log(f"{TRACK} now holds {version} ({code}), status completed")
        return True
    finally:
        if not committed:
            # Best effort: an abandoned edit expires by itself, and its failure must not hide the real one.
            try:
                play.call("DELETE", f"{edits}/{edit}")
            except (PromoteError, OSError):
                pass


def load_account(path):
    raw = None
    if path:
        with open(path, encoding="utf-8") as f:
            raw = f.read()
    else:
        raw = os.environ.get("PLAY_SERVICE_ACCOUNT_JSON")
    if not raw:
        raise PromoteError("set PLAY_SERVICE_ACCOUNT_JSON or pass --service-account")
    try:
        account = json.loads(raw)
    except ValueError:
        raise PromoteError("the service account is not valid JSON") from None
    if not account.get("client_email") or not account.get("private_key"):
        raise PromoteError("the service account lacks client_email or private_key")
    return account


def main(argv=None, transport=urllib_transport, sign=openssl_sign, now=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--version", required=True, help="X.Y.Z, as tagged and uploaded")
    parser.add_argument("--notes", required=True, help="the en-US what's new file (play_notes.py output)")
    parser.add_argument("--package", default=PACKAGE)
    parser.add_argument("--service-account", help="the JSON key file (default: $PLAY_SERVICE_ACCOUNT_JSON)")
    parser.add_argument("--dry-run", action="store_true", help="print the planned track body and stop")
    args = parser.parse_args(argv)
    try:
        notes = read_notes(args.notes)
        body = track_body(args.version, version_code(args.version), notes)
        if args.dry_run:
            print(json.dumps(body, indent=2, ensure_ascii=False))
            return 0
        play = Play(transport)
        play.authorize(load_account(args.service_account), int(now if now is not None else time.time()),
                       sign=sign, mask=os.environ.get("GITHUB_ACTIONS") == "true")
        promote(play, args.version, notes, package=args.package)
        return 0
    except (PromoteError, OSError) as e:
        if os.environ.get("GITHUB_ACTIONS") == "true":
            print(f"::error::Alpha promotion failed: {e}", flush=True)
        else:
            print(f"error: {e}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
