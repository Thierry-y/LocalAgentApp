package com.yty.localagent.core.llm

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.google.ai.edge.litertlm.LlmCapability
import com.google.ai.edge.litertlm.ModelInfo
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 模型文件只允许放在应用私有目录（绝对路径）。不提交进仓库、不放进 assets：
 * 模型是 0.6–2.6 GB 的大文件，assets 会拖慢构建，也会在安装时被复制一份。
 */
data class ModelFile(val file: File) {
    val name: String get() = file.name
    val path: String get() = file.absolutePath
    val sizeBytes: Long get() = file.length()
}

data class ModelInspection(
    val maxContextTokens: Int,
    val modelType: String,
    val supportsTools: Boolean,
    val supportsVision: Boolean,
    val sha256: String?,
)

enum class ImportFailure {
    INVALID_NAME,
    NO_SPACE,
    COPY_FAILED,
    INVALID_MODEL,
}

class ModelImportException(
    val failure: ImportFailure,
    cause: Throwable? = null,
) : IOException(failure.name, cause)

/**
 * 管理 `filesDir/models` 下的 .litertlm 文件：选择、导入、校验。
 * 导入走 SAF，复制进私有目录后再用 [ModelInfo] 读一次元数据，坏文件当场暴露。
 */
class ModelStore(context: Context) {

    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val modelsDir: File = File(appContext.filesDir, MODELS_DIR).apply { mkdirs() }

    /** 供 UI 观察「当前选中的模型」；切模型后所有页面的模型状态条会立即刷新。 */
    private val _selected = MutableStateFlow(readSelected())
    val selected: StateFlow<ModelFile?> = _selected.asStateFlow()

    fun listModels(): List<ModelFile> =
        modelsDir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(MODEL_EXTENSION, ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?.map(::ModelFile)
            ?.toList()
            .orEmpty()

    /** 上次选中的模型；文件被删掉时返回 null，让 UI 重新选。 */
    fun selectedModel(): ModelFile? {
        val current = _selected.value ?: return null
        if (current.file.isFile) return current
        // 文件被外部删掉了；清掉内存里的选择，避免 UI 继续显示一个不存在的模型。
        _selected.value = null
        return null
    }

    fun select(model: ModelFile) {
        prefs.edit().putString(KEY_SELECTED, model.path).apply()
        _selected.value = model
    }

    private fun readSelected(): ModelFile? {
        val path = prefs.getString(KEY_SELECTED, null) ?: return null
        val file = File(path)
        return if (file.isFile) ModelFile(file) else null
    }

    /**
     * 把 SAF 选中的文件复制到 modelsDir。复制时先写 `.part` 再改名，
     * 中断不会留下一个看起来可用、实际截断的模型。
     */
    suspend fun import(
        uri: Uri,
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): ModelFile = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: uri.lastPathSegment ?: DEFAULT_NAME
        val safeName = sanitizeName(displayName)
            ?: throw ModelImportException(ImportFailure.INVALID_NAME)
        if (!safeName.endsWith(MODEL_EXTENSION, ignoreCase = true)) {
            throw ModelImportException(ImportFailure.INVALID_NAME)
        }

        val declaredSize = querySize(uri)
        val target = File(modelsDir, safeName)
        // 同名同大小的文件已经在了（例如重复导入 / adb push 过），直接复用，省一次 GB 级复制。
        if (declaredSize > 0 && target.isFile && target.length() == declaredSize) {
            onProgress(declaredSize, declaredSize)
            return@withContext ModelFile(target)
        }

        ensureEnoughSpace(declaredSize)

        val temp = File(modelsDir, ".$safeName.part")
        try {
            val copied = contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var total = 0L
                    var lastReported = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                        if (total - lastReported >= PROGRESS_STEP_BYTES) {
                            lastReported = total
                            onProgress(total, declaredSize)
                        }
                    }
                    output.fd.sync()
                    total
                }
            } ?: throw ModelImportException(ImportFailure.COPY_FAILED)

            if (declaredSize > 0 && copied != declaredSize) {
                throw ModelImportException(ImportFailure.COPY_FAILED)
            }
            if (target.exists() && !target.delete()) {
                throw ModelImportException(ImportFailure.COPY_FAILED)
            }
            if (!temp.renameTo(target)) {
                throw ModelImportException(ImportFailure.COPY_FAILED)
            }
            onProgress(copied, copied)
            ModelFile(target)
        } catch (e: ModelImportException) {
            temp.delete()
            throw e
        } catch (e: Exception) {
            temp.delete()
            throw ModelImportException(ImportFailure.COPY_FAILED, e)
        }
    }

    /**
     * 读元数据 + 用缓存里的 SHA-256（如果有）。元数据读取由 LiteRT-LM 自己做，
     * 能提前发现「扩展名对但内容不是模型」的文件。
     */
    suspend fun inspect(model: ModelFile): ModelInspection = withContext(Dispatchers.IO) {
        val info = try {
            ModelInfo.from(model.path)
        } catch (e: Exception) {
            throw ModelImportException(ImportFailure.INVALID_MODEL, e)
        }
        info.use {
            val capability = it as? LlmCapability
            val modalities = runCatching { it.inputModalities() }.getOrNull()
            ModelInspection(
                maxContextTokens = it.maxContextTokens(),
                modelType = it.modelType.name,
                supportsTools = capability?.supportsFunctionCalling() ?: false,
                supportsVision = modalities?.vision ?: false,
                sha256 = cachedHash(model),
            )
        }
    }

    /** 完整算一遍 SHA-256 并缓存。大模型需要几秒，放 IO 线程且由用户显式触发。 */
    suspend fun verify(model: ModelFile): ModelInspection = withContext(Dispatchers.IO) {
        val sha256 = computeSha256(model.file)
        prefs.edit().putString(hashKey(model), sha256).apply()
        val info = inspect(model)
        info.copy(sha256 = sha256)
    }

    private fun ensureEnoughSpace(declaredSize: Long) {
        if (declaredSize <= 0) return
        val available = runCatching { StatFs(modelsDir.absolutePath).availableBytes }.getOrDefault(0L)
        // 复制期间模型文件本身还在原位置，这里只要够放新副本，再留一点余量给运行时。
        if (available > 0 && available < declaredSize + FREE_SPACE_MARGIN_BYTES) {
            throw ModelImportException(ImportFailure.NO_SPACE)
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()

    private fun querySize(uri: Uri): Long =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L
                } ?: 0L
        }.getOrDefault(0L)

    private fun sanitizeName(raw: String): String? {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        if (base.isEmpty() || base == "." || base == ".." || base.startsWith(".")) return null
        return base
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte ->
            String.format(Locale.US, "%02x", byte.toInt() and 0xFF)
        }
    }

    private fun hashKey(model: ModelFile): String =
        "sha256:${model.path}:${model.sizeBytes}:${model.file.lastModified()}"

    private fun cachedHash(model: ModelFile): String? = prefs.getString(hashKey(model), null)

    private companion object {
        const val PREFS = "model_store"
        const val KEY_SELECTED = "selected_model"
        const val MODELS_DIR = "models"
        const val MODEL_EXTENSION = ".litertlm"
        const val DEFAULT_NAME = "model.litertlm"
        const val COPY_BUFFER_BYTES = 1 shl 20
        const val PROGRESS_STEP_BYTES = 16L shl 20
        const val FREE_SPACE_MARGIN_BYTES = 64L shl 20
    }
}
