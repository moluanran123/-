package com.example.engine

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.min

enum class OfflineModelMirror(val label: String, val baseUrl: String) {
    HF_MIRROR(
        label = "国内镜像 (hf-mirror)",
        baseUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09/resolve/main"
    ),
    HUGGINGFACE(
        label = "HuggingFace 官方",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09/resolve/main"
    )
}

data class LocalAsrModelFilesStatus(
    val isReady: Boolean,
    val hasModelFile: Boolean,
    val hasTokensFile: Boolean,
    val totalSizeMb: Double
)

sealed class LocalAsrTranscribeResult {
    data class Success(val text: String, val latencyMs: Long) : LocalAsrTranscribeResult()
    data class Failure(val reason: String) : LocalAsrTranscribeResult()
}

object LocalOfflineAsrManager {

    private const val MODEL_DIR_NAME = "offline_asr/sensevoice_int8"
    private const val MODEL_FILE_NAME = "model.int8.onnx"
    private const val TOKENS_FILE_NAME = "tokens.txt"
    private const val MIN_MODEL_BYTES = 50L * 1024L * 1024L
    private const val MIN_TOKENS_BYTES = 1024L

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val recognizerLock = Any()

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    private val tagCleaner = CloudLlmPlanner()

    fun modelDirectory(context: Context): File {
        return File(context.filesDir, MODEL_DIR_NAME)
    }

    fun inspectModelFiles(context: Context): LocalAsrModelFilesStatus {
        val dir = modelDirectory(context)
        val modelFile = File(dir, MODEL_FILE_NAME)
        val tokensFile = File(dir, TOKENS_FILE_NAME)
        val hasModel = modelFile.isFile && modelFile.length() >= MIN_MODEL_BYTES
        val hasTokens = tokensFile.isFile && tokensFile.length() >= MIN_TOKENS_BYTES
        val totalBytes = (if (modelFile.isFile) modelFile.length() else 0L) +
            (if (tokensFile.isFile) tokensFile.length() else 0L)
        return LocalAsrModelFilesStatus(
            isReady = hasModel && hasTokens,
            hasModelFile = hasModel,
            hasTokensFile = hasTokens,
            totalSizeMb = totalBytes / (1024.0 * 1024.0)
        )
    }

    suspend fun downloadModelBundle(
        context: Context,
        mirror: OfflineModelMirror,
        onProgress: (stageLabel: String, progressFraction: Float, downloadedMb: Double, totalMb: Double) -> Unit
    ): Result<LocalAsrModelFilesStatus> = withContext(Dispatchers.IO) {
        val dir = modelDirectory(context)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val tokensTmp = File(dir, "$TOKENS_FILE_NAME.tmp")
        val modelTmp = File(dir, "$MODEL_FILE_NAME.tmp")
        val tokensFinal = File(dir, TOKENS_FILE_NAME)
        val modelFinal = File(dir, MODEL_FILE_NAME)

        try {
            if (!tokensFinal.isFile || tokensFinal.length() < MIN_TOKENS_BYTES) {
                onProgress("正在下载词表 tokens.txt...", 0.01f, 0.0, 228.0)
                downloadSingleFile(
                    url = "${mirror.baseUrl}/$TOKENS_FILE_NAME",
                    destFile = tokensTmp,
                    minBytes = MIN_TOKENS_BYTES
                ) { done, total ->
                    val frac = if (total > 0L) (done.toFloat() / total.toFloat()) * 0.02f else 0.01f
                    onProgress("正在下载词表 tokens.txt...", frac, done / 1048576.0, 228.0)
                }
                if (tokensFinal.exists()) tokensFinal.delete()
                if (!tokensTmp.renameTo(tokensFinal)) {
                    tokensTmp.copyTo(tokensFinal, overwrite = true)
                    tokensTmp.delete()
                }
            }

            if (!modelFinal.isFile || modelFinal.length() < MIN_MODEL_BYTES) {
                onProgress("正在下载 SenseVoice 离线语音模型...", 0.02f, 0.0, 228.0)
                downloadSingleFile(
                    url = "${mirror.baseUrl}/$MODEL_FILE_NAME",
                    destFile = modelTmp,
                    minBytes = MIN_MODEL_BYTES
                ) { done, total ->
                    val totalEst = if (total > 0L) total else 239_000_000L
                    val frac = (0.02f + 0.98f * (done.toFloat() / totalEst.toFloat())).coerceIn(0.02f, 0.99f)
                    onProgress(
                        "正在下载离线模型 (${String.format("%.1f", done / 1048576.0)} / ${String.format("%.0f", totalEst / 1048576.0)} MB)...",
                        frac,
                        done / 1048576.0,
                        totalEst / 1048576.0
                    )
                }
                if (modelFinal.exists()) modelFinal.delete()
                if (!modelTmp.renameTo(modelFinal)) {
                    modelTmp.copyTo(modelFinal, overwrite = true)
                    modelTmp.delete()
                }
            }

            val status = inspectModelFiles(context)
            if (!status.isReady) {
                return@withContext Result.failure(IllegalStateException("模型文件校验未通过，请重试下载"))
            }
            // Pre-warm native recognizer right after download
            ensureRecognizer(context)
            Result.success(status)
        } catch (t: Throwable) {
            tokensTmp.delete()
            modelTmp.delete()
            Result.failure(t)
        }
    }

    suspend fun importPickedFiles(
        context: Context,
        uris: List<Uri>
    ): Result<LocalAsrModelFilesStatus> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("未选择文件"))
        }
        val dir = modelDirectory(context)
        if (!dir.exists()) dir.mkdirs()

        try {
            var importedCount = 0
            for (uri in uris) {
                val name = queryDisplayName(context, uri).lowercase()
                val destName = when {
                    name.endsWith(".onnx") || name.contains("model") -> MODEL_FILE_NAME
                    name.endsWith(".txt") || name.contains("tokens") -> TOKENS_FILE_NAME
                    else -> null
                } ?: continue

                val tmp = File(dir, "$destName.import")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmp).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: continue

                val finalFile = File(dir, destName)
                if (finalFile.exists()) finalFile.delete()
                if (!tmp.renameTo(finalFile)) {
                    tmp.copyTo(finalFile, overwrite = true)
                    tmp.delete()
                }
                importedCount++
            }
            if (importedCount == 0) {
                return@withContext Result.failure(
                    IllegalArgumentException("未识别到 .onnx 模型或 tokens.txt 文件，请同时选择这两个文件")
                )
            }
            val status = inspectModelFiles(context)
            if (status.isReady) {
                ensureRecognizer(context)
            }
            Result.success(status)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun deleteModelFiles(context: Context): LocalAsrModelFilesStatus {
        synchronized(recognizerLock) {
            try {
                recognizer?.release()
            } catch (_: Throwable) {
            }
            recognizer = null
        }
        val dir = modelDirectory(context)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        return inspectModelFiles(context)
    }

    suspend fun transcribePcm16(
        context: Context,
        pcmSamples: ShortArray,
        sampleRate: Int = 16000
    ): LocalAsrTranscribeResult = withContext(Dispatchers.Default) {
        if (pcmSamples.isEmpty()) {
            return@withContext LocalAsrTranscribeResult.Success("", 1L)
        }
        val start = SystemClock.elapsedRealtime()
        val rec = ensureRecognizer(context)
            ?: return@withContext LocalAsrTranscribeResult.Failure("本地 SenseVoice 离线模型未安装或初始化失败")

        val floatSamples = FloatArray(pcmSamples.size) { idx ->
            pcmSamples[idx] / 32768.0f
        }

        val rawText = synchronized(recognizerLock) {
            val stream = rec.createStream()
            try {
                stream.acceptWaveform(floatSamples, sampleRate)
                rec.decode(stream)
                rec.getResult(stream).text
            } finally {
                stream.release()
            }
        }
        val cleaned = tagCleaner.cleanSenseVoiceTranscript(rawText)
        val elapsed = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
        LocalAsrTranscribeResult.Success(cleaned, elapsed)
    }

    private fun ensureRecognizer(context: Context): OfflineRecognizer? {
        recognizer?.let { return it }
        synchronized(recognizerLock) {
            recognizer?.let { return it }
            val status = inspectModelFiles(context)
            if (!status.isReady) return null

            val dir = modelDirectory(context)
            val modelPath = File(dir, MODEL_FILE_NAME).absolutePath
            val tokensPath = File(dir, TOKENS_FILE_NAME).absolutePath
            val threads = min(4, (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2))

            val modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = modelPath,
                    language = "zh",
                    useInverseTextNormalization = true
                ),
                tokens = tokensPath,
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = modelConfig,
                decodingMethod = "greedy_search"
            )
            return try {
                OfflineRecognizer(assetManager = null, config = config).also {
                    recognizer = it
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    private suspend fun downloadSingleFile(
        url: String,
        destFile: File,
        minBytes: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "LocalPilot-Android/1.0")
            .get()
            .build()

        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("下载失败 HTTP ${response.code}")
            }
            val body = response.body ?: throw IllegalStateException("下载响应体为空")
            val total = body.contentLength()
            val buffer = ByteArray(32 * 1024)
            var downloaded = 0L
            var lastReportMs = 0L

            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastReportMs >= 160L) {
                            lastReportMs = now
                            onProgress(downloaded, total)
                        }
                    }
                    output.flush()
                }
            }
            if (downloaded < minBytes) {
                throw IllegalStateException("下载文件过小 (${downloaded / 1024} KB)，可能网络中断或镜像受限")
            }
            onProgress(downloaded, total)
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx).orEmpty()
            }
        }
        return uri.lastPathSegment.orEmpty()
    }
}
