package com.quietphone.app

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object ListUpdater {
    private const val URL_HOSTS = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val MAX_BYTES = 20_000_000L

    /** Downloads the full ad list. A broken or tiny download never replaces a good list. */
    @Synchronized fun update(store: Store) {
        val tmp = File(store.listFile.path + ".tmp")
        val con = URL(URL_HOSTS).openConnection() as HttpURLConnection
        con.connectTimeout = 15_000; con.readTimeout = 30_000
        try {
            check(con.responseCode == 200) { "HTTP ${con.responseCode}" }
            con.inputStream.use { i -> tmp.outputStream().use { o ->
                val buf = ByteArray(65536); var total = 0L
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    total += n; check(total < MAX_BYTES) { "List too large" }
                    o.write(buf, 0, n)
                }
            } }
            check(tmp.useLines { BlockList.parse(it).size } > 10_000) { "List looks incomplete" }
            check(tmp.renameTo(store.listFile)) { "Could not save the list" }
            store.listUpdated = System.currentTimeMillis()
        } finally { tmp.delete(); con.disconnect() }
    }
}
