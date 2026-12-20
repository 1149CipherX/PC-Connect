package com.pcconnect.android.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class SavedPhoneFile(
    val name: String,
    val sizeBytes: Long,
    val locationLabel: String,
)

interface PhoneFileStore {
    fun tempCacheFile(fileId: String): File
    fun commitToDownloads(tempFile: File, originalFileName: String): SavedPhoneFile
}

/**
 * Saves files received from the Windows PC into the phone's Downloads/PC Connect folder
 * using scoped MediaStore on Android 10+ and safe fallback on API 26-28.
 */
class AndroidPhoneFileStore(private val context: Context) : PhoneFileStore {
    override fun tempCacheFile(fileId: String): File {
        val dir = File(context.cacheDir, "pc_connect_incoming")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, fileId.replace(Regex("[^A-Za-z0-9_-]"), "_"))
    }

    override fun commitToDownloads(tempFile: File, originalFileName: String): SavedPhoneFile {
        val safeName = sanitizeFileName(originalFileName)
        val sizeBytes = tempFile.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PC Connect")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(tempFile).use { input -> input.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    tempFile.delete()
                    return SavedPhoneFile(safeName, sizeBytes, "Downloads/PC Connect")
                } catch (ex: Exception) {
                    resolver.delete(uri, null, null)
                    throw ex
                }
            }
        }

        @Suppress("DEPRECATION")
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "PC Connect",
        )
        val targetDir = if (publicDir.exists() || publicDir.mkdirs()) {
            publicDir
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "PC Connect")
                .apply { mkdirs() }
        }

        val target = resolveUniqueTarget(targetDir, safeName)
        FileInputStream(tempFile).use { input ->
            target.outputStream().use { out -> input.copyTo(out) }
        }
        tempFile.delete()
        return SavedPhoneFile(target.name, sizeBytes, target.parentFile?.name ?: "Downloads")
    }

    companion object {
        fun sanitizeFileName(name: String): String {
            val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = base.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
            return cleaned.ifBlank { "pc_connect_file" }.take(120)
        }

        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02X".format(it) }
        }

        private fun resolveUniqueTarget(dir: File, fileName: String): File {
            var candidate = File(dir, fileName)
            if (!candidate.exists()) return candidate

            val dot = fileName.lastIndexOf('.')
            val stem = if (dot > 0) fileName.substring(0, dot) else fileName
            val ext = if (dot > 0) fileName.substring(dot) else ""
            var index = 1
            while (candidate.exists()) {
                candidate = File(dir, "$stem ($index)$ext")
                index++
            }
            return candidate
        }
    }
}
