package com.skalda.feature.editor.ink

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import com.skalda.core.model.InkStroke
import com.skalda.core.model.SkaldaDiagnosticsLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Fully on-device offline ML Kit Digital Ink Recognition implementation wrapped behind [HandwritingRecognizer].
 * Zero handwriting strokes or text ever leave the user's device; language models are downloaded once
 * on explicit user request and cached offline locally.
 */
class MlKitHandwritingRecognizer(
    private val appContext: Context
) : HandwritingRecognizer, RawInkBackend {

    companion object {
        private const val TAG = "SkaldaInk"
    }

    private val logger = object : InkDiagnosticsLogger {
        override fun d(message: String) {
            Log.d(TAG, message)
        }
        override fun w(message: String, throwable: Throwable?) {
            SkaldaDiagnosticsLog.w(TAG, message, throwable)
            if (throwable != null) Log.w(TAG, message, throwable) else Log.w(TAG, message)
        }
        override fun e(message: String, throwable: Throwable?) {
            SkaldaDiagnosticsLog.e(TAG, message, throwable)
            if (throwable != null) Log.e(TAG, message, throwable) else Log.e(TAG, message)
        }
    }

    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private val recognizerCache = ConcurrentHashMap<String, DigitalInkRecognizer>()
    private val pipeline = InkSegmentationPipeline(this, logger)

    private val _modelsState = MutableStateFlow(
        InkLanguageRegistry.ALL.map { lang ->
            InkLanguageModelInfo(
                appLocaleTag = lang.appLocaleTag,
                bcp47Tag = lang.bcp47Tag,
                shortCode = lang.shortCode,
                nativeName = lang.nativeName,
                approxSizeMb = lang.approxSizeMb,
                state = LanguageModelState.NOT_DOWNLOADED
            )
        }
    )
    override val modelsState: StateFlow<List<InkLanguageModelInfo>> = _modelsState.asStateFlow()

    override suspend fun refreshModelStatuses() = withContext(Dispatchers.IO) {
        val updated = InkLanguageRegistry.ALL.map { lang ->
            val current = _modelsState.value.firstOrNull { it.bcp47Tag == lang.bcp47Tag }
            if (current?.state == LanguageModelState.DOWNLOADING) {
                current
            } else {
                val model = buildModel(lang.bcp47Tag)
                val state = if (model == null) {
                    LanguageModelState.UNSUPPORTED
                } else {
                    val downloaded = runCatching { modelManager.isModelDownloaded(model).awaitResult() }
                        .getOrDefault(false)
                    if (downloaded) LanguageModelState.DOWNLOADED else LanguageModelState.NOT_DOWNLOADED
                }
                InkLanguageModelInfo(
                    appLocaleTag = lang.appLocaleTag,
                    bcp47Tag = lang.bcp47Tag,
                    shortCode = lang.shortCode,
                    nativeName = lang.nativeName,
                    approxSizeMb = lang.approxSizeMb,
                    state = state
                )
            }
        }
        _modelsState.value = updated
    }

    override suspend fun isModelDownloaded(bcp47Tag: String): Boolean = withContext(Dispatchers.IO) {
        val model = buildModel(bcp47Tag) ?: return@withContext false
        val downloaded = try {
            modelManager.isModelDownloaded(model).awaitResult()
        } catch (exc: Throwable) {
            Log.e(TAG, "isModelDownloaded('$bcp47Tag') failed", exc)
            throw exc
        }
        Log.d(TAG, "isModelDownloaded('$bcp47Tag') -> $downloaded")
        downloaded
    }

    override suspend fun downloadModel(bcp47Tag: String): Result<Unit> = withContext(Dispatchers.IO) {
        val model = buildModel(bcp47Tag)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language tag: $bcp47Tag"))

        if (!isNetworkAvailable()) {
            Log.w(TAG, "downloadModel('$bcp47Tag') aborted: device is offline")
            SkaldaDiagnosticsLog.w(TAG, "ML Kit model '$bcp47Tag' download skipped: offline")
            updateSingleModelState(bcp47Tag, LanguageModelState.ERROR, "offline")
            return@withContext Result.failure(IllegalStateException("OFFLINE"))
        }

        Log.d(TAG, "Starting ML Kit Digital Ink model download for '$bcp47Tag'")
        SkaldaDiagnosticsLog.i(TAG, "ML Kit model download started: lang=$bcp47Tag")
        updateSingleModelState(bcp47Tag, LanguageModelState.DOWNLOADING, null)
        val result = runCatching {
            modelManager.download(model, DownloadConditions.Builder().build()).awaitResult()
        }
        if (result.isSuccess) {
            Log.d(TAG, "ML Kit Digital Ink model '$bcp47Tag' downloaded successfully")
            SkaldaDiagnosticsLog.i(TAG, "ML Kit model downloaded: lang=$bcp47Tag")
            updateSingleModelState(bcp47Tag, LanguageModelState.DOWNLOADED, null)
            Result.success(Unit)
        } else {
            val exc = result.exceptionOrNull()
            val err = exc?.message ?: "Download failed"
            Log.e(TAG, "ML Kit Digital Ink model '$bcp47Tag' download failed: $err", exc)
            SkaldaDiagnosticsLog.e(TAG, "ML Kit model download failed: lang=$bcp47Tag", exc)
            updateSingleModelState(bcp47Tag, LanguageModelState.ERROR, err)
            Result.failure(exc ?: IllegalStateException(err))
        }
    }

    override suspend fun deleteModel(bcp47Tag: String): Result<Unit> = withContext(Dispatchers.IO) {
        val model = buildModel(bcp47Tag)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language tag: $bcp47Tag"))
        recognizerCache.remove(bcp47Tag)?.close()
        val result = runCatching {
            modelManager.deleteDownloadedModel(model).awaitResult()
        }
        if (result.isSuccess) {
            updateSingleModelState(bcp47Tag, LanguageModelState.NOT_DOWNLOADED, null)
            Result.success(Unit)
        } else {
            Result.failure(result.exceptionOrNull() ?: IllegalStateException("Delete failed"))
        }
    }

    override suspend fun recognize(
        strokes: List<InkStroke>,
        primaryLanguageTag: String,
        secondaryLanguageTag: String?
    ): RecognitionOutput = withContext(Dispatchers.Default) {
        val primaryBcp = InkLanguageRegistry.mapToBcp47(primaryLanguageTag)
        val secondaryBcp = secondaryLanguageTag?.takeIf { it.isNotBlank() }?.let { InkLanguageRegistry.mapToBcp47(it) }
        pipeline.recognize(strokes, primaryBcp, secondaryBcp)
    }

    override suspend fun recognizeSegment(
        strokes: List<InkStroke>,
        bcp47Tag: String,
        writingAreaWidth: Float,
        writingAreaHeight: Float,
        preContext: String
    ): List<RecognitionCandidate> = withContext(Dispatchers.IO) {
        val recognizer = getOrCreateRecognizer(bcp47Tag)
            ?: throw IllegalStateException("Unsupported ML Kit language model: $bcp47Tag")

        val inkBuilder = Ink.builder()
        var totalPts = 0
        for (s in strokes) {
            if (s.points.isEmpty()) continue
            val sb = Ink.Stroke.builder()
            for (pt in s.points) {
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    sb.addPoint(Ink.Point.create(pt.x, pt.y, pt.timestampMs))
                    totalPts++
                }
            }
            val builtStroke = sb.build()
            if (builtStroke.points.isNotEmpty()) {
                inkBuilder.addStroke(builtStroke)
            }
        }
        val ink = inkBuilder.build()
        if (ink.strokes.isEmpty()) {
            Log.w(TAG, "recognizeSegment('$bcp47Tag'): built Ink has 0 strokes (input=${strokes.size})")
            return@withContext emptyList()
        }

        val safeW = writingAreaWidth.takeIf { it.isFinite() && it > 1f } ?: 400f
        val safeH = writingAreaHeight.takeIf { it.isFinite() && it > 1f } ?: 120f
        val recContext = RecognitionContext.builder()
            .setWritingArea(WritingArea(safeW, safeH))
            .setPreContext(preContext)
            .build()

        Log.d(
            TAG,
            "ML Kit recognizeSegment(lang=$bcp47Tag, strokes=${ink.strokes.size}, pts=$totalPts, area=${safeW.toInt()}x${safeH.toInt()}, preCtx='${preContext.take(16)}')"
        )
        try {
            val result = recognizer.recognize(ink, recContext).awaitResult()
            val mapped = result.candidates.map { c ->
                RecognitionCandidate(text = c.text, score = c.score)
            }
            Log.d(TAG, "ML Kit raw candidates($bcp47Tag): ${mapped.take(5).map { "${it.text}(${it.score})" }}")
            SkaldaDiagnosticsLog.i(TAG, "ML Kit recognize ok: lang=$bcp47Tag strokes=${ink.strokes.size} candidates=${mapped.size}")
            mapped
        } catch (exc: Throwable) {
            Log.e(TAG, "ML Kit recognize() threw for '$bcp47Tag': ${exc.message}", exc)
            SkaldaDiagnosticsLog.e(TAG, "ML Kit recognize error: lang=$bcp47Tag strokes=${ink.strokes.size}", exc)
            throw exc
        }
    }

    fun close() {
        recognizerCache.values.forEach { runCatching { it.close() } }
        recognizerCache.clear()
    }

    private fun getOrCreateRecognizer(bcp47Tag: String): DigitalInkRecognizer? {
        recognizerCache[bcp47Tag]?.let { return it }
        val model = buildModel(bcp47Tag) ?: return null
        val client = DigitalInkRecognition.getClient(
            DigitalInkRecognizerOptions.builder(model).build()
        )
        recognizerCache[bcp47Tag] = client
        return client
    }

    private fun buildModel(bcp47Tag: String): DigitalInkRecognitionModel? = runCatching {
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(bcp47Tag)
            ?: run {
                Log.w(TAG, "DigitalInkRecognitionModelIdentifier.fromLanguageTag('$bcp47Tag') returned null")
                return null
            }
        DigitalInkRecognitionModel.builder(id).build()
    }.onFailure { exc ->
        Log.e(TAG, "buildModel('$bcp47Tag') failed", exc)
    }.getOrNull()

    private fun updateSingleModelState(bcp47Tag: String, state: LanguageModelState, error: String?) {
        _modelsState.value = _modelsState.value.map { info ->
            if (info.bcp47Tag.equals(bcp47Tag, ignoreCase = true)) {
                info.copy(state = state, errorMessage = error)
            } else info
        }
    }

    private fun isNetworkAvailable(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { res ->
        if (cont.isActive) cont.resume(res)
    }
    addOnFailureListener { exc ->
        if (cont.isActive) cont.resumeWithException(exc)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}
