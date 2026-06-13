// LinkedIn Email Finder — Rust (no crates; uses the system `curl` for HTTPS,
// so `rustc main.rs` builds with zero dependencies).
// Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
// Valid-only: prints a result ONLY when the email is verified `valid`.
//
//   rustc -O main.rs -o linkedin-email-finder
//   ./linkedin-email-finder https://www.linkedin.com/in/alex-maccaw-ab592978
//   cat ../examples/linkedin-urls.txt | ./linkedin-email-finder
use std::env;
use std::fs;
use std::io::{self, BufRead, IsTerminal, Write};
use std::process::Command;

const API: &str = "https://api.tomba.io/v1/linkedin";
const UA: &str = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)";

fn load_dotenv() {
    let mut dir = match env::current_dir() {
        Ok(d) => d,
        Err(_) => return,
    };
    loop {
        let p = dir.join(".env");
        if p.is_file() {
            if let Ok(text) = fs::read_to_string(&p) {
                for raw in text.lines() {
                    let line = raw.trim();
                    if line.is_empty() || line.starts_with('#') || !line.contains('=') {
                        continue;
                    }
                    let (k, v) = line.split_once('=').unwrap();
                    let k = k.trim();
                    let mut v = v.trim();
                    let b = v.as_bytes();
                    if v.len() >= 2 && (b[0] == b'"' || b[0] == b'\'') && b[0] == b[v.len() - 1] {
                        v = &v[1..v.len() - 1];
                    }
                    if env::var_os(k).is_none() {
                        env::set_var(k, v); // env wins
                    }
                }
            }
            return;
        }
        match dir.parent() {
            Some(parent) => dir = parent.to_path_buf(),
            None => return,
        }
    }
}

fn mask(email: &str) -> String {
    match email.rfind('@') {
        None => email.to_string(),
        Some(at) => {
            let (local, domain) = (&email[..at], &email[at + 1..]);
            let chars: Vec<char> = local.chars().collect();
            if chars.len() <= 2 {
                return format!("{}@{}", local, domain);
            }
            let mut s = String::new();
            s.push(chars[0]);
            for _ in 0..chars.len() - 2 {
                s.push('•');
            }
            s.push(chars[chars.len() - 1]);
            format!("{}@{}", s, domain)
        }
    }
}

fn extract_str(json: &str, key: &str) -> Option<String> {
    let pat = format!("\"{}\":", key);
    let start = json.find(&pat)? + pat.len();
    let rest = json[start..].trim_start();
    let rest = rest.strip_prefix('"')?;
    let mut out = String::new();
    let mut chars = rest.chars();
    while let Some(c) = chars.next() {
        match c {
            '\\' => {
                if let Some(n) = chars.next() {
                    match n {
                        'n' => out.push('\n'),
                        't' => out.push('\t'),
                        'r' => out.push('\r'),
                        other => out.push(other),
                    }
                }
            }
            '"' => return Some(out),
            other => out.push(other),
        }
    }
    None
}

fn extract_num(json: &str, key: &str) -> Option<i64> {
    let pat = format!("\"{}\":", key);
    let start = json.find(&pat)? + pat.len();
    let rest = json[start..].trim_start();
    let num: String = rest
        .chars()
        .take_while(|c| c.is_ascii_digit() || *c == '-')
        .collect();
    num.parse().ok()
}

fn json_escape(s: &str) -> String {
    let mut out = String::new();
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            other => out.push(other),
        }
    }
    out
}

fn field(key: &str, val: &Option<String>) -> String {
    match val {
        Some(v) => format!("\"{}\":\"{}\"", key, json_escape(v)),
        None => format!("\"{}\":null", key),
    }
}

fn find(url: &str, key: &str, secret: &str) -> Result<Option<String>, String> {
    let out = Command::new("curl")
        .args([
            "-sG", API,
            "--data-urlencode", &format!("url={}", url),
            "-H", &format!("X-Tomba-Key: {}", key),
            "-H", &format!("X-Tomba-Secret: {}", secret),
            "-H", &format!("User-Agent: {}", UA),
            "-H", "Accept: application/json",
            "--max-time", "30",
        ])
        .output()
        .map_err(|e| e.to_string())?;
    let body = String::from_utf8_lossy(&out.stdout);
    // Narrow to the "data" object so we never read fields out of "sources".
    let data = match body.find("\"data\"") {
        Some(i) => &body[i..],
        None => &body,
    };
    let email = extract_str(data, "email").unwrap_or_default();
    let mut name = extract_str(data, "full_name").unwrap_or_default();
    if name.is_empty() {
        let f = extract_str(data, "first_name").unwrap_or_default();
        let l = extract_str(data, "last_name").unwrap_or_default();
        name = format!("{} {}", f, l).trim().to_string();
    }
    let company = extract_str(data, "company").filter(|s| !s.is_empty());
    let position = extract_str(data, "position").filter(|s| !s.is_empty());
    let score = extract_num(data, "score");
    let status = extract_str(data, "status").filter(|s| !s.is_empty());
    let found = !email.is_empty();

    // Valid-only: surface a result ONLY when the email is verified `valid`.
    if !(found && status.as_deref() == Some("valid")) {
        return Ok(None);
    }

    let mut s = String::from("{");
    s.push_str(&field("linkedin", &Some(url.to_string())));
    s.push_str(&format!(",\"found\":{}", found));
    s.push_str(&format!(",{}", field("email", &if found { Some(mask(&email)) } else { None })));
    s.push_str(&format!(",{}", field("name", &if name.is_empty() { None } else { Some(name) })));
    s.push_str(&format!(",{}", field("company", &company)));
    s.push_str(&format!(",{}", field("position", &position)));
    s.push_str(&format!(",\"score\":{}", score.map(|n| n.to_string()).unwrap_or_else(|| "null".into())));
    s.push_str(&format!(",{}", field("status", &status)));
    s.push('}');
    Ok(Some(s))
}

fn main() {
    load_dotenv();
    let key = env::var("TOMBA_KEY").unwrap_or_default().trim().to_string();
    let secret = env::var("TOMBA_SECRET").unwrap_or_default().trim().to_string();
    if key.is_empty() || secret.is_empty() {
        eprintln!("error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io");
        std::process::exit(1);
    }
    let mut urls: Vec<String> = env::args().skip(1).collect();
    if urls.is_empty() && !io::stdin().is_terminal() {
        for line in io::stdin().lock().lines().map_while(Result::ok) {
            let t = line.trim().to_string();
            if !t.is_empty() {
                urls.push(t);
            }
        }
    }
    if urls.is_empty() {
        eprintln!("usage: linkedin-email-finder <linkedin-url> [...]  (or pipe URLs on stdin)");
        std::process::exit(1);
    }
    let stdout = io::stdout();
    let mut w = stdout.lock();
    for url in &urls {
        // Valid-only: print a result ONLY when the email is verified `valid`.
        match find(url, &key, &secret) {
            Ok(Some(line)) => {
                let _ = writeln!(w, "{}", line);
            }
            Ok(None) => {
                eprintln!("# no valid email for {}", url);
            }
            Err(e) => {
                eprintln!("# error {}: {}", url, e);
            }
        }
    }
}
