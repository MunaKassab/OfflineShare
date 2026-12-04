package com.offlineshare

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.InputStream
import java.io.OutputStream

class StorageManager(private val context: Context) {

    companion object {
        private const val PREFS = "offline_share"
        private const val FOLDER_URI = "folder_uri"
    }

    fun saveFolder(uri: Uri) {
        val preferences =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        val oldValue = preferences.getString(FOLDER_URI, null)
        val oldUri = oldValue?.let { Uri.parse(it) }

        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )

        preferences.edit()
            .putString(FOLDER_URI, uri.toString())
            .apply()

        if (oldUri != null && oldUri != uri) {
            try {
                val oldPermission = context.contentResolver
                    .persistedUriPermissions
                    .firstOrNull { it.uri == oldUri }

                if (oldPermission != null) {
                    var flags = 0

                    if (oldPermission.isReadPermission) {
                        flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
                    }

                    if (oldPermission.isWritePermission) {
                        flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    }

                    if (flags != 0) {
                        context.contentResolver
                            .releasePersistableUriPermission(oldUri, flags)
                    }
                }
            } catch (_: Exception) {
                // Keep the newly selected folder even if old permission release fails.
            }
        }
    }

    fun getFolder(): DocumentFile? {
        return try {
            val value = context.getSharedPreferences(
                PREFS,
                Context.MODE_PRIVATE
            ).getString(FOLDER_URI, null) ?: return null

            DocumentFile.fromTreeUri(context, Uri.parse(value))
                ?.takeIf { it.exists() && it.isDirectory && it.canRead() && it.canWrite() }

        } catch (e: Exception) {
            null
        }
    }

    fun listFiles(): List<DocumentFile> {
        return try {
            getFolder()?.listFiles()
                ?.filter { it.isFile && it.canRead() }
                ?.sortedBy { it.name?.lowercase() }
                ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun openFile(uri: Uri): InputStream? {
        return try {
            context.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    fun createFile(name: String, mimeType: String): DocumentFile? {

        val safeName = name.substringAfterLast('/')
            .substringAfterLast('\\')
            .take(180)

        if (
            safeName.isBlank() ||
            safeName == "." ||
            safeName == ".."
        ) {
            return null
        }

        val folder = getFolder() ?: return null

        return try {
            if (folder.findFile(safeName) != null) {
                return null
            }

            folder.createFile(mimeType, safeName)
        } catch (e: Exception) {
            null
        }
    }

    fun openOutput(uri: Uri): OutputStream? {
        return try {
            context.contentResolver.openOutputStream(uri, "w")
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    fun deleteFile(name: String): Boolean {
        if (name.isBlank() || name == "." || name == ".." ||
            name.contains("/") || name.contains("\\")
        ) return false

        val folder = getFolder() ?: return false

        return try {
            val file = folder.findFile(name) ?: return false
            file.isFile && file.delete()
        } catch (_: Exception) {
            false
        }
    }

    fun hasFolder(): Boolean {
        return getFolder() != null
    }
}
