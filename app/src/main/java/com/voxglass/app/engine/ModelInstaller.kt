package com.voxglass.app.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

data class ModelPaths(
    val asrPath: String,
    val vadPath: String,
    val paraPath: String?,
    val lidPath: String
)

sealed interface ModelInstallState {
    data object Idle : ModelInstallState
    data class Installing(val progress: Float, val label: String) : ModelInstallState
    data class Ready(val paths: ModelPaths) : ModelInstallState
    data class Error(val message: String) : ModelInstallState
}

class ModelInstaller(private val context: Context) {
    private val modelsDir = File(context.filesDir, "models")
    private val markerFile = File(modelsDir, ".installed_v1")

    private val _state = MutableStateFlow<ModelInstallState>(ModelInstallState.Idle)
    val state: StateFlow<ModelInstallState> = _state.asStateFlow()

    private val specs = listOf(
        ModelSpec("en-ru-uk.tzf.gz", "en-ru-uk.tzf", "Ядро речи RU / EN", required = true),
        ModelSpec("silero_vad.onnx.gz", "silero_vad.onnx", "Детектор речи Silero VAD", required = true),
        ModelSpec("tinylid.bin.gz", "tinylid.bin", "Фильтр языков TinyLID", required = true),
        ModelSpec("tinypar.tpar.gz", "tinypar.tpar", "Разметка абзацев TinyPar", required = false)
    )

    private data class ModelSpec(
        val assetName: String,
        val targetName: String,
        val label: String,
        val required: Boolean
    )

    fun currentPathsIfReady(): ModelPaths? {
        if (!markerFile.exists()) return null
        val asr = File(modelsDir, "en-ru-uk.tzf")
        val vad = File(modelsDir, "silero_vad.onnx")
        val lid = File(modelsDir, "tinylid.bin")
        val para = File(modelsDir, "tinypar.tpar")
        if (!asr.exists() || !vad.exists() || !lid.exists()) return null
        if (asr.length() == 0L || vad.length() == 0L || lid.length() == 0L) return null
        return ModelPaths(
            asrPath = asr.absolutePath,
            vadPath = vad.absolutePath,
            paraPath = para.takeIf { it.exists() && it.length() > 0L }?.absolutePath,
            lidPath = lid.absolutePath
        )
    }

    suspend fun ensureInstalled(): Result<ModelPaths> = withContext(Dispatchers.IO) {
        currentPathsIfReady()?.let { ready ->
            _state.value = ModelInstallState.Ready(ready)
            return@withContext Result.success(ready)
        }

        try {
            modelsDir.mkdirs()
            val assetList = context.assets.list("models")?.toSet().orEmpty()
            val requiredMissing = specs.filter { it.required && it.assetName !in assetList }
            if (requiredMissing.isNotEmpty()) {
                val msg = "В сборке APK отсутствуют модели: ${requiredMissing.joinToString { it.assetName }}"
                _state.value = ModelInstallState.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val presentSpecs = specs.filter { it.assetName in assetList }
            presentSpecs.forEachIndexed { index, spec ->
                val baseProgress = index.toFloat() / presentSpecs.size.coerceAtLeast(1)
                _state.value = ModelInstallState.Installing(
                    progress = baseProgress,
                    label = "Распаковка: ${spec.label}"
                )
                extractAsset(spec.assetName, File(modelsDir, spec.targetName))
                _state.value = ModelInstallState.Installing(
                    progress = (index + 1).toFloat() / presentSpecs.size.coerceAtLeast(1),
                    label = "Готово: ${spec.label}"
                )
            }

            markerFile.writeText("v1\n", Charsets.UTF_8)
            val paths = currentPathsIfReady()
                ?: throw IllegalStateException("Распакованные модели не прошли проверку целостности")
            _state.value = ModelInstallState.Ready(paths)
            Result.success(paths)
        } catch (t: Throwable) {
            val msg = t.message ?: "Ошибка распаковки моделей"
            _state.value = ModelInstallState.Error(msg)
            Result.failure(t)
        }
    }

    private fun extractAsset(assetName: String, outFile: File) {
        val tmpFile = File(outFile.parentFile, "${outFile.name}.tmp")
        if (tmpFile.exists()) tmpFile.delete()
        context.assets.open("models/$assetName").use { raw ->
            GZIPInputStream(raw, 64 * 1024).use { gz ->
                FileOutputStream(tmpFile).use { fos ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = gz.read(buffer)
                        if (read <= 0) break
                        fos.write(buffer, 0, read)
                    }
                    fos.flush()
                }
            }
        }
        if (outFile.exists()) outFile.delete()
        if (!tmpFile.renameTo(outFile)) {
            tmpFile.copyTo(outFile, overwrite = true)
            tmpFile.delete()
        }
    }
}
