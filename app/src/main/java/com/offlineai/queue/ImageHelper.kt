package com.offlineai.queue

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object ImageHelper {

    private fun getInternalImagesDir(context: Context): File {
        val dir = File(context.filesDir, "images")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun saveUriToInternalStorage(context: Context, uri: Uri): String? {
        return try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val bitmap = BitmapFactory.decodeStream(inputStream)
            inputStream.close()
            if (bitmap == null) return null
            saveBitmapToInternalStorage(context, bitmap, "sent_${UUID.randomUUID()}.jpg")
        } catch (e: Exception) {
            null
        }
    }

    fun saveBytesToInternalStorage(context: Context, bytes: ByteArray, prefix: String = "gen"): String? {
        return try {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            saveBitmapToInternalStorage(context, bitmap, "${prefix}_${UUID.randomUUID()}.jpg")
        } catch (e: Exception) {
            null
        }
    }

    fun saveBitmapToInternalStorage(context: Context, bitmap: Bitmap, fileName: String): String {
        val file = File(getInternalImagesDir(context), fileName)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        }
        return file.absolutePath
    }

    fun deleteInternalImage(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val file = File(path)
            if (file.exists()) file.delete()
        } catch (_: Exception) {}
    }

    fun compressAndEncodeBase64(imagePath: String): String? {
        return try {
            val original = BitmapFactory.decodeFile(imagePath) ?: return null
            val maxDim = 1024
            val scale = minOf(
                maxDim.toFloat() / original.width,
                maxDim.toFloat() / original.height,
                1f
            )
            val resized = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    original,
                    (original.width * scale).toInt().coerceAtLeast(1),
                    (original.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                original
            }

            var quality = 90
            val stream = ByteArrayOutputStream()
            do {
                stream.reset()
                resized.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                quality -= 10
            } while (stream.size() > 950_000 && quality >= 30)

            val base64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$base64"
        } catch (e: Exception) {
            null
        }
    }

    fun buildDownloadFileName(aiName: String, prompt: String?): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val cleanAi = aiName.replace(Regex("[^A-Za-z0-9]"), "")
        val slug = (prompt ?: "image")
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), "")
            .trim()
            .split(Regex("\\s+"))
            .take(5)
            .joinToString("-")
            .ifBlank { "image" }
        return "${cleanAi}_${dateStr}_${slug}.jpg"
    }

    fun saveToGallery(
        context: Context,
        sourcePath: String,
        aiName: String,
        prompt: String?,
        qualityOption: ImageQualityOption,
        toDownloadsFolder: Boolean = false
    ): Uri? {
        val sourceFile = File(sourcePath)
        if (!sourceFile.exists()) return null

        val bitmap = BitmapFactory.decodeFile(sourcePath) ?: return null
        val fileName = buildDownloadFileName(aiName, prompt)

        val tempFile = File(context.cacheDir, fileName)
        FileOutputStream(tempFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, qualityOption.jpegQuality, out)
        }
        if (!prompt.isNullOrBlank()) {
            try {
                val exif = ExifInterface(tempFile.absolutePath)
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "AI: $aiName | Prompt: $prompt")
                exif.setAttribute(ExifInterface.TAG_USER_COMMENT, prompt)
                exif.saveAttributes()
            } catch (_: Exception) {}
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = if (toDownloadsFolder) {
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val relativePath = if (toDownloadsFolder) {
                    Environment.DIRECTORY_DOWNLOADS + "/OfflineAI"
                } else {
                    Environment.DIRECTORY_PICTURES + "/OfflineAI"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(collection, values) ?: return null
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    tempFile.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                tempFile.delete()
                uri
            } else {
                val baseDir = if (toDownloadsFolder) {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                } else {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                }
                val targetDir = File(baseDir, "OfflineAI").apply { if (!exists()) mkdirs() }
                val destFile = File(targetDir, fileName)
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
                MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf("image/jpeg"), null)
                Uri.fromFile(destFile)
            }
        } catch (e: Exception) {
            tempFile.delete()
            null
        }
    }

    fun isAlreadyDownloaded(context: Context, message: Message): Boolean {
        if (!message.isDownloaded) return false
        val uriStr = message.downloadedUri ?: return true
        return try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file") {
                File(uri.path ?: "").exists()
            } else {
                context.contentResolver.openInputStream(uri)?.use { true } ?: false
            }
        } catch (e: Exception) {
            false
        }
    }

    fun deleteDownloadedUri(context: Context, uriStr: String?): Boolean {
        if (uriStr.isNullOrBlank()) return false
        return try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file") {
                File(uri.path ?: "").delete()
            } else {
                context.contentResolver.delete(uri, null, null) > 0
            }
        } catch (e: Exception) {
            false
        }
    }

    fun getShareUri(context: Context, localPath: String): Uri? {
        val file = File(localPath)
        if (!file.exists()) return null
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun shareImage(context: Context, localPath: String, targetPackage: String? = null) {
        val uri = getShareUri(context, localPath) ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (targetPackage != null) setPackage(targetPackage)
        }
        val chooser = if (targetPackage == null) {
            Intent.createChooser(intent, "Share Image")
        } else {
            intent
        }
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(chooser)
        } catch (_: Exception) {
            val fallback = Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                "Share Image"
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
        }
    }

    fun openInGallery(context: Context, uriStr: String?) {
        if (uriStr.isNullOrBlank()) return
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(uriStr), "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {}
    }
}
