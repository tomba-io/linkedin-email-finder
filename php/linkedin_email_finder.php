<?php
// LinkedIn Email Finder — PHP (ext-curl + ext-json, both standard).
// Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
// Valid-only: prints a result ONLY when the email is verified `valid`.
//
//   php linkedin_email_finder.php https://www.linkedin.com/in/alex-maccaw-ab592978
//   cat ../examples/linkedin-urls.txt | php linkedin_email_finder.php
declare(strict_types=1);

const API = 'https://api.tomba.io/v1/linkedin';
const UA  = 'linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)';

function load_dotenv(): void
{
    $dir = getcwd();
    while ($dir !== '' && $dir !== false) {
        $p = $dir . DIRECTORY_SEPARATOR . '.env';
        if (is_file($p)) {
            foreach (file($p, FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES) as $raw) {
                $line = trim($raw);
                if ($line === '' || $line[0] === '#' || !str_contains($line, '=')) {
                    continue;
                }
                [$k, $v] = explode('=', $line, 2);
                $k = trim($k);
                $v = trim($v);
                if (strlen($v) >= 2 && $v[0] === $v[strlen($v) - 1] && ($v[0] === '"' || $v[0] === "'")) {
                    $v = substr($v, 1, -1);
                }
                if (getenv($k) === false) {
                    putenv("$k=$v"); // env wins
                }
            }
            return;
        }
        $parent = dirname($dir);
        if ($parent === $dir) {
            return;
        }
        $dir = $parent;
    }
}

function mask(string $email): string
{
    $at = strrpos($email, '@');
    if ($at === false) {
        return $email;
    }
    $local = substr($email, 0, $at);
    $domain = substr($email, $at + 1);
    $n = mb_strlen($local);
    if ($n <= 2) {
        return $local . '@' . $domain;
    }
    return mb_substr($local, 0, 1) . str_repeat('•', $n - 2) . mb_substr($local, -1) . '@' . $domain;
}

function find(string $url, string $key, string $secret): array
{
    $ch = curl_init(API . '?url=' . rawurlencode($url));
    curl_setopt_array($ch, [
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_TIMEOUT        => 30,
        CURLOPT_HTTPHEADER     => [
            "X-Tomba-Key: $key",
            "X-Tomba-Secret: $secret",
            'User-Agent: ' . UA,
            'Accept: application/json',
        ],
    ]);
    $body = curl_exec($ch);
    if ($body === false) {
        throw new RuntimeException(curl_error($ch));
    }
    curl_close($ch);
    $data = (json_decode($body, true)['data'] ?? []);
    $email = $data['email'] ?? '';
    $name = $data['full_name'] ?? trim(($data['first_name'] ?? '') . ' ' . ($data['last_name'] ?? ''));
    return [
        'linkedin' => $url,
        'found'    => $email !== '',
        'email'    => $email !== '' ? mask($email) : null,
        'name'     => $name !== '' ? $name : null,
        'company'  => ($data['company'] ?? '') !== '' ? $data['company'] : null,
        'position' => ($data['position'] ?? '') !== '' ? $data['position'] : null,
        'score'    => $data['score'] ?? null,
        'status'   => $data['verification']['status'] ?? null,
    ];
}

function main(array $argv): int
{
    load_dotenv();
    $key = trim((string) getenv('TOMBA_KEY'));
    $secret = trim((string) getenv('TOMBA_SECRET'));
    if ($key === '' || $secret === '') {
        fwrite(STDERR, "error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io\n");
        return 1;
    }
    $urls = array_slice($argv, 1);
    if (count($urls) === 0 && !stream_isatty(STDIN)) {
        while (($line = fgets(STDIN)) !== false) {
            $line = trim($line);
            if ($line !== '') {
                $urls[] = $line;
            }
        }
    }
    if (count($urls) === 0) {
        fwrite(STDERR, "usage: php linkedin_email_finder.php <linkedin-url> [...]  (or pipe URLs on stdin)\n");
        return 1;
    }
    foreach ($urls as $url) {
        try {
            $r = find($url, $key, $secret);
        } catch (Throwable $e) {
            fwrite(STDERR, "# error $url: " . $e->getMessage() . "\n");
            continue;
        }
        // Valid-only: surface a result ONLY when the email is verified `valid`.
        if ($r['found'] && ($r['status'] ?? '') === 'valid') {
            echo json_encode($r, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES) . "\n";
        } else {
            fwrite(STDERR, "# no valid email for $url\n");
        }
    }
    return 0;
}

exit(main($argv));
