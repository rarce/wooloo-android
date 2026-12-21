import base64
import io
import json
import os
import shutil
import subprocess
import tempfile
import unittest
import urllib.error
from contextlib import redirect_stdout
from pathlib import Path
from unittest import mock

import play_promote
from play_promote import API, PromoteError, Play, jwt_claims, make_jwt, promote, track_body, version_code

ACCOUNT = {
    "client_email": "play-publisher@example.iam.gserviceaccount.com",
    "private_key": "-----BEGIN PRIVATE KEY-----\nnot a key\n-----END PRIVATE KEY-----\n",
    "token_uri": "https://oauth2.googleapis.com/token",
}
EDITS = f"{API}/dev.wooloo.mobile/edits"


def b64json(part):
    return json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))


class FakePlay:
    """A stubbed HTTP layer: records every request and answers from a table."""

    def __init__(self, alpha=None, fail=None, replies=None, raises=None):
        self.alpha = alpha or {"track": "alpha", "releases": []}
        self.fail = fail or {}
        self.replies = replies or {}  # (method, url suffix) -> (status, body)
        self.raises = raises or {}  # (method, url suffix) -> exception
        self.requests = []

    def __call__(self, method, url, headers, data):
        body = data.decode() if data else None
        self.requests.append((method, url, headers, body))
        for (m, suffix), status in self.fail.items():
            if m == method and url.endswith(suffix):
                return status, b'{"error": {"message": "nope"}}'
        for (m, suffix), error in self.raises.items():
            if m == method and url.endswith(suffix):
                raise error
        for (m, suffix), reply in self.replies.items():
            if m == method and url.endswith(suffix):
                return reply
        if url == ACCOUNT["token_uri"]:
            return 200, b'{"access_token": "ya29.secret-token", "expires_in": 3599}'
        if method == "POST" and url == EDITS:
            return 200, b'{"id": "e1"}'
        if method == "GET" and url == f"{EDITS}/e1/tracks/alpha":
            return 200, json.dumps(self.alpha).encode()
        if method == "PUT" and url == f"{EDITS}/e1/tracks/alpha":
            return 200, data
        if method == "POST" and url == f"{EDITS}/e1:commit":
            return 200, b'{"id": "e1"}'
        if method == "DELETE" and url == f"{EDITS}/e1":
            return 204, b""
        return 404, b"unexpected request"

    def calls(self):
        return [(m, u.replace(EDITS, "edits")) for m, u, _, _ in self.requests]


class VersionCodeTest(unittest.TestCase):
    def test_matches_gradle(self):
        self.assertEqual(1010, version_code("0.1.10"))
        self.assertEqual(1002, version_code("0.1.2"))
        self.assertEqual(2_003_004, version_code("2.3.4"))
        self.assertEqual(2_100_000_000, version_code("2100.0.0"))

    def test_rejects_what_gradle_rejects(self):
        for bad in ["0.1", "v0.1.10", "01.2.3", "0.1000.0", "0.1.1000", "2100.0.1", "0.0.0"]:
            with self.subTest(bad), self.assertRaises(PromoteError):
                version_code(bad)


class JwtTest(unittest.TestCase):
    def test_claims(self):
        self.assertEqual({
            "iss": ACCOUNT["client_email"],
            "scope": "https://www.googleapis.com/auth/androidpublisher",
            "aud": "https://oauth2.googleapis.com/token",
            "iat": 1000,
            "exp": 4600,
        }, jwt_claims(ACCOUNT, 1000))

    def test_token_uri_defaults_to_google(self):
        account = {k: v for k, v in ACCOUNT.items() if k != "token_uri"}
        self.assertEqual("https://oauth2.googleapis.com/token", jwt_claims(account, 0)["aud"])

    def test_signs_header_and_payload(self):
        signed = []
        token = make_jwt(ACCOUNT, 1000, sign=lambda key, data: signed.append((key, data)) or b"sig")
        header, payload, signature = token.split(".")
        self.assertEqual({"alg": "RS256", "typ": "JWT"}, b64json(header))
        self.assertEqual(jwt_claims(ACCOUNT, 1000), b64json(payload))
        self.assertEqual(base64.urlsafe_b64encode(b"sig").rstrip(b"=").decode(), signature)
        self.assertEqual([(ACCOUNT["private_key"], f"{header}.{payload}".encode())], signed)

    @unittest.skipUnless(shutil.which("openssl"), "openssl not installed")
    def test_openssl_signature_verifies_and_leaves_no_key_behind(self):
        with tempfile.TemporaryDirectory() as tmp:
            key = Path(tmp, "key.pem")
            subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048",
                            "-out", str(key)], check=True, capture_output=True)
            pub = Path(tmp, "pub.pem")
            subprocess.run(["openssl", "pkey", "-in", str(key), "-pubout", "-out", str(pub)],
                           check=True, capture_output=True)
            runner = Path(tmp, "runner")
            runner.mkdir()
            with mock.patch.dict(os.environ, {"RUNNER_TEMP": str(runner)}):
                token = make_jwt({**ACCOUNT, "private_key": key.read_text()}, 1000)
            self.assertEqual([], list(runner.iterdir()), "the key file must be deleted")
            header, payload, signature = token.split(".")
            sig = Path(tmp, "sig")
            sig.write_bytes(base64.urlsafe_b64decode(signature + "=" * (-len(signature) % 4)))
            data = Path(tmp, "data")
            data.write_bytes(f"{header}.{payload}".encode())
            verified = subprocess.run(["openssl", "dgst", "-sha256", "-verify", str(pub), "-signature", str(sig),
                                       str(data)], capture_output=True)
            self.assertEqual(0, verified.returncode, verified.stdout + verified.stderr)


class PromoteTest(unittest.TestCase):
    def play(self, fake):
        play = Play(fake)
        play.authorize(ACCOUNT, 1000, sign=lambda key, data: b"sig")
        return play

    def test_one_edit_replaces_alpha_with_the_uploaded_release(self):
        fake = FakePlay(alpha={"track": "alpha", "releases": [
            {"name": "0.1.6", "versionCodes": ["1006"], "status": "completed"}]})
        changed = promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)
        self.assertTrue(changed)
        self.assertEqual([
            ("POST", ACCOUNT["token_uri"]),
            ("POST", "edits"),
            ("GET", "edits/e1/tracks/alpha"),
            ("PUT", "edits/e1/tracks/alpha"),
            ("POST", "edits/e1:commit"),
        ], fake.calls())
        put = fake.requests[3]
        self.assertEqual("Bearer ya29.secret-token", put[2]["Authorization"])
        self.assertEqual({
            "track": "alpha",
            "releases": [{
                "name": "0.1.10",
                "versionCodes": ["1010"],
                "status": "completed",
                "releaseNotes": [{"language": "en-US", "text": "What's new"}],
            }],
        }, json.loads(put[3]))

    def test_token_request_is_a_jwt_bearer_grant(self):
        fake = FakePlay()
        self.play(fake)
        method, url, headers, body = fake.requests[0]
        self.assertEqual("application/x-www-form-urlencoded", headers["Content-Type"])
        self.assertNotIn("Authorization", headers)
        self.assertIn("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer", body)
        self.assertIn("assertion=", body)

    def test_rerunning_for_the_same_release_changes_nothing(self):
        fake = FakePlay(alpha=track_body("0.1.10", 1010, "What's new"))
        changed = promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)
        self.assertFalse(changed)
        self.assertEqual([("POST", ACCOUNT["token_uri"]), ("POST", "edits"),
                          ("GET", "edits/e1/tracks/alpha"), ("DELETE", "edits/e1")], fake.calls())

    def test_the_same_version_with_other_notes_is_updated(self):
        fake = FakePlay(alpha=track_body("0.1.10", 1010, "Old notes"))
        self.assertTrue(promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None))
        self.assertIn(("POST", "edits/e1:commit"), fake.calls())

    def test_a_higher_version_code_in_alpha_fails_without_committing(self):
        fake = FakePlay(alpha=track_body("0.2.0", 2000, "Newer"))
        with self.assertRaisesRegex(PromoteError, "2000, higher than 0.1.10"):
            promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)
        self.assertNotIn(("PUT", "edits/e1/tracks/alpha"), fake.calls())
        self.assertEqual(("DELETE", "edits/e1"), fake.calls()[-1])

    def test_an_http_failure_stops_and_discards_the_edit(self):
        fake = FakePlay(fail={("PUT", "/tracks/alpha"): 403})
        with self.assertRaisesRegex(PromoteError, "HTTP 403"):
            promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)
        self.assertNotIn(("POST", "edits/e1:commit"), fake.calls())
        self.assertEqual(("DELETE", "edits/e1"), fake.calls()[-1])

    def test_a_failed_commit_is_an_error(self):
        fake = FakePlay(fail={("POST", ":commit"): 400})
        with self.assertRaisesRegex(PromoteError, "HTTP 400"):
            promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)

    def test_a_successful_reply_that_is_not_json_is_an_error(self):
        fake = FakePlay(replies={("GET", "/tracks/alpha"): (200, b"<html>proxy</html>")})
        with self.assertRaisesRegex(PromoteError, "not JSON"):
            promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)
        self.assertEqual(("DELETE", "edits/e1"), fake.calls()[-1])

    def test_an_edit_without_an_id_is_an_error(self):
        fake = FakePlay(replies={("POST", "/edits"): (200, b"{}")})
        with self.assertRaisesRegex(PromoteError, "without an id"):
            promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)

    def test_a_network_error_while_discarding_the_edit_keeps_the_real_error(self):
        fake = FakePlay(fail={("PUT", "/tracks/alpha"): 403},
                        raises={("DELETE", "/edits/e1"): urllib.error.URLError("connection reset")})
        with self.assertRaisesRegex(PromoteError, "HTTP 403"):
            promote(self.play(fake), "0.1.10", "What's new", log=lambda _: None)

    def test_a_failed_token_request_is_an_error(self):
        with self.assertRaisesRegex(PromoteError, "HTTP 401"):
            self.play(FakePlay(fail={("POST", "/token"): 401}))


class MainTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.notes = Path(self.tmp.name, "whatsnew-en-US")
        self.notes.write_text("• Swiping no longer types arrow keys.\n", encoding="utf-8")

    def run_main(self, *args, fake=None, env=None):
        out = io.StringIO()
        with mock.patch.dict(os.environ, env or {}, clear=False), redirect_stdout(out):
            code = play_promote.main(["--version", "0.1.10", "--notes", str(self.notes), *args],
                                     transport=fake or FakePlay(), sign=lambda key, data: b"sig", now=1000)
        return code, out.getvalue()

    def test_notes_are_read_from_the_file(self):
        fake = FakePlay()
        code, _ = self.run_main(fake=fake, env={"PLAY_SERVICE_ACCOUNT_JSON": json.dumps(ACCOUNT)})
        self.assertEqual(0, code)
        put = json.loads(fake.requests[3][3])
        self.assertEqual("• Swiping no longer types arrow keys.", put["releases"][0]["releaseNotes"][0]["text"])

    def test_dry_run_prints_the_body_and_sends_nothing(self):
        fake = FakePlay()
        code, out = self.run_main("--dry-run", fake=fake)
        self.assertEqual(0, code)
        self.assertEqual([], fake.requests)
        self.assertEqual(track_body("0.1.10", 1010, "• Swiping no longer types arrow keys."), json.loads(out))

    def test_the_token_is_masked_on_actions_and_never_printed_otherwise(self):
        env = {"PLAY_SERVICE_ACCOUNT_JSON": json.dumps(ACCOUNT), "GITHUB_ACTIONS": "true"}
        _, out = self.run_main(env=env)
        self.assertIn("::add-mask::ya29.secret-token", out)
        self.assertEqual(1, out.count("ya29.secret-token"))
        self.assertNotIn("not a key", out)

    def test_failures_exit_non_zero_with_an_annotation(self):
        env = {"PLAY_SERVICE_ACCOUNT_JSON": json.dumps(ACCOUNT), "GITHUB_ACTIONS": "true"}
        code, out = self.run_main(fake=FakePlay(fail={("PUT", "/tracks/alpha"): 500}), env=env)
        self.assertEqual(1, code)
        self.assertIn("::error::Alpha promotion failed", out)
        self.assertNotIn("not a key", out)

    def test_unexpected_replies_and_network_errors_become_an_annotation(self):
        env = {"PLAY_SERVICE_ACCOUNT_JSON": json.dumps(ACCOUNT), "GITHUB_ACTIONS": "true"}
        for fake in [
            FakePlay(replies={("POST", "/edits"): (200, b"not json")}),
            FakePlay(replies={("POST", "/edits"): (200, b'{"kind": "edit"}')}),
            FakePlay(raises={("GET", "/tracks/alpha"): urllib.error.URLError("timed out")}),
        ]:
            with self.subTest(fake.replies or fake.raises):
                code, out = self.run_main(fake=fake, env=env)
                self.assertEqual(1, code)
                self.assertIn("::error::Alpha promotion failed", out)

    def test_missing_or_broken_credentials_fail(self):
        with mock.patch.dict(os.environ, {}, clear=False):
            os.environ.pop("PLAY_SERVICE_ACCOUNT_JSON", None)
            code, _ = self.run_main(env={"GITHUB_ACTIONS": "false"})
        self.assertEqual(1, code)
        code, _ = self.run_main(env={"PLAY_SERVICE_ACCOUNT_JSON": "{not json", "GITHUB_ACTIONS": "false"})
        self.assertEqual(1, code)

    def test_empty_or_oversized_notes_fail(self):
        self.notes.write_text("  \n", encoding="utf-8")
        self.assertEqual(1, self.run_main("--dry-run", env={"GITHUB_ACTIONS": "false"})[0])
        self.notes.write_text("x" * 501, encoding="utf-8")
        self.assertEqual(1, self.run_main("--dry-run", env={"GITHUB_ACTIONS": "false"})[0])


if __name__ == "__main__":
    unittest.main()
