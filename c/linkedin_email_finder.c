/* LinkedIn Email Finder — C (C99). Uses the system `curl` for HTTPS, so it
 * builds with no external libraries.
 * Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
 * Valid-only: prints a result ONLY when the email is verified `valid`.
 *
 *   cc -O2 -o linkedin-email-finder linkedin_email_finder.c
 *   ./linkedin-email-finder https://www.linkedin.com/in/alex-maccaw-ab592978
 *   cat ../examples/linkedin-urls.txt | ./linkedin-email-finder
 */
#define _POSIX_C_SOURCE 200809L
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define API "https://api.tomba.io/v1/linkedin"
#define UA  "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)"

/* ---- .env autoload: walk up from CWD, set-if-absent (env wins) ---- */
static void parse_env_file(const char *path) {
    FILE *f = fopen(path, "r");
    if (!f) return;
    char line[4096];
    while (fgets(line, sizeof line, f)) {
        char *s = line;
        while (*s == ' ' || *s == '\t') s++;
        size_t len = strlen(s);
        while (len && (s[len-1] == '\n' || s[len-1] == '\r' || s[len-1] == ' ' || s[len-1] == '\t')) s[--len] = 0;
        if (*s == 0 || *s == '#') continue;
        char *eq = strchr(s, '=');
        if (!eq) continue;
        *eq = 0;
        char *key = s, *val = eq + 1;
        while (*key == ' ') key++;
        char *ke = key + strlen(key); while (ke > key && (ke[-1]==' '||ke[-1]=='\t')) *--ke = 0;
        while (*val == ' ') val++;
        char *ve = val + strlen(val); while (ve > val && (ve[-1]==' '||ve[-1]=='\t')) *--ve = 0;
        size_t vl = strlen(val);
        if (vl >= 2 && (val[0]=='"'||val[0]=='\'') && val[vl-1]==val[0]) { val[vl-1]=0; val++; }
        setenv(key, val, 0); /* 0 = do not overwrite: env wins */
    }
    fclose(f);
}

static void load_dotenv(void) {
    char dir[8192];
    if (!getcwd(dir, sizeof dir)) return;
    for (;;) {
        char path[8200];
        snprintf(path, sizeof path, "%s/.env", dir);
        FILE *probe = fopen(path, "r");
        if (probe) { fclose(probe); parse_env_file(path); return; }
        char *slash = strrchr(dir, '/');
        if (!slash) return;
        if (slash == dir) { dir[1] = 0; }      /* root "/" */
        else *slash = 0;
        if (strcmp(dir, "/") == 0) {            /* check root once then stop */
            snprintf(path, sizeof path, "/.env");
            FILE *p2 = fopen(path, "r");
            if (p2) { fclose(p2); parse_env_file(path); }
            return;
        }
    }
}

/* ---- email masking: keep first+last of local part, hide the middle ---- */
static void mask(const char *email, char *out, size_t outsz) {
    const char *at = strrchr(email, '@');
    if (!at) { snprintf(out, outsz, "%s", email); return; }
    size_t local_len = (size_t)(at - email);
    if (local_len <= 2) { snprintf(out, outsz, "%s", email); return; }
    size_t pos = 0;
    out[pos++] = email[0];
    for (size_t i = 0; i + 2 < local_len && pos + 3 < outsz; i++) {
        /* UTF-8 bullet U+2022 */
        out[pos++] = (char)0xE2; out[pos++] = (char)0x80; out[pos++] = (char)0xA2;
    }
    if (pos < outsz - 1) out[pos++] = email[local_len - 1];
    snprintf(out + pos, outsz - pos, "%s", at); /* "@domain" */
}

/* ---- minimal JSON helpers (extraction + escaped output) ---- */
static int extract_str(const char *json, const char *key, char *out, size_t outsz) {
    char pat[128];
    snprintf(pat, sizeof pat, "\"%s\":", key);
    const char *p = strstr(json, pat);
    if (!p) return 0;
    p += strlen(pat);
    while (*p == ' ') p++;
    if (*p != '"') return 0;
    p++;
    size_t i = 0;
    while (*p && *p != '"' && i + 1 < outsz) {
        if (*p == '\\' && p[1]) {
            p++;
            char c = *p++;
            if (c == 'n') out[i++] = '\n';
            else if (c == 't') out[i++] = '\t';
            else if (c == 'r') out[i++] = '\r';
            else out[i++] = c;   /* \/  \"  \\  -> literal char */
            continue;
        }
        out[i++] = *p++;
    }
    out[i] = 0;
    return 1;
}

static int extract_num(const char *json, const char *key, long *out) {
    char pat[128];
    snprintf(pat, sizeof pat, "\"%s\":", key);
    const char *p = strstr(json, pat);
    if (!p) return 0;
    p += strlen(pat);
    while (*p == ' ') p++;
    if (*p != '-' && (*p < '0' || *p > '9')) return 0;
    *out = strtol(p, NULL, 10);
    return 1;
}

static void print_escaped(const char *s) {
    for (; *s; s++) {
        switch (*s) {
            case '"':  fputs("\\\"", stdout); break;
            case '\\': fputs("\\\\", stdout); break;
            case '\n': fputs("\\n", stdout); break;
            case '\r': fputs("\\r", stdout); break;
            case '\t': fputs("\\t", stdout); break;
            default:   fputc(*s, stdout);
        }
    }
}

static void field_str(const char *key, const char *val, int have) {
    printf("\"%s\":", key);
    if (!have || !val || !*val) { fputs("null", stdout); return; }
    fputc('"', stdout); print_escaped(val); fputc('"', stdout);
}

/* shell-single-quote a value for the curl command line */
static void shq(const char *in, char *out, size_t outsz) {
    size_t i = 0;
    if (i < outsz) out[i++] = '\'';
    for (; *in && i + 4 < outsz; in++) {
        if (*in == '\'') { out[i++]='\''; out[i++]='\\'; out[i++]='\''; out[i++]='\''; }
        else out[i++] = *in;
    }
    if (i < outsz) out[i++] = '\'';
    out[i] = 0;
}

static char *http_get(const char *url, const char *key, const char *secret) {
    char urlarg[2200], qkey[1100], qsec[1100], hdr[1200];
    /* build full "Header: value" strings, then shell-quote each as one arg */
    snprintf(hdr, sizeof hdr, "url=%s", url);                 shq(hdr, urlarg, sizeof urlarg);
    snprintf(hdr, sizeof hdr, "X-Tomba-Key: %s", key);        shq(hdr, qkey, sizeof qkey);
    snprintf(hdr, sizeof hdr, "X-Tomba-Secret: %s", secret);  shq(hdr, qsec, sizeof qsec);
    char cmd[8192];
    snprintf(cmd, sizeof cmd,
        "curl -sG '%s' --data-urlencode %s -H %s -H %s "
        "-H 'User-Agent: %s' -H 'Accept: application/json' --max-time 30",
        API, urlarg, qkey, qsec, UA);
    FILE *fp = popen(cmd, "r");
    if (!fp) return NULL;
    size_t cap = 65536, len = 0;
    char *buf = malloc(cap);
    if (!buf) { pclose(fp); return NULL; }
    size_t n;
    while ((n = fread(buf + len, 1, cap - len - 1, fp)) > 0) {
        len += n;
        if (len + 1 >= cap) { cap *= 2; char *nb = realloc(buf, cap); if (!nb) break; buf = nb; }
    }
    buf[len] = 0;
    pclose(fp);
    return buf;
}

static void find(const char *url, const char *key, const char *secret) {
    char *body = http_get(url, key, secret);
    if (!body) {
        fprintf(stderr, "# error %s: curl failed\n", url);
        return;
    }
    const char *data = strstr(body, "\"data\"");
    if (!data) data = body;

    char email[512] = "", full[512] = "", first[256] = "", last[256] = "";
    char company[512] = "", position[512] = "", status[128] = "";
    long score = 0; int have_score = extract_num(data, "score", &score);
    extract_str(data, "email", email, sizeof email);
    extract_str(data, "full_name", full, sizeof full);
    extract_str(data, "company", company, sizeof company);
    extract_str(data, "position", position, sizeof position);
    extract_str(data, "status", status, sizeof status);
    char name[600];
    if (*full) snprintf(name, sizeof name, "%s", full);
    else { extract_str(data, "first_name", first, sizeof first); extract_str(data, "last_name", last, sizeof last);
           snprintf(name, sizeof name, "%s%s%s", first, (*first && *last) ? " " : "", last); }

    int found = email[0] != 0;
    /* Valid-only: surface a result ONLY when the email is verified `valid`. */
    if (!(found && strcmp(status, "valid") == 0)) {
        fprintf(stderr, "# no valid email for %s\n", url);
        free(body);
        return;
    }
    char masked[600] = "";
    if (found) mask(email, masked, sizeof masked);

    printf("{");
    field_str("linkedin", url, 1);
    printf(",\"found\":%s", found ? "true" : "false");
    printf(","); field_str("email", masked, found);
    printf(","); field_str("name", name, name[0] != 0);
    printf(","); field_str("company", company, company[0] != 0);
    printf(","); field_str("position", position, position[0] != 0);
    printf(",\"score\":"); if (have_score) printf("%ld", score); else fputs("null", stdout);
    printf(","); field_str("status", status, status[0] != 0);
    printf("}\n");
    free(body);
}

int main(int argc, char **argv) {
    load_dotenv();
    const char *key = getenv("TOMBA_KEY");
    const char *secret = getenv("TOMBA_SECRET");
    if (!key || !*key || !secret || !*secret) {
        fprintf(stderr, "error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io\n");
        return 1;
    }
    if (argc > 1) {
        for (int i = 1; i < argc; i++) find(argv[i], key, secret);
    } else if (!isatty(0)) {
        char line[4096];
        while (fgets(line, sizeof line, stdin)) {
            size_t len = strlen(line);
            while (len && (line[len-1] == '\n' || line[len-1] == '\r' || line[len-1] == ' ')) line[--len] = 0;
            if (len) find(line, key, secret);
        }
    } else {
        fprintf(stderr, "usage: linkedin-email-finder <linkedin-url> [...]  (or pipe URLs on stdin)\n");
        return 1;
    }
    return 0;
}
