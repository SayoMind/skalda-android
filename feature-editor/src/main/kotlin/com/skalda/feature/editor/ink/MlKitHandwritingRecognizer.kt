package com.skalda.feature.editor.ink

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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

    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private val recognizerCache = ConcurrentHashMap<String, DigitalInkRecognizer>()
    private val pipeline = InkSegmentationPipeline(this)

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
        runCatching { modelManager.isModelDownloaded(model).awaitResult() }.getOrDefault(false)
    }

    override suspend fun downloadModel(bcp47Tag: String): Result<Unit> = withContext(Dispatchers.IO) {
        val model = buildModel(bcp47Tag)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language tag: $bcp47Tag"))

        if (!isNetworkAvailable()) {
            updateSingleModelState(bcp47Tag, LanguageModelState.ERROR, "offline")
            return@withContext Result.failure(IllegalStateException("OFFLINE"))
        }

        updateSingleModelState(bcp47Tag, LanguageModelState.DOWNLOADING, null)
        val result = runCatching {
            modelManager.download(model, DownloadConditions.Builder().build()).awaitResult()
        }
        if (result.isSuccess) {
            updateSingleModelState(bcp47Tag, LanguageModelState.DOWNLOADED, null)
            Result.success(Unit)
        } else {
            val err = result.exceptionOrNull()?.message ?: "Download failed"
            updateSingleModelState(bcp47Tag, LanguageModelState.ERROR, err)
            Result.failure(result.exceptionOrNull() ?: IllegalStateException(err))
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
        val recognizer = getOrCreateRecognizer(bcp47Tag) ?: return@withContext emptyList()
        val inkBuilder = Ink.builder()
        for (s in strokes) {
            if (s.points.isEmpty()) continue
            val sb = Ink.Stroke.builder()
            for (pt in s.points) {
                sb.addPoint(Ink.Point.create(pt.x, pt.y, pt.timestampMs))
            }
            inkBuilder.addStroke(sb.build())
        }
        val ink = inkBuilder.build()
        if (ink.strokes.isEmpty()) return@withContext emptyList()

        val recContext = RecognitionContext.builder()
            .setWritingArea(WritingArea(writingAreaWidth, writingAreaHeight))
            .setPreContext(preContext)
            .build()

        runCatching {
            val result = recognizer.recognize(ink, recContext).awaitResult()
            result.candidates.map { c ->
                RecognitionCandidate(text = c.text, score = c.score)
            }
        }.getOrDefault(emptyList())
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
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(bcp47Tag) ?: return null
        DigitalInkRecognitionModel.builder(id).build()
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
