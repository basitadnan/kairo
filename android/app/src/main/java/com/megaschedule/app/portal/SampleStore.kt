package com.megaschedule.app.portal

import android.content.Context
import com.megaschedule.app.portal.core.SampleRedactor
import java.io.File

/** Stores redacted samples of unfamiliar pages in app-specific external storage for collection. */
object SampleStore {
    private const val DIR = "portal_samples"

    fun dir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: File(context.filesDir, "external")
        return File(base, DIR)
    }

    fun save(context: Context, label: String, html: String): String? {
        if (html.isBlank()) return null
        return try {
            val d = dir(context)
            if (!d.exists()) d.mkdirs()
            val safeLabel = label.lowercase().filter { it.isLetterOrDigit() || it == '_' }
            val file = File(d, "broken_${safeLabel}_${System.currentTimeMillis()}.html")
            file.writeText(SampleRedactor.redact(html), Charsets.UTF_8)
            file.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    fun list(context: Context): List<File> {
        return try {
            dir(context).listFiles()?.filter { it.isFile && it.name.endsWith(".html") }
                ?.sortedByDescending { it.lastModified() } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun clear(context: Context) {
        try {
            dir(context).listFiles()?.forEach { it.delete() }
        } catch (e: Exception) {
            // ignore
        }
    }
}
