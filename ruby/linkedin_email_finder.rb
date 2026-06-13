#!/usr/bin/env ruby
# frozen_string_literal: true

# LinkedIn Email Finder — Ruby (stdlib net/http + json).
# Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
# Valid-only: prints a result ONLY when the email is verified `valid`.
#
#   ruby linkedin_email_finder.rb https://www.linkedin.com/in/alex-maccaw-ab592978
#   cat ../examples/linkedin-urls.txt | ruby linkedin_email_finder.rb
require "json"
require "net/http"
require "uri"

API = "https://api.tomba.io/v1/linkedin"
UA  = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)"

def load_dotenv
  dir = Dir.pwd
  loop do
    path = File.join(dir, ".env")
    if File.file?(path)
      File.readlines(path, chomp: true).each do |raw|
        line = raw.strip
        next if line.empty? || line.start_with?("#") || !line.include?("=")

        key, val = line.split("=", 2)
        key = key.strip
        val = val.strip
        val = val[1..-2] if val.length >= 2 && val[0] == val[-1] && ['"', "'"].include?(val[0])
        ENV[key] ||= val # env wins
      end
      return
    end
    parent = File.dirname(dir)
    return if parent == dir

    dir = parent
  end
end

def mask(email)
  at = email.rindex("@")
  return email if at.nil?

  local = email[0...at]
  domain = email[(at + 1)..]
  return "#{local}@#{domain}" if local.length <= 2

  "#{local[0]}#{'•' * (local.length - 2)}#{local[-1]}@#{domain}"
end

def find(url, key, secret)
  uri = URI(API)
  uri.query = URI.encode_www_form(url: url)
  req = Net::HTTP::Get.new(uri)
  req["X-Tomba-Key"] = key
  req["X-Tomba-Secret"] = secret
  req["User-Agent"] = UA
  req["Accept"] = "application/json"
  resp = Net::HTTP.start(uri.hostname, uri.port, use_ssl: true, read_timeout: 30) { |h| h.request(req) }
  data = (JSON.parse(resp.body)["data"] || {})
  email = data["email"].to_s
  name = data["full_name"].to_s
  name = [data["first_name"], data["last_name"]].compact.join(" ").strip if name.empty?
  {
    linkedin: url,
    found: !email.empty?,
    email: email.empty? ? nil : mask(email),
    name: name.empty? ? nil : name,
    company: (data["company"].to_s.empty? ? nil : data["company"]),
    position: (data["position"].to_s.empty? ? nil : data["position"]),
    score: data["score"],
    status: data.dig("verification", "status")
  }
end

def main
  load_dotenv
  key = ENV["TOMBA_KEY"].to_s.strip
  secret = ENV["TOMBA_SECRET"].to_s.strip
  if key.empty? || secret.empty?
    warn "error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io"
    return 1
  end
  urls = ARGV.dup
  urls = $stdin.read.split("\n").map(&:strip).reject(&:empty?) if urls.empty? && !$stdin.tty?
  if urls.empty?
    warn "usage: ruby linkedin_email_finder.rb <linkedin-url> [...]  (or pipe URLs on stdin)"
    return 1
  end
  urls.each do |url|
    begin
      r = find(url, key, secret)
    rescue StandardError => e
      warn "# error #{url}: #{e.message}"
      next
    end
    # Valid-only: surface a result ONLY when the email is verified `valid`.
    if r[:found] && r[:status] == "valid"
      puts JSON.generate(r)
    else
      warn "# no valid email for #{url}"
    end
  end
  0
end

exit(main)
