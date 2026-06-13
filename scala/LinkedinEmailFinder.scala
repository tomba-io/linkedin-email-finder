// LinkedIn Email Finder — Scala 2.11+ (JVM, java.net HttpURLConnection; JSON read
// with targeted regex, so there are no third-party dependencies).
// Resolves the email behind a LinkedIn URL via Tomba /linkedin, then MASKS it.
// Valid-only: prints a result ONLY when the email is verified `valid`.
//
//   scalac LinkedinEmailFinder.scala && scala LinkedinEmailFinder <url>
//   cat ../examples/linkedin-urls.txt | scala LinkedinEmailFinder
import java.io.{BufferedReader, File, InputStreamReader}
import java.net.{HttpURLConnection, URL, URLEncoder}
import scala.io.Source
import scala.collection.mutable

object LinkedinEmailFinder {
  val API = "https://api.tomba.io/v1/linkedin"
  val UA = "linkedin-email-finder/0.1.0 (+https://github.com/tomba-io)"

  // Overlay for .env values (System.getenv is read-only; env wins).
  val envOverlay = mutable.HashMap[String, String]()

  // .env autoload: walk up from CWD to the nearest .env; set-if-absent.
  def loadDotenv(): Unit = {
    var dir: File = new File("").getAbsoluteFile
    while (dir != null) {
      val p = new File(dir, ".env")
      if (p.isFile) {
        val src = Source.fromFile(p, "UTF-8")
        try {
          for (raw <- src.getLines()) {
            val line = raw.trim
            if (line.nonEmpty && !line.startsWith("#") && line.contains("=")) {
              val i = line.indexOf('=')
              val k = line.substring(0, i).trim
              var v = line.substring(i + 1).trim
              if (v.length >= 2 && v.head == v.last && (v.head == '"' || v.head == '\'')) {
                v = v.substring(1, v.length - 1)
              }
              if (System.getenv(k) == null && !envOverlay.contains(k)) envOverlay(k) = v
            }
          }
        } finally src.close()
        return
      }
      dir = dir.getParentFile
    }
  }

  def env(key: String): String = {
    val v = System.getenv(key)
    (if (v != null) v else envOverlay.getOrElse(key, "")).trim
  }

  def mask(email: String): String = {
    val at = email.lastIndexOf('@')
    if (at < 0) return email
    val local = email.substring(0, at)
    val domain = email.substring(at + 1)
    if (local.length <= 2) s"$local@$domain"
    else local.head.toString + ("•" * (local.length - 2)) + local.last.toString + "@" + domain
  }

  def str(json: String, key: String): String = {
    val re = ("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").r
    re.findFirstMatchIn(json).map(_.group(1).replace("\\/", "/")).getOrElse("")
  }

  def num(json: String, key: String): String = {
    val re = ("\"" + key + "\"\\s*:\\s*(-?\\d+)").r
    re.findFirstMatchIn(json).map(_.group(1)).orNull
  }

  def jsonEscape(s: String): String = {
    val sb = new StringBuilder
    s.foreach {
      case '"'  => sb.append("\\\"")
      case '\\' => sb.append("\\\\")
      case '\n' => sb.append("\\n")
      case '\r' => sb.append("\\r")
      case '\t' => sb.append("\\t")
      case c    => sb.append(c)
    }
    sb.toString
  }

  def field(key: String, value: String): String =
    "\"" + key + "\":" + (if (value == null) "null" else "\"" + jsonEscape(value) + "\"")

  // Returns the JSON line for a valid result, or null when not verified `valid`.
  def find(url: String, key: String, secret: String): String = {
    val conn = new URL(API + "?url=" + URLEncoder.encode(url, "UTF-8"))
      .openConnection().asInstanceOf[HttpURLConnection]
    conn.setRequestMethod("GET")
    conn.setRequestProperty("X-Tomba-Key", key)
    conn.setRequestProperty("X-Tomba-Secret", secret)
    conn.setRequestProperty("User-Agent", UA)
    conn.setRequestProperty("Accept", "application/json")
    conn.setConnectTimeout(30000)
    conn.setReadTimeout(30000)
    val stream = if (conn.getResponseCode >= 400) conn.getErrorStream else conn.getInputStream
    val body = Source.fromInputStream(stream, "UTF-8").mkString
    stream.close()

    val d = body.indexOf("\"data\"")
    val data = if (d >= 0) body.substring(d) else body

    val email = str(data, "email")
    var name = str(data, "full_name")
    if (name.isEmpty) name = (str(data, "first_name") + " " + str(data, "last_name")).trim
    val company = str(data, "company")
    val position = str(data, "position")
    val score = num(data, "score")
    val status = str(data, "status")

    val found = email.nonEmpty
    // Valid-only: skip unless the email is verified `valid`.
    if (!(found && status == "valid")) return null

    val sb = new StringBuilder("{")
    sb.append(field("linkedin", url)).append(",")
    sb.append("\"found\":true,")
    sb.append(field("email", mask(email))).append(",")
    sb.append(field("name", if (name.isEmpty) null else name)).append(",")
    sb.append(field("company", if (company.isEmpty) null else company)).append(",")
    sb.append(field("position", if (position.isEmpty) null else position)).append(",")
    sb.append("\"score\":").append(if (score == null) "null" else score).append(",")
    sb.append(field("status", status))
    sb.append("}").toString
  }

  def main(args: Array[String]): Unit = {
    loadDotenv()
    val key = env("TOMBA_KEY")
    val secret = env("TOMBA_SECRET")
    if (key.isEmpty || secret.isEmpty) {
      System.err.println("error: TOMBA_KEY and TOMBA_SECRET must be set (env or .env). Get a free key at https://app.tomba.io")
      sys.exit(1)
    }
    val urls = mutable.ArrayBuffer[String](args: _*)
    if (urls.isEmpty && System.console() == null) {
      val br = new BufferedReader(new InputStreamReader(System.in, "UTF-8"))
      var line = br.readLine()
      while (line != null) {
        val t = line.trim
        if (t.nonEmpty) urls += t
        line = br.readLine()
      }
    }
    if (urls.isEmpty) {
      System.err.println("usage: scala LinkedinEmailFinder <linkedin-url> [...]  (or pipe URLs on stdin)")
      sys.exit(1)
    }
    val out = new java.io.PrintStream(System.out, true, "UTF-8")
    for (url <- urls) {
      try {
        val line = find(url, key, secret)
        if (line != null) out.println(line) else System.err.println("# no valid email for " + url)
      } catch {
        case e: Exception => System.err.println("# error " + url + ": " + e.getMessage)
      }
    }
  }
}
