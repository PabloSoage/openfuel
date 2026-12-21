package com.varuna.openfuel.data

import com.varuna.openfuel.core.history.HistoryCache
import java.io.File

/** The price-history packages under the app's files: past years never change, so they stay. */
class FileHistoryCache(private val dir: File) : HistoryCache {
    override fun read(name: String, maxAgeMs: Long?): ByteArray? {
        val file = File(dir, name)
        if (!file.isFile) return null
        if (maxAgeMs != null && System.currentTimeMillis() - file.lastModified() > maxAgeMs) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    override fun write(name: String, bytes: ByteArray) {
        val file = File(dir, name)
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    /** Bytes on disk, for Settings. */
    fun size(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clear() {
        dir.deleteRecursively()
    }
}
