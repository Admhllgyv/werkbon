package com.admtechnics.werkbon

import java.net.URI
import java.net.URLDecoder

internal data class LeaveAppLink(val requestId: String, private val origin: URI) {
    fun matchesPortal(configuredUrl: String): Boolean {
        val configured = parseOrigin(configuredUrl) ?: return false
        return origin.host.equals(configured.host, ignoreCase = true) &&
            httpsPort(origin) == httpsPort(configured)
    }

    companion object {
        private val requestPath = Regex("/[a-f0-9]{32}")

        fun parse(value: String): LeaveAppLink? {
            if (value.length > 1024) return null
            val link = runCatching { URI(value) }.getOrNull() ?: return null
            val path = link.rawPath ?: return null
            if (link.scheme != "adm-werkbon" || link.rawAuthority != "leave" ||
                link.rawFragment != null || !requestPath.matches(path)) return null
            val query = link.rawQuery ?: return null
            if (!query.startsWith("origin=") || '&' in query) return null
            val decoded = runCatching { URLDecoder.decode(query.removePrefix("origin="), "UTF-8") }.getOrNull()
                ?: return null
            val origin = parseOrigin(decoded) ?: return null
            return LeaveAppLink(path.drop(1), origin)
        }

        private fun parseOrigin(value: String): URI? =
            runCatching { URI(TeamApi.normalizeUrl(value)) }.getOrNull()

        private fun httpsPort(uri: URI): Int = if (uri.port < 0) 443 else uri.port
    }
}
