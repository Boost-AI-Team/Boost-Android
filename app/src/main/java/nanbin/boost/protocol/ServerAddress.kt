package nanbin.boost.protocol

/** Host + port + scheme used for one paired computer. */
data class ServerAddress(
    val scheme: String,
    val host: String,
    val port: Int,
) {
    val authority: String
        get() {
            val shownHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            return "$shownHost:$port"
        }

    val baseUrl: String
        get() {
            val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
            return "$scheme://${if (host.contains(':') && !host.startsWith("[")) "[$host]" else host}" + if (defaultPort) "" else ":$port"
        }
}

/**
 * Accepts the three address shapes users actually type:
 *   - 192.168.1.23:18396 / desktop.example.com:18396 (scheme defaults to http)
 *   - http://host:port
 *   - https://public.example.com (for a TLS-terminating reverse proxy in front of the plugin)
 */
object ServerAddressParser {
    fun parse(raw: String): ServerAddress? {
        val text = raw.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() || it.code < 0x20 }) return null
        var scheme = "http"
        var rest = text
        val schemeAt = text.indexOf("://")
        var explicitScheme = false
        if (schemeAt > 0) {
            scheme = text.substring(0, schemeAt).lowercase()
            if (scheme != "http" && scheme != "https") return null
            rest = text.substring(schemeAt + 3)
            explicitScheme = true
        }
        rest = rest.trimEnd('/')
        if (rest.isEmpty() || rest.contains('/') || rest.contains('?') || rest.contains('#')) return null
        val host: String
        var port: Int? = null
        if (rest.startsWith("[")) {
            val end = rest.indexOf(']')
            if (end <= 1) return null
            host = rest.substring(1, end)
            if (end + 1 < rest.length) {
                if (rest[end + 1] != ':') return null
                port = rest.substring(end + 2).toIntOrNull() ?: return null
            }
        } else {
            val colon = rest.lastIndexOf(':')
            if (colon > 0) {
                host = rest.substring(0, colon)
                port = rest.substring(colon + 1).toIntOrNull() ?: return null
            } else {
                host = rest
            }
        }
        if (host.isBlank() || host.contains(' ')) return null
        val resolvedPort = port ?: when {
            explicitScheme && scheme == "https" -> 443
            explicitScheme -> 80
            else -> 18396
        }
        if (resolvedPort !in 1..65535) return null
        return ServerAddress(scheme, host, resolvedPort)
    }
}
