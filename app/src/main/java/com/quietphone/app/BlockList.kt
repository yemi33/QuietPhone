package com.quietphone.app

/** Decides whether a domain is blocked. The most specific matching rule wins, and family "allow" beats "block". */
class BlockList(private val blocked: Set<String>, private val allowed: Set<String>) {
    fun isBlocked(host: String): Boolean {
        var h = host.lowercase().trimEnd('.')
        while (h.contains('.')) {
            if (h in allowed) return false
            if (h in blocked) return true
            h = h.substringAfter('.')
        }
        return false
    }

    companion object {
        private val VALID = Regex("[a-z0-9_-]+(\\.[a-z0-9_-]+)+")
        private val IP = Regex("[0-9.]+")

        /** Reads "0.0.0.0 domain" hosts lines as well as bare domains. */
        fun parse(lines: Sequence<String>): HashSet<String> {
            val out = HashSet<String>()
            for (line in lines) {
                val parts = line.substringBefore('#').trim().lowercase().split(' ', '\t').filter { it.isNotEmpty() }
                if (parts.isEmpty()) continue
                val hosts = if (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1") parts.drop(1) else parts.take(1)
                hosts.filterTo(out) { VALID.matches(it) && !IP.matches(it) && it != "localhost.localdomain" }
            }
            return out
        }
    }
}
