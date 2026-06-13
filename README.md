# LinkedIn Email Finder — one API, fifteen languages

> A copy-paste LinkedIn email finder in 15 programming languages that turns any LinkedIn profile URL into the verified business email behind it — returning only valid, deliverable emails (no bounces) via the [Tomba](https://tomba.io) /linkedin API.

It's the same tiny program written fifteen ways, each calling one API and
**masking** the address by default so nothing leaks into a log or screenshot.

![hero](docs/hero.png)

## What it does

Paste a LinkedIn profile URL → get the person's real work email back, already
**verified as deliverable**. The same ~120-line program is implemented in
Python, JavaScript, TypeScript, Go, PHP, Ruby, Java, Rust, Perl, C, C++, Bash,
**C#, Kotlin, and Scala** — pick the one that matches your stack and paste it in.

```bash
$ python python/linkedin_email_finder.py https://www.linkedin.com/in/satyanadella
{"linkedin": "...satyanadella", "found": true, "email": "s••••••a@microsoft.com",
 "name": "Satya Nadella", "company": "Microsoft", "position": "ceo",
 "score": 100, "status": "valid"}
```

## Why this one is cheaper and better

A LinkedIn-to-email lookup is only useful if the address actually delivers.
Most finders hand you "best guesses" and bill you for every one — including the
bounces. This tool is built around the opposite default:

- **Only valid emails come back.** Every implementation calls Tomba's verifier
  and prints a result **only when `status == "valid"`**. Catch-alls, unknowns,
  and dead addresses are dropped (reported on stderr, never on stdout). Your
  output is a clean list of deliverable contacts — no bounce list to clean up.
- **Verification is included, not an upsell.** The `score` (0–100 confidence)
  and SMTP `status` ship in the same call. You don't pay twice.
- **A real free tier.** Grab a key at **[app.tomba.io](https://app.tomba.io)** —
  50 finds + 50 verifications/month, **no credit card**. Paid plans are priced
  per lookup with no seat minimums, so a small team isn't subsidising an
  enterprise contract.
- **No lock-in.** It's one documented GET request (see below). Fifteen
  copy-paste files, MIT-licensed, zero SDK to vendor.

> **Bottom line:** you only ever see emails you can actually send to.

## Quickstart

```bash
git clone https://github.com/tomba-io/linkedin-email-finder.git
cd linkedin-email-finder
cp .env.example .env      # paste your Tomba key + secret
```

Every implementation **walks up from the current directory to find that `.env`**,
so it works whether you run it from the repo root or from inside a language
folder. Already have `TOMBA_KEY` exported? That always wins; `.env` never
overrides it.

## Find emails in your language

Each folder is self-contained — no `npm install`, no `pip install`, no `cargo
add`. Pick yours:

| Language | HTTP via | Run it |
|----------|----------|--------|
| **Python** | stdlib `urllib` | `python python/linkedin_email_finder.py <url>` |
| **JavaScript (Node)** | built-in `fetch` | `node node/index.js <url>` |
| **TypeScript** | built-in `fetch` | `bun typescript/index.ts <url>` |
| **Go** | `net/http` | `cd go && go run main.go <url>` |
| **PHP** | `ext-curl` | `php php/linkedin_email_finder.php <url>` |
| **Ruby** | `net/http` | `ruby ruby/linkedin_email_finder.rb <url>` |
| **Java** | `java.net.http` | `cd java && javac LinkedinEmailFinder.java && java LinkedinEmailFinder <url>` |
| **C#** | `HttpWebRequest` | `dotnet run --project csharp -- <url>` (or `mcs` + `mono`) |
| **Kotlin** | `java.net.http` | `cd kotlin && kotlinc LinkedinEmailFinder.kt -include-runtime -d lef.jar && java -jar lef.jar <url>` |
| **Scala** | `HttpURLConnection` | `cd scala && scalac LinkedinEmailFinder.scala && scala LinkedinEmailFinder <url>` |
| **Rust** | system `curl` | `cd rust && rustc -O main.rs -o lef && ./lef <url>` |
| **Perl** | core `HTTP::Tiny` | `perl perl/linkedin_email_finder.pl <url>` |
| **C** | system `curl` | `cd c && cc -O2 -o lef linkedin_email_finder.c && ./lef <url>` |
| **C++** | system `curl` | `cd cpp && c++ -std=c++17 -O2 -o lef linkedin_email_finder.cpp && ./lef <url>` |
| **Bash** | `curl` + `jq` | `bash/linkedin_email_finder.sh <url>` |

Every version also reads URLs from **stdin**, one per line — pipe a list and get
back only the deliverable ones:

```bash
cat examples/linkedin-urls.txt | python python/linkedin_email_finder.py
cat examples/linkedin-urls.txt | node node/index.js
```

> **Note on Rust, C and C++:** there's no batteries-included HTTPS client in
> their standard libraries, so those three shell out to the system `curl` — no
> third-party packages to install. Everything else (Python, Node, TypeScript,
> Go, PHP, Ruby, Java, C#, Kotlin, Scala, Perl) uses its built-in HTTP client.

## Valid-only by default

Every language applies the same rule before it prints anything:

```
email found  AND  verification status == "valid"   →  print the JSON result
anything else (catch-all, unknown, no match, error) →  skip stdout, note on stderr
```

So `stdout` is always a clean stream of deliverable, masked emails — safe to pipe
straight into `> leads.jsonl`. The skipped lookups (and any network errors) are
reported as `# ...` lines on `stderr`, so a batch run tells you what it dropped
without polluting your results.

## Why the email is masked

A finder's output ends up in places you don't expect: CI logs, a shared
terminal, a tweeted screenshot, a `> results.txt` someone commits by accident.
An unmasked list of real addresses is exactly the kind of thing that gets you a
GDPR complaint or a spam-trap hit.

Masking keeps the tool **useful and demoable** — you can see that a match exists,
how confident it is (`score`), and that it's deliverable (`status: valid`) —
without turning every run into a pile of harvestable addresses. It happens
**before anything is printed**, in every language, so there's no "debug mode"
that quietly leaks the full address.

```
alex@clearbit.co      ->  a••x@clearbit.co
satya@microsoft.com   ->  s••••••a@microsoft.com   (first + last char + domain kept)
```

Need the raw address for a legitimate, consented workflow? You own the code — the
unmasked value is right there in `data.email` before the `mask()` call.

## The one API call, raw

Strip away the language and this is all that happens:

```bash
curl -sG 'https://api.tomba.io/v1/linkedin' \
     --data-urlencode 'url=https://www.linkedin.com/in/alex-maccaw-ab592978' \
     -H "X-Tomba-Key: $TOMBA_KEY" \
     -H "X-Tomba-Secret: $TOMBA_SECRET" | jq .
```

The response carries the email, name, company, position, a 0–100 confidence
`score`, and a `verification.status`. We surface the useful subset, drop anything
that isn't `valid`, and mask the address.

## Output fields

| Field | Description |
|-------|-------------|
| `linkedin` | the profile URL you asked about |
| `found` | always `true` on stdout (non-valid lookups are skipped) |
| `email` | the **masked**, verified-valid address |
| `name` | full name behind the profile |
| `company` | company name |
| `position` | role / title |
| `score` | 0–100 confidence the email is correct |
| `status` | verification result — always `valid` on stdout |

See [`sample_output.json`](./sample_output.json) for real (masked) results.

## FAQ

**Why do I get fewer lines back than URLs I sent in?**
By design — this is a valid-only finder. A URL that resolves to a catch-all,
unknown, or undeliverable address is skipped on stdout and noted on stderr. Every
line you get is a deliverable email.

**Is the masking reversible?**
No. The middle characters are replaced with `•` and thrown away. The unmasked
address only ever exists in memory, before printing.

**Which languages need something installed?**
Each just needs its own runtime/compiler plus `curl` already on your system
(used directly by Bash/C/C++/Rust). Bash also needs `jq`. No package managers.

**Does it work for `linkedin.com/company/...` pages?**
The `/linkedin` endpoint targets *people* profiles (`/in/...`). Company pages
won't resolve a personal email.

**Can I get more than one result per profile?**
The endpoint returns the single best match. For bulk domain-wide discovery, see
Tomba's `/domain-search`.

## License

MIT — see [LICENSE](./LICENSE). Use it for consented, lawful outreach and
research. Not affiliated with LinkedIn.
