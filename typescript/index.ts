#!/usr/bin/env bun
// LinkedIn Email Finder — TypeScript (run with `bun index.ts`, zero deps).
// Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
// Valid-only: prints a result ONLY when the email is verified `valid`.
//
//   bun index.ts https://www.linkedin.com/in/alex-maccaw-ab592978
//   cat ../examples/linkedin-urls.txt | bun index.ts
import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";

const API = "https://api.tomba.io/v1/linkedin";
const UA = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)";

interface Result {
  linkedin: string;
  found: boolean;
  email: string | null;
  name: string | null;
  company: string | null;
  position: string | null;
  score: number | null;
  status: string | null;
}

function loadDotenv(): void {
  let dir = process.cwd();
  for (;;) {
    const p = join(dir, ".env");
    if (existsSync(p)) {
      for (const raw of readFileSync(p, "utf8").split("\n")) {
        const line = raw.trim();
        if (!line || line.startsWith("#") || !line.includes("=")) continue;
        const i = line.indexOf("=");
        const key = line.slice(0, i).trim();
        let val = line.slice(i + 1).trim();
        if (val.length >= 2 && val[0] === val[val.length - 1] && (val[0] === '"' || val[0] === "'")) {
          val = val.slice(1, -1);
        }
        if (process.env[key] === undefined) process.env[key] = val; // env wins
      }
      return;
    }
    const parent = dirname(dir);
    if (parent === dir) return;
    dir = parent;
  }
}

function mask(email: string): string {
  const at = email.lastIndexOf("@");
  if (at < 0) return email;
  const local = email.slice(0, at);
  const domain = email.slice(at + 1);
  if (local.length <= 2) return `${local}@${domain}`;
  return `${local[0]}${"•".repeat(local.length - 2)}${local[local.length - 1]}@${domain}`;
}

async function find(url: string, key: string, secret: string): Promise<Result> {
  const resp = await fetch(`${API}?url=${encodeURIComponent(url)}`, {
    headers: { "X-Tomba-Key": key, "X-Tomba-Secret": secret, "User-Agent": UA, Accept: "application/json" },
  });
  const data = ((await resp.json()) as { data?: Record<string, any> }).data ?? {};
  const email: string = data.email || "";
  const name: string = data.full_name || [data.first_name, data.last_name].filter(Boolean).join(" ");
  return {
    linkedin: url,
    found: Boolean(email),
    email: email ? mask(email) : null,
    name: name || null,
    company: data.company || null,
    position: data.position || null,
    score: data.score ?? null,
    status: data.verification?.status ?? null,
  };
}

async function main(): Promise<number> {
  loadDotenv();
  const key = (process.env.TOMBA_KEY || "").trim();
  const secret = (process.env.TOMBA_SECRET || "").trim();
  if (!key || !secret) {
    console.error("error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io");
    return 1;
  }
  let urls = process.argv.slice(2);
  if (urls.length === 0 && !process.stdin.isTTY) {
    urls = readFileSync(0, "utf8").split("\n").map((s) => s.trim()).filter(Boolean);
  }
  if (urls.length === 0) {
    console.error("usage: bun index.ts <linkedin-url> [...]  (or pipe URLs on stdin)");
    return 1;
  }
  for (const url of urls) {
    let r: Result;
    try {
      r = await find(url, key, secret);
    } catch (e) {
      console.error(`# error ${url}: ${String(e)}`);
      continue;
    }
    // Valid-only: surface a result ONLY when the email is verified `valid`.
    if (r.found && r.status === "valid") console.log(JSON.stringify(r));
    else console.error(`# no valid email for ${url}`);
  }
  return 0;
}

process.exit(await main());
