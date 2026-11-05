package com.metavitae.fieldrig

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small text log files (CSV), one per experiment. Numbers only: no pictures, no video, no sound.
 * They live in the app's own folder; "Save to Downloads" copies them where Files by Google sees them.
 */
object Logbook {
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    fun now(): String = stamp.format(Date())

    fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null), "logs").apply { mkdirs() }

    @Synchronized fun append(ctx: Context, name: String, header: String, row: List<Any?>) {
        val f = File(dir(ctx), "$name.csv")
        val fresh = !f.exists()
        f.appendText((if (fresh) header + "\n" else "") + row.joinToString(",") { cell(it) } + "\n")
    }

    private fun cell(v: Any?): String {
        val s = when (v) { null -> ""; is Float -> if (v < 0) "" else "%.3f".format(Locale.US, v); else -> v.toString() }
        return if (s.contains(',') || s.contains('"')) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    fun files(ctx: Context): List<File> = dir(ctx).listFiles()?.filter { it.extension == "csv" }?.sortedBy { it.name } ?: emptyList()

    fun summary(ctx: Context): String {
        val fs = files(ctx)
        if (fs.isEmpty()) return "No logs yet."
        return fs.joinToString("\n") { "${it.name}: ${maxOf(0, it.readLines().size - 1)} rows" }
    }

    /** Copies every log into Downloads/FieldRig (Android 10+) or the public Download folder. */
    fun saveToDownloads(ctx: Context): String {
        val fs = files(ctx)
        if (fs.isEmpty()) return "No logs yet."
        val tag = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val phone = Build.MODEL.replace(Regex("[^A-Za-z0-9]+"), "-")
        for (f in fs) {
            val name = "${f.nameWithoutExtension}-$phone-$tag.csv"
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FieldRig")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: continue
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(f.readBytes()) }
            } else {
                @Suppress("DEPRECATION")
                val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "FieldRig").apply { mkdirs() }
                f.copyTo(File(d, name), overwrite = true)
            }
        }
        return "Saved ${fs.size} file(s) in Downloads › FieldRig."
    }

    fun shareIntent(ctx: Context): Intent? {
        val fs = files(ctx)
        if (fs.isEmpty()) return null
        val uris = ArrayList(fs.map { FileProvider.getUriForFile(ctx, "com.metavitae.fieldrig.files", it) })
        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.let { Intent.createChooser(it, "Send the logs") }
    }

    /** Starts fresh: the old logs are removed only after the founder taps Clear twice. */
    fun clear(ctx: Context) = files(ctx).forEach { it.delete() }
}
