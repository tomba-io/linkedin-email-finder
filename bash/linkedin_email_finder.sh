#!/usr/bin/env bash
# LinkedIn Email Finder — Bash (curl + jq).
# Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
# Valid-only: prints a result ONLY when the email is verified `valid`.
#
#   ./linkedin_email_finder.sh https://www.linkedin.com/in/alex-maccaw-ab592978
#   cat ../examples/linkedin-urls.txt | ./linkedin_email_finder.sh
set -euo pipefail

API="https://api.tomba.io/v1/linkedin"
UA="linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)"

# .env autoload: walk up from PWD, source the nearest .env; exported vars win.
load_dotenv() {
  local d="$PWD"
  while [[ "$d" != "/" ]]; do
    if [[ -f "$d/.env" ]]; then
      set -a
      # shellcheck disable=SC1090,SC1091
      . "$d/.env"
      set +a
      return 0
    fi
    d="$(dirname "$d")"
  done
  [[ -f "/.env" ]] && { set -a; . "/.env"; set +a; }
  return 0
}

load_dotenv

if [[ -z "${TOMBA_KEY:-}" || -z "${TOMBA_SECRET:-}" ]]; then
  echo "error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io" >&2
  exit 1
fi

# jq program: mask the email (first + last char of the local part, hide the
# middle with •, keep the domain) and project the fields we report.
JQ_PROG='
  def mask($e):
    ($e | index("@")) as $at
    | if $at == null then $e
      else ($e[:$at]) as $local | ($e[($at+1):]) as $domain
        | (if ($local|length) <= 2 then $local
           else ($local[0:1]) + ("•" * (($local|length)-2)) + ($local[-1:]) end)
          + "@" + $domain
      end;
  (.data // {}) as $d
  | ($d.email // "") as $email
  | ($d.verification.status // "") as $status
  | ($d.full_name // (([$d.first_name, $d.last_name] | map(select(. != null and . != "")) | join(" ")))) as $name
  # Valid-only: emit a result ONLY when the email is verified `valid`.
  | if ($email != "" and $status == "valid") then
      {
        linkedin: $url,
        found: true,
        email: mask($email),
        name: (if ($name // "") == "" then null else $name end),
        company: (if ($d.company // "") == "" then null else $d.company end),
        position: (if ($d.position // "") == "" then null else $d.position end),
        score: $d.score,
        status: $status
      } | @json
    else empty end
'

find_one() {
  local url="$1" body out
  if ! body="$(curl -sG "$API" \
        --data-urlencode "url=$url" \
        -H "X-Tomba-Key: $TOMBA_KEY" \
        -H "X-Tomba-Secret: $TOMBA_SECRET" \
        -H "User-Agent: $UA" \
        -H "Accept: application/json" \
        --max-time 30)"; then
    echo "# error $url: curl failed" >&2
    return
  fi
  # Valid-only: jq emits a line for verified `valid` emails and nothing otherwise.
  out="$(printf '%s' "$body" | jq -r --arg url "$url" "$JQ_PROG")"
  if [[ -n "$out" ]]; then
    printf '%s\n' "$out"
  else
    echo "# no valid email for $url" >&2
  fi
}

urls=("$@")
if [[ ${#urls[@]} -eq 0 && ! -t 0 ]]; then
  while IFS= read -r line; do
    line="${line#"${line%%[![:space:]]*}"}"   # ltrim
    line="${line%"${line##*[![:space:]]}"}"     # rtrim
    [[ -n "$line" ]] && urls+=("$line")
  done
fi

if [[ ${#urls[@]} -eq 0 ]]; then
  echo "usage: linkedin_email_finder.sh <linkedin-url> [...]  (or pipe URLs on stdin)" >&2
  exit 1
fi

for url in "${urls[@]}"; do
  find_one "$url"
done
