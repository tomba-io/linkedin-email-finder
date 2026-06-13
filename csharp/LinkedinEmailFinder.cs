// LinkedIn Email Finder — C# (.NET / Mono). HTTP via HttpWebRequest, JSON read
// with targeted regex, so there are no third-party NuGet dependencies.
// Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
// Valid-only: prints a result ONLY when the email is verified `valid`.
//
//   dotnet run --project csharp -- https://www.linkedin.com/in/alex-maccaw-ab592978
//   # or with Mono:
//   mcs csharp/LinkedinEmailFinder.cs && mono csharp/LinkedinEmailFinder.exe <url>
//   cat examples/linkedin-urls.txt | mono csharp/LinkedinEmailFinder.exe
using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Text;
using System.Text.RegularExpressions;

class LinkedinEmailFinder
{
    const string API = "https://api.tomba.io/v1/linkedin";
    const string UA = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)";

    // Overlay for .env values (Environment vars are read-only here; env wins).
    static readonly Dictionary<string, string> EnvOverlay = new Dictionary<string, string>();

    // .env autoload: walk up from CWD to the nearest .env; set-if-absent.
    static void LoadDotenv()
    {
        var dir = new DirectoryInfo(Directory.GetCurrentDirectory());
        while (dir != null)
        {
            var p = Path.Combine(dir.FullName, ".env");
            if (File.Exists(p))
            {
                foreach (var raw in File.ReadAllLines(p))
                {
                    var line = raw.Trim();
                    if (line.Length == 0 || line[0] == '#' || !line.Contains("=")) continue;
                    int i = line.IndexOf('=');
                    var k = line.Substring(0, i).Trim();
                    var v = line.Substring(i + 1).Trim();
                    if (v.Length >= 2 && v[0] == v[v.Length - 1] && (v[0] == '"' || v[0] == '\''))
                        v = v.Substring(1, v.Length - 2);
                    if (Environment.GetEnvironmentVariable(k) == null && !EnvOverlay.ContainsKey(k))
                        EnvOverlay[k] = v; // env wins
                }
                return;
            }
            dir = dir.Parent;
        }
    }

    static string Env(string key)
    {
        var v = Environment.GetEnvironmentVariable(key);
        if (v == null) EnvOverlay.TryGetValue(key, out v);
        return (v ?? "").Trim();
    }

    static string Mask(string email)
    {
        int at = email.LastIndexOf('@');
        if (at < 0) return email;
        var local = email.Substring(0, at);
        var domain = email.Substring(at + 1);
        if (local.Length <= 2) return local + "@" + domain;
        var sb = new StringBuilder();
        sb.Append(local[0]);
        for (int i = 0; i < local.Length - 2; i++) sb.Append('•');
        sb.Append(local[local.Length - 1]).Append('@').Append(domain);
        return sb.ToString();
    }

    static string Str(string json, string key)
    {
        var m = Regex.Match(json, "\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
        return m.Success ? m.Groups[1].Value.Replace("\\/", "/") : "";
    }

    static string Num(string json, string key)
    {
        var m = Regex.Match(json, "\"" + key + "\"\\s*:\\s*(-?\\d+)");
        return m.Success ? m.Groups[1].Value : null;
    }

    static string JsonEscape(string s)
    {
        var sb = new StringBuilder();
        foreach (var c in s)
        {
            switch (c)
            {
                case '"': sb.Append("\\\""); break;
                case '\\': sb.Append("\\\\"); break;
                case '\n': sb.Append("\\n"); break;
                case '\r': sb.Append("\\r"); break;
                case '\t': sb.Append("\\t"); break;
                default: sb.Append(c); break;
            }
        }
        return sb.ToString();
    }

    static string Field(string key, string value)
    {
        return "\"" + key + "\":" + (value == null ? "null" : "\"" + JsonEscape(value) + "\"");
    }

    // Returns the JSON line for a valid result, or null when not verified `valid`.
    static string Find(string url, string key, string secret)
    {
        var req = (HttpWebRequest)WebRequest.Create(API + "?url=" + Uri.EscapeDataString(url));
        req.Headers["X-Tomba-Key"] = key;
        req.Headers["X-Tomba-Secret"] = secret;
        req.UserAgent = UA;
        req.Accept = "application/json";
        req.Timeout = 30000;
        string body;
        using (var resp = (HttpWebResponse)req.GetResponse())
        using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
            body = sr.ReadToEnd();

        int d = body.IndexOf("\"data\"", StringComparison.Ordinal);
        var data = d >= 0 ? body.Substring(d) : body;

        var email = Str(data, "email");
        var name = Str(data, "full_name");
        if (name.Length == 0) name = (Str(data, "first_name") + " " + Str(data, "last_name")).Trim();
        var company = Str(data, "company");
        var position = Str(data, "position");
        var score = Num(data, "score");
        var status = Str(data, "status");

        bool found = email.Length > 0;
        // Valid-only: skip unless the email is verified `valid`.
        if (!(found && status == "valid")) return null;

        var sb = new StringBuilder("{");
        sb.Append(Field("linkedin", url)).Append(",");
        sb.Append("\"found\":true,");
        sb.Append(Field("email", Mask(email))).Append(",");
        sb.Append(Field("name", name.Length == 0 ? null : name)).Append(",");
        sb.Append(Field("company", company.Length == 0 ? null : company)).Append(",");
        sb.Append(Field("position", position.Length == 0 ? null : position)).Append(",");
        sb.Append("\"score\":").Append(score == null ? "null" : score).Append(",");
        sb.Append(Field("status", status));
        return sb.Append("}").ToString();
    }

    static int Main(string[] args)
    {
        try { Console.OutputEncoding = new UTF8Encoding(false); } catch { /* redirected */ }
        LoadDotenv();
        var key = Env("TOMBA_KEY");
        var secret = Env("TOMBA_SECRET");
        if (key.Length == 0 || secret.Length == 0)
        {
            Console.Error.WriteLine("error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io");
            return 1;
        }
        var urls = new List<string>(args);
        if (urls.Count == 0 && Console.IsInputRedirected)
        {
            string line;
            while ((line = Console.In.ReadLine()) != null)
            {
                line = line.Trim();
                if (line.Length > 0) urls.Add(line);
            }
        }
        if (urls.Count == 0)
        {
            Console.Error.WriteLine("usage: LinkedinEmailFinder <linkedin-url> [...]  (or pipe URLs on stdin)");
            return 1;
        }
        foreach (var url in urls)
        {
            try
            {
                var lineOut = Find(url, key, secret);
                if (lineOut != null) Console.Out.WriteLine(lineOut);
                else Console.Error.WriteLine("# no valid email for " + url);
            }
            catch (Exception e)
            {
                Console.Error.WriteLine("# error " + url + ": " + e.Message);
            }
        }
        return 0;
    }
}
