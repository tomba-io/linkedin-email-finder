#!/usr/bin/env python3
"""LinkedIn Email Finder — Python (stdlib only, no pip install needed).

Resolves the business email behind a LinkedIn profile URL via the Tomba
/linkedin API, then MASKS it before printing (first + last char + domain).
Valid-only: prints a result ONLY when the email is verified `valid` — no
bounces, no guesses. Non-valid lookups are reported on stderr.

    python linkedin_email_finder.py https://www.linkedin.com/in/alex-maccaw-ab592978
    cat ../examples/linkedin-urls.txt | python linkedin_email_finder.py
"""
import json
import os
import sys
import urllib.parse
import urllib.request
from pathlib import Path

API = "https://api.tomba.io/v1/linkedin"
UA = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)"


def load_dotenv() -> None:
    """Walk up from CWD to the nearest .env; exported vars always win."""
    cwd = Path.cwd().resolve()
    for d in (cwd, *cwd.parents):
        p = d / ".env"
        if not p.is_file():
            continue
        for raw in p.read_text(encoding="utf-8").splitlines():
            line = raw.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, _, val = line.partition("=")
            key, val = key.strip(), val.strip()
            if len(val) >= 2 and val[0] == val[-1] and val[0] in "\"'":
                val = val[1:-1]
            os.environ.setdefault(key, val)
        return


def mask(email: str) -> str:
    """alex@clearbit.co -> a••x@clearbit.co  (keep first+last, hide the rest)."""
    if "@" not in email:
        return email
    local, _, domain = email.rpartition("@")
    if len(local) <= 2:
        return local + "@" + domain
    return local[0] + "•" * (len(local) - 2) + local[-1] + "@" + domain


def find(url: str, key: str, secret: str) -> dict:
    req = urllib.request.Request(
        API + "?" + urllib.parse.urlencode({"url": url}),
        headers={
            "X-Tomba-Key": key,
            "X-Tomba-Secret": secret,
            "User-Agent": UA,
            "Accept": "application/json",
        },
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = (json.load(resp).get("data") or {})
    email = data.get("email") or ""
    name = data.get("full_name") or " ".join(
        x for x in (data.get("first_name"), data.get("last_name")) if x
    )
    return {
        "linkedin": url,
        "found": bool(email),
        "email": mask(email) if email else None,
        "name": name or None,
        "company": data.get("company") or None,
        "position": data.get("position") or None,
        "score": data.get("score"),
        "status": (data.get("verification") or {}).get("status"),
    }


def main() -> int:
    load_dotenv()
    key = os.environ.get("TOMBA_KEY", "").strip()
    secret = os.environ.get("TOMBA_SECRET", "").strip()
    if not key or not secret:
        print(
            "error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). "
            "Get a free key at https://app.tomba.io",
            file=sys.stderr,
        )
        return 1
    urls = sys.argv[1:]
    if not urls and not sys.stdin.isatty():
        urls = [l.strip() for l in sys.stdin if l.strip()]
    if not urls:
        print(
            "usage: linkedin_email_finder.py <linkedin-url> [...]  (or pipe URLs on stdin)",
            file=sys.stderr,
        )
        return 1
    for url in urls:
        try:
            r = find(url, key, secret)
        except Exception as exc:  # noqa: BLE001 - report per-URL on stderr, keep going
            print(f"# error {url}: {exc}", file=sys.stderr)
            continue
        # Valid-only: surface a result ONLY when the email is verified `valid`.
        if r["found"] and r["status"] == "valid":
            print(json.dumps(r, ensure_ascii=False))
        else:
            print(f"# no valid email for {url}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
