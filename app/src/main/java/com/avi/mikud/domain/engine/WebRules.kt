package com.avi.mikud.domain.engine

/**
 * Website rule syntax (one rule per entry):
 *  - `example.com`          domain and all its sub-domains
 *  - `*.example.com`        same as above
 *  - `m.example.com`        only that sub-domain (and its sub-domains)
 *  - `example.com/path`     URLs on that domain whose path starts with /path
 *  - `keyword:casino`       any URL containing the word
 *  - `https://...`          scheme is ignored
 *
 * Note: matching works on the address text that the browser shows. Paths can only be matched in
 * browsers where the address bar is readable – a DNS/VPN filter could only see the domain.
 */
object WebRules {

    data class ParsedUrl(val host: String, val path: String, val full: String)

    fun parse(raw: String): ParsedUrl? {
        var s = raw.trim().lowercase()
        if (s.isEmpty() || s.contains(' ')) return null
        s = s.removePrefix("view-source:")
        val schemeIdx = s.indexOf("://")
        if (schemeIdx in 1..10) s = s.substring(schemeIdx + 3)
        if (s.startsWith("www.")) s = s.removePrefix("www.")
        val slash = s.indexOfAny(charArrayOf('/', '?', '#'))
        var host = if (slash >= 0) s.substring(0, slash) else s
        val path = if (slash >= 0) s.substring(slash) else "/"
        host = host.substringAfter('@').substringBefore(':')
        if (!host.contains('.') && host != "localhost") return null
        return ParsedUrl(host, path, s)
    }

    fun normalizeRule(rule: String): String {
        val r = rule.trim().lowercase()
        if (r.startsWith("keyword:")) return r
        return r.removePrefix("*.").let { x ->
            val i = x.indexOf("://"); if (i in 1..10) x.substring(i + 3) else x
        }.removePrefix("www.").trimEnd('/')
    }

    fun matches(rule: String, url: ParsedUrl): Boolean {
        val r = normalizeRule(rule)
        if (r.isEmpty()) return false
        if (r.startsWith("keyword:")) {
            val k = r.removePrefix("keyword:").trim()
            return k.isNotEmpty() && url.full.contains(k)
        }
        val slash = r.indexOf('/')
        val ruleHost = if (slash >= 0) r.substring(0, slash) else r
        val rulePath = if (slash >= 0) r.substring(slash) else null
        val hostOk = url.host == ruleHost || url.host.endsWith(".$ruleHost")
        if (!hostOk) return false
        return rulePath == null || url.path.startsWith(rulePath)
    }

    fun firstMatch(rules: Collection<String>, url: ParsedUrl): String? = rules.firstOrNull { matches(it, url) }
}
