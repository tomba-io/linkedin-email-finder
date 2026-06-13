// LinkedIn Email Finder — Go (stdlib only).
// Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
// Valid-only: prints a result ONLY when the email is verified `valid`.
//
//	go run main.go https://www.linkedin.com/in/alex-maccaw-ab592978
//	cat ../examples/linkedin-urls.txt | go run main.go
package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"
)

const (
	api = "https://api.tomba.io/v1/linkedin"
	ua  = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)"
)

func loadDotenv() {
	dir, err := os.Getwd()
	if err != nil {
		return
	}
	for {
		p := filepath.Join(dir, ".env")
		if data, err := os.ReadFile(p); err == nil {
			for _, raw := range strings.Split(string(data), "\n") {
				line := strings.TrimSpace(raw)
				if line == "" || strings.HasPrefix(line, "#") || !strings.Contains(line, "=") {
					continue
				}
				k, v, _ := strings.Cut(line, "=")
				k, v = strings.TrimSpace(k), strings.TrimSpace(v)
				if len(v) >= 2 && v[0] == v[len(v)-1] && (v[0] == '"' || v[0] == '\'') {
					v = v[1 : len(v)-1]
				}
				if _, ok := os.LookupEnv(k); !ok { // env wins
					os.Setenv(k, v)
				}
			}
			return
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return
		}
		dir = parent
	}
}

func mask(email string) string {
	at := strings.LastIndex(email, "@")
	if at < 0 {
		return email
	}
	local, domain := email[:at], email[at+1:]
	r := []rune(local)
	if len(r) <= 2 {
		return local + "@" + domain
	}
	return string(r[0]) + strings.Repeat("•", len(r)-2) + string(r[len(r)-1]) + "@" + domain
}

type apiResp struct {
	Data struct {
		Email        string `json:"email"`
		FirstName    string `json:"first_name"`
		LastName     string `json:"last_name"`
		FullName     string `json:"full_name"`
		Company      string `json:"company"`
		Position     string `json:"position"`
		Score        *int   `json:"score"`
		Verification struct {
			Status string `json:"status"`
		} `json:"verification"`
	} `json:"data"`
}

type result struct {
	LinkedIn string  `json:"linkedin"`
	Found    bool    `json:"found"`
	Email    *string `json:"email"`
	Name     *string `json:"name"`
	Company  *string `json:"company"`
	Position *string `json:"position"`
	Score    *int    `json:"score"`
	Status   *string `json:"status"`
}

func strPtr(s string) *string {
	if s == "" {
		return nil
	}
	return &s
}

func find(client *http.Client, profile, key, secret string) (result, error) {
	req, err := http.NewRequest("GET", api+"?url="+url.QueryEscape(profile), nil)
	if err != nil {
		return result{}, err
	}
	req.Header.Set("X-Tomba-Key", key)
	req.Header.Set("X-Tomba-Secret", secret)
	req.Header.Set("User-Agent", ua)
	req.Header.Set("Accept", "application/json")
	resp, err := client.Do(req)
	if err != nil {
		return result{}, err
	}
	defer resp.Body.Close()
	var r apiResp
	if err := json.NewDecoder(resp.Body).Decode(&r); err != nil {
		return result{}, err
	}
	d := r.Data
	name := d.FullName
	if name == "" {
		name = strings.TrimSpace(d.FirstName + " " + d.LastName)
	}
	out := result{
		LinkedIn: profile,
		Found:    d.Email != "",
		Name:     strPtr(name),
		Company:  strPtr(d.Company),
		Position: strPtr(d.Position),
		Score:    d.Score,
		Status:   strPtr(d.Verification.Status),
	}
	if d.Email != "" {
		m := mask(d.Email)
		out.Email = &m
	}
	return out, nil
}

func main() {
	loadDotenv()
	key := strings.TrimSpace(os.Getenv("TOMBA_KEY"))
	secret := strings.TrimSpace(os.Getenv("TOMBA_SECRET"))
	if key == "" || secret == "" {
		fmt.Fprintln(os.Stderr, "error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io")
		os.Exit(1)
	}
	urls := os.Args[1:]
	if len(urls) == 0 {
		stat, _ := os.Stdin.Stat()
		if (stat.Mode() & os.ModeCharDevice) == 0 {
			sc := bufio.NewScanner(os.Stdin)
			for sc.Scan() {
				if line := strings.TrimSpace(sc.Text()); line != "" {
					urls = append(urls, line)
				}
			}
		}
	}
	if len(urls) == 0 {
		fmt.Fprintln(os.Stderr, "usage: linkedin-email-finder <linkedin-url> [...]  (or pipe URLs on stdin)")
		os.Exit(1)
	}
	client := &http.Client{Timeout: 30 * time.Second}
	enc := json.NewEncoder(os.Stdout)
	enc.SetEscapeHTML(false)
	for _, u := range urls {
		r, err := find(client, u, key, secret)
		if err != nil {
			fmt.Fprintf(os.Stderr, "# error %s: %v\n", u, err)
			continue
		}
		// Valid-only: surface a result ONLY when the email is verified `valid`.
		if r.Found && r.Status != nil && *r.Status == "valid" {
			enc.Encode(r)
		} else {
			fmt.Fprintf(os.Stderr, "# no valid email for %s\n", u)
		}
	}
}
