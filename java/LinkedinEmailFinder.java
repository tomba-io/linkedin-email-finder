// LinkedIn Email Finder — Java 11+ (java.net.http; JSON read via targeted regex,
// so there are no third-party dependencies).
// Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
// Valid-only: prints a result ONLY when the email is verified `valid`.
//
//   javac LinkedinEmailFinder.java
//   java LinkedinEmailFinder https://www.linkedin.com/in/alex-maccaw-ab592978
//   cat ../examples/linkedin-urls.txt | java LinkedinEmailFinder
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LinkedinEmailFinder {
    static final String API = "https://api.tomba.io/v1/linkedin";
    static final String UA = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)";

    static void loadDotenv() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path p = dir.resolve(".env");
            if (Files.isRegularFile(p)) {
                try {
                    for (String raw : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                        String line = raw.trim();
                        if (line.isEmpty() || line.startsWith("#") || !line.contains("=")) continue;
                        int i = line.indexOf('=');
                        String k = line.substring(0, i).trim();
                        String v = line.substring(i + 1).trim();
                        if (v.length() >= 2 && v.charAt(0) == v.charAt(v.length() - 1)
                                && (v.charAt(0) == '"' || v.charAt(0) == '\'')) {
                            v = v.substring(1, v.length() - 1);
                        }
                        // env wins: env() reads System.getenv first; .env only fills gaps
                        ENV.putIfAbsent(k, v);
                    }
                } catch (Exception ignored) {
                }
                return;
            }
            dir = dir.getParent();
        }
    }

    // Overlay for .env values (System.getenv is read-only in Java).
    static final java.util.Map<String, String> ENV = new java.util.HashMap<>();

    static String env(String key) {
        String v = System.getenv(key);
        if (v == null) v = ENV.get(key);
        return v == null ? "" : v.trim();
    }

    static String mask(String email) {
        int at = email.lastIndexOf('@');
        if (at < 0) return email;
        String local = email.substring(0, at);
        String domain = email.substring(at + 1);
        int n = local.length();
        if (n <= 2) return local + "@" + domain;
        StringBuilder b = new StringBuilder().append(local.charAt(0));
        for (int i = 0; i < n - 2; i++) b.append('•');
        return b.append(local.charAt(n - 1)).append('@').append(domain).toString();
    }

    static String str(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1).replace("\\/", "/") : "";
    }

    static String num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    static String jsonEscape(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    static String field(String key, String value) {
        return "\"" + key + "\":" + (value == null ? "null" : "\"" + jsonEscape(value) + "\"");
    }

    static String find(HttpClient client, String url, String key, String secret) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(API + "?url=" + URLEncoder.encode(url, StandardCharsets.UTF_8)))
                .header("X-Tomba-Key", key)
                .header("X-Tomba-Secret", secret)
                .header("User-Agent", UA)
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(30))
                .GET().build();
        String body = client.send(req, HttpResponse.BodyHandlers.ofString()).body();
        // Narrow to the "data" object so we don't read fields out of "sources".
        int d = body.indexOf("\"data\"");
        String data = d >= 0 ? body.substring(d) : body;

        String email = str(data, "email");
        String name = str(data, "full_name");
        if (name.isEmpty()) name = (str(data, "first_name") + " " + str(data, "last_name")).trim();
        String company = str(data, "company");
        String position = str(data, "position");
        String score = num(data, "score");
        String status = str(data, "status");

        boolean found = !email.isEmpty();
        // Valid-only: return null (skipped) unless the email is verified `valid`.
        if (!(found && "valid".equals(status))) return null;
        StringBuilder b = new StringBuilder("{");
        b.append(field("linkedin", url)).append(",");
        b.append("\"found\":").append(found).append(",");
        b.append(field("email", found ? mask(email) : null)).append(",");
        b.append(field("name", name.isEmpty() ? null : name)).append(",");
        b.append(field("company", company.isEmpty() ? null : company)).append(",");
        b.append(field("position", position.isEmpty() ? null : position)).append(",");
        b.append("\"score\":").append(score == null ? "null" : score).append(",");
        b.append(field("status", status.isEmpty() ? null : status));
        return b.append("}").toString();
    }

    public static void main(String[] args) throws Exception {
        loadDotenv();
        String key = env("TOMBA_KEY");
        String secret = env("TOMBA_SECRET");
        if (key.isEmpty() || secret.isEmpty()) {
            System.err.println("error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io");
            System.exit(1);
        }
        List<String> urls = new ArrayList<>();
        for (String a : args) urls.add(a);
        if (urls.isEmpty() && System.console() == null) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim();
                    if (!line.isEmpty()) urls.add(line);
                }
            }
        }
        if (urls.isEmpty()) {
            System.err.println("usage: java LinkedinEmailFinder <linkedin-url> [...]  (or pipe URLs on stdin)");
            System.exit(1);
        }
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
        java.io.PrintStream out = new java.io.PrintStream(System.out, true, "UTF-8");
        for (String url : urls) {
            try {
                String line = find(client, url, key, secret);
                // Valid-only: surface a result ONLY when the email is verified `valid`.
                if (line != null) out.println(line);
                else System.err.println("# no valid email for " + url);
            } catch (Exception e) {
                System.err.println("# error " + url + ": " + e.getMessage());
            }
        }
    }
}
