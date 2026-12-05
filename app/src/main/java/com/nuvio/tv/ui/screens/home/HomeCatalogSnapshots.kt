package com.nuvio.tv.ui.screens.home

import com.google.gson.Gson
import com.nuvio.tv.domain.model.CatalogRow
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A bounded first-page cache. Keys include the active profile, locale and configured add-on. */
internal class HomeCatalogSnapshots(cacheDir: File) {
    private val directory = File(cacheDir, "home-rows-v1")
    private val gson = Gson()

    private fun file(key: List<String>): File {
        val bytes = MessageDigest.getInstance("SHA-256").digest(key.joinToString("\u0000").toByteArray())
        return File(directory, bytes.joinToString("") { "%02x".format(it) })
    }

    fun read(key: List<String>): CatalogRow? = runCatching {
        val source = file(key)
        if (!source.isFile || System.currentTimeMillis() - source.lastModified() > TimeUnit.DAYS.toMillis(1)) return null
        source.bufferedReader().use { gson.fromJson(it, CatalogRow::class.java) }
    }.getOrNull()

    @Synchronized
    fun save(key: List<String>, row: CatalogRow) {
        runCatching {
            val target = file(key)
            if (row.items.isEmpty()) {
                target.delete()
                return
            }
            directory.mkdirs()
            val temporary = File.createTempFile("row", ".tmp", directory)
            try {
                temporary.bufferedWriter().use { gson.toJson(row, it) }
                if (temporary.length() <= 512 * 1024) temporary.renameTo(target)
            } finally {
                temporary.delete()
            }
            directory.listFiles()?.sortedByDescending { it.lastModified() }?.drop(32)?.forEach(File::delete)
        }
    }
}
