package com.yty.localagent.data.chat

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 聊天图片只落在应用私有目录。选图时立刻压缩并复制，之后即使系统清理了相册缓存，
 * 会话历史仍然能看到原图。
 */
class ChatImageStore(context: Context) {
    private val appContext = context.applicationContext
    val imagesDir: File = File(appContext.filesDir, IMAGES_DIR)
    private val importDir: File = File(appContext.cacheDir, IMPORT_DIR)

    suspend fun import(uri: Uri): String = withContext(Dispatchers.IO) {
        importDir.mkdirs()
        imagesDir.mkdirs()
        val temp = File(importDir, "import-${UUID.randomUUID()}.img")
        try {
            copyWithLimit(uri, temp)
            normalizeToStore(temp)
        } finally {
            temp.delete()
        }
    }

    /** QQ 附件等已经下载到本地的图片复用同一套旋转/缩放/JPEG 落盘逻辑；source 由调用方清理。 */
    suspend fun importFile(source: File): String = withContext(Dispatchers.IO) {
        imagesDir.mkdirs()
        normalizeToStore(source)
    }

    private fun normalizeToStore(source: File): String {
        var destination: File? = null
        var bitmap: Bitmap? = null
        try {
            var working = decodeSampled(source) ?: throw ChatImageImportException("decode failed")
            bitmap = working
            working = applyExifRotation(source, working)
            bitmap = working
            working = scaleDown(working)
            bitmap = working

            val outFile = File(imagesDir, "${UUID.randomUUID()}.jpg")
            destination = outFile
            FileOutputStream(outFile).use { output ->
                if (!working.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                    throw ChatImageImportException("compress failed")
                }
                output.flush()
            }
            return outFile.absolutePath
        } catch (e: ChatImageImportException) {
            destination?.delete()
            throw e
        } catch (e: IOException) {
            destination?.delete()
            throw ChatImageImportException("io failed", e)
        } catch (e: OutOfMemoryError) {
            destination?.delete()
            throw ChatImageImportException("out of memory", e)
        } catch (e: Exception) {
            destination?.delete()
            throw ChatImageImportException("import failed", e)
        } finally {
            bitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    fun exists(path: String): Boolean = File(path).isFile

    /** 只允许删除自己 imagesDir 下的文件，避免数据库里异常路径删到外部文件。 */
    fun delete(path: String) {
        runCatching {
            val file = File(path).canonicalFile
            val dir = imagesDir.canonicalFile
            if (file.path.startsWith(dir.path + File.separator)) file.delete()
        }
    }

    fun deleteAll(paths: Collection<String>) {
        paths.forEach(::delete)
    }

    private fun copyWithLimit(uri: Uri, target: File) {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw ChatImageImportException("cannot open image")
        input.use { stream ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_INPUT_BYTES) {
                        throw ChatImageImportException("image too large")
                    }
                    output.write(buffer, 0, read)
                }
                if (total == 0L) throw ChatImageImportException("empty image")
            }
        }
    }

    private fun decodeSampled(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        // 先解到接近目标边长，避免 48MP 原图直接进内存；后面再做精确缩放。
        while (max(bounds.outWidth, bounds.outHeight) / sampleSize > MAX_EDGE * 2) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    @SuppressLint("ExifInterface")
    private fun applyExifRotation(file: File, source: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
            return source
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return source
        }
        if (matrix.isIdentity) return source
        return runCatching {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        }.getOrElse { source }.also { rotated ->
            if (rotated !== source) source.recycle()
        }
    }

    private fun scaleDown(source: Bitmap): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= MAX_EDGE) return source
        val scale = MAX_EDGE.toFloat() / longest
        val width = (source.width * scale).roundToInt().coerceAtLeast(1)
        val height = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, width, height, true).also { scaled ->
            if (scaled !== source) source.recycle()
        }
    }

    private companion object {
        const val IMAGES_DIR = "chat_images"
        const val IMPORT_DIR = "chat_image_import"
        const val MAX_EDGE = 1024
        const val JPEG_QUALITY = 85
        const val MAX_INPUT_BYTES = 30L * 1024 * 1024
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}

class ChatImageImportException(message: String, cause: Throwable? = null) : IOException(message, cause)
