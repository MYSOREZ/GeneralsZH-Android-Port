#!/usr/bin/env python3
"""Verify the Generals Online OAuth device flow with a registered public client.

Run with the Android client ID and scopes supplied by the service operator.
Complete sign-in on the official site. The test only checks whether OAuth
issues an access token. It keeps the token in memory and never prints it.
"""

import argparse
import json
import re
import subprocess
import sys
import time
from urllib.parse import urlencode, urlsplit

LOGIN_HOST = "login.generals.online"
DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"


def post(path, fields):
    result = subprocess.run(
        [
            "curl", "-q", "--silent", "--show-error", "--max-time", "12",
            "--max-filesize", "65536", "--write-out", "\n%{http_code}",
            "--header", "Content-Type: application/x-www-form-urlencoded",
            "--data-binary", "@-", f"https://{LOGIN_HOST}{path}",
        ],
        input=urlencode(fields), capture_output=True, text=True, check=False,
    )
    if result.returncode:
        raise RuntimeError(f"Network request failed (curl exit {result.returncode})")
    payload, _, status_text = result.stdout.rpartition("\n")
    status = int(status_text)
    if status == 429:
        return status, {"error": "slow_down"}
    try:
        body = json.loads(payload)
    except ValueError:
        raise RuntimeError(f"{path} returned HTTP {status} without a JSON response") from None
    if not isinstance(body, dict):
        raise RuntimeError(f"{path} returned an unexpected response")
    return status, body


def error_summary(path, status, body):
    error = body.get("error")
    if isinstance(error, str) and re.fullmatch(r"[a-z_]{1,48}", error):
        return f"{path} returned HTTP {status} ({error})"
    return f"{path} returned HTTP {status}"


def positive_seconds(body, key, default=None):
    value = body.get(key, default)
    if type(value) is not int or value < 1:
        raise RuntimeError(f"Invalid {key} in the device response")
    return value


def run(client_id, scopes):
    start_fields = {"client_id": client_id}
    if scopes:
        start_fields["scope"] = scopes
    status, device = post("/oauth/device", start_fields)
    if not 200 <= status < 300:
        raise RuntimeError(error_summary("/oauth/device", status, device))

    uri = device.get("verification_uri")
    user_code = device.get("user_code")
    device_code = device.get("device_code")
    if not all(isinstance(value, str) and value for value in (uri, user_code, device_code)):
        raise RuntimeError("The device response is missing the verification URL or a code")
    parsed = urlsplit(uri)
    if parsed.scheme != "https" or parsed.netloc != LOGIN_HOST or not uri.isascii() or not uri.isprintable():
        raise RuntimeError("Unexpected verification URL")
    if len(user_code) > 64 or not user_code.isprintable():
        raise RuntimeError("Invalid user code")

    interval = positive_seconds(device, "interval", 5)
    deadline = time.monotonic() + positive_seconds(device, "expires_in")
    print(f"Open {uri} and enter {user_code}.", flush=True)

    token_fields = {"client_id": client_id, "grant_type": DEVICE_GRANT, "device_code": device_code}
    while time.monotonic() + interval < deadline:
        time.sleep(interval)
        status, token = post("/oauth/token", token_fields)
        if 200 <= status < 300 and isinstance(token.get("access_token"), str) and token["access_token"]:
            print("Generals Online issued an OAuth access token.")
            return
        if status == 429 or token.get("error") == "slow_down":
            interval += 5
        elif token.get("error") != "authorization_pending":
            raise RuntimeError(error_summary("/oauth/token", status, token))
    raise RuntimeError("The device code expired before sign-in completed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-id", required=True, help="registered public Android client ID")
    parser.add_argument("--scopes", help="space-separated OAuth scopes approved for this client")
    args = parser.parse_args()
    try:
        run(args.client_id, args.scopes)
    except KeyboardInterrupt:
        print("Sign-in check cancelled.", file=sys.stderr)
        return 130
    except (OSError, RuntimeError, ValueError) as exc:
        print(exc, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
