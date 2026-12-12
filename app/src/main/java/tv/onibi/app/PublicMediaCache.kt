package tv.onibi.app

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Disposable, app-private copies of public discovery responses and artwork only.
 * All callers run on network/image workers. No credentials, account lists, searches or stream URLs.
 */
internal class PublicMediaCache(root: File, private val capacity: Long = 16L * 1024 * 1024) {
    private val directory = File(root, "onibi-media-v1")

    fun read(key: String, maximum: Int, days: Long): ByteArray? = synchronized(lock) {
        runCatching {
            val file = file(key)
            if (!file.isFile) return null
            val age = System.currentTimeMillis() - file.lastModified()
            if (age !in 0..TimeUnit.DAYS.toMillis(days) || file.length() !in 1..maximum.toLong()) {
                file.delete()
                return null
            }
            file.readBytes()
        }.getOrNull()
    }

    fun write(key: String, bytes: ByteArray, maximum: Int) {
        if (bytes.isEmpty() || bytes.size > maximum || bytes.size > capacity) return
        synchronized(lock) {
            runCatching {
                if (!directory.isDirectory && !directory.mkdirs()) return
                val target = file(key)
                val temporary = File(directory, "pending")
                try {
                    temporary.writeBytes(bytes)
                    if (!temporary.renameTo(target)) return
                } finally {
                    temporary.delete()
                }
                val entries = directory.listFiles()?.map { Entry(it, it.length(), it.lastModified()) } ?: return
                var size = entries.sumOf { it.size }
                var count = entries.size
                if (size <= capacity && count <= MAX_ENTRIES) return
                for (entry in entries.sortedBy { it.time }) {
                    if (entry.file != target && entry.file.delete()) {
                        size -= entry.size
                        count--
                        if (size <= capacity && count <= MAX_ENTRIES) break
                    }
                }
            }
        }
    }

    private fun file(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(directory, androidSafeHex(digest))
    }

    private data class Entry(val file: File, val size: Long, val time: Long)

    private companion object {
        val lock = Any()
        const val MAX_ENTRIES = 192
        const val HEX = "0123456789abcdef"
        fun androidSafeHex(bytes: ByteArray) = buildString {
            for (b in bytes) {
                append(HEX[(b.toInt() shr 4) and 15])
                append(HEX[b.toInt() and 15])
            }
        }
    }
}
