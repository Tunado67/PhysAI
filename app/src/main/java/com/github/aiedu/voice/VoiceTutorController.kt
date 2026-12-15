package com.github.aiedu.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.github.aiedu.data.InterruptedLectureContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.min
import kotlin.math.sqrt

enum class VoiceTutorMode(val label: String) {
    IDLE("Idle"),
    AI_SPEAKING("Speaking"),
    INTERRUPTED("Interrupted"),
    LISTENING("Listening"),
    THINKING("Thinking")
}

data class VoiceTutorUiState(
    val isOverlayOpen: Boolean = false,
    val mode: VoiceTutorMode = VoiceTutorMode.IDLE,
    val sentences: List<String> = emptyList(),
    val currentSentenceIndex: Int = 0,
    val currentSentence: String = "",
    val partialTranscript: String = "",
    val audioLevel: Float = 0f,
    val handsFreeBargeIn: Boolean = true,
    val ttsReady: Boolean = false,
    val ttsInitFailed: Boolean = false,
    val vietnameseVoiceMissing: Boolean = false,
    val ttsDiagnosticMessage: String? = null,
    val activeSpeakingMessageId: Long? = null,
    val interruptedContext: InterruptedLectureContext? = null,
    val statusHint: String = "Nhấn Mic hoặc Bắt đầu giảng bài thoại",
    val hasMicPermission: Boolean = false
)

class VoiceTutorController(
    context: Context,
    private val onUtteranceCaptured: (text: String, interruptedContext: InterruptedLectureContext?) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val speechAudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val audioFocusRequest: AudioFocusRequest = AudioFocusRequest.Builder(
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    )
        .setAudioAttributes(speechAudioAttributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                mainHandler.post { stopSpeakingOnly() }
            }
        }
        .build()

    private val _state = MutableStateFlow(
        VoiceTutorUiState(hasMicPermission = checkMicPermission())
    )
    val state: StateFlow<VoiceTutorUiState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var vadJob: Job? = null
    private var speakingPulseJob: Job? = null
    private var currentUtteranceBatchId: String = ""
    private var autoListenAfterSpeech: Boolean = false
    private var pendingSpeakAction: (() -> Unit)? = null
    private var hasAudioFocus: Boolean = false

    init {
        initTts()
    }

    fun checkMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun onPermissionResult(granted: Boolean) {
        _state.update {
            it.copy(
                hasMicPermission = granted,
                statusHint = if (granted) {
                    "Đã cấp quyền micro • Có thể ngắt lời bằng giọng nói hoặc chạm"
                } else {
                    "Chưa có quyền micro • Bạn vẫn có thể chạm ngắt lời hoặc nhập văn bản"
                }
            )
        }
    }

    fun dismissTtsWarning() {
        _state.update { it.copy(ttsDiagnosticMessage = null) }
    }

    fun buildInstallTtsDataIntent(): Intent =
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun initTts() {
        runCatching { tts?.shutdown() }
        tts = TextToSpeech(appContext) { status ->
            mainHandler.post {
                if (status != TextToSpeech.SUCCESS) {
                    _state.update {
                        it.copy(
                            ttsReady = false,
                            ttsInitFailed = true,
                            ttsDiagnosticMessage = "Không khởi tạo được bộ đọc Text-to-Speech trên thiết bị. Hãy kiểm tra dịch vụ Google Speech/TTS trong Cài đặt."
                        )
                    }
                    pendingSpeakAction?.invoke()
                    pendingSpeakAction = null
                    return@post
                }

                val engine = tts ?: return@post
                engine.setAudioAttributes(speechAudioAttributes)
                engine.setSpeechRate(1.0f)

                val viVn = Locale.forLanguageTag("vi-VN")
                val vi = Locale.forLanguageTag("vi")
                val viVnAvail = engine.isLanguageAvailable(viVn)
                val viAvail = engine.isLanguageAvailable(vi)

                var viMissing = false
                var diagMsg: String? = null

                when {
                    viVnAvail >= TextToSpeech.LANG_AVAILABLE -> {
                        engine.language = viVn
                    }
                    viAvail >= TextToSpeech.LANG_AVAILABLE -> {
                        engine.language = vi
                    }
                    else -> {
                        viMissing = true
                        val fallbackLocale = Locale.getDefault().takeIf {
                            engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE
                        } ?: Locale.US
                        engine.language = fallbackLocale
                        diagMsg = "Thiết bị chưa cài gói giọng nói Tiếng Việt (vi-VN); đang dùng giọng mặc định (${fallbackLocale.displayLanguage})."
                    }
                }

                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post {
                            if (!utteranceId.orEmpty().startsWith(currentUtteranceBatchId)) return@post
                            val idx = utteranceId?.substringAfterLast(":")?.toIntOrNull() ?: 0
                            _state.update { st ->
                                st.copy(
                                    mode = VoiceTutorMode.AI_SPEAKING,
                                    currentSentenceIndex = idx,
                                    currentSentence = st.sentences.getOrElse(idx) { "" },
                                    statusHint = "Đang giảng câu ${idx + 1}/${st.sentences.size} • Nói hoặc chạm để ngắt lời"
                                )
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post {
                            handleSentenceDone(utteranceId)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post {
                            handleSentenceError(utteranceId)
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post {
                            handleSentenceError(utteranceId, errorCode)
                        }
                    }
                })

                _state.update {
                    it.copy(
                        ttsReady = true,
                        ttsInitFailed = false,
                        vietnameseVoiceMissing = viMissing,
                        ttsDiagnosticMessage = diagMsg
                    )
                }

                pendingSpeakAction?.invoke()
                pendingSpeakAction = null
            }
        }
    }

    private fun handleSentenceDone(utteranceId: String?) {
        if (!utteranceId.orEmpty().startsWith(currentUtteranceBatchId)) return
        val st = _state.value
        if (st.mode != VoiceTutorMode.AI_SPEAKING) return

        val nextIdx = st.currentSentenceIndex + 1
        if (nextIdx < st.sentences.size) {
            speakSentenceAt(nextIdx)
        } else {
            stopVad()
            stopSpeakingPulse()
            abandonAudioFocus()
            _state.update {
                it.copy(
                    mode = VoiceTutorMode.IDLE,
                    activeSpeakingMessageId = null,
                    audioLevel = 0f,
                    statusHint = "Đã giảng xong bước này • Hỏi tiếp hoặc nhấn Mic để trả lời"
                )
            }
            if (autoListenAfterSpeech && st.isOverlayOpen && checkMicPermission()) {
                startListeningInternal(interruptedContext = null)
            }
        }
    }

    private fun handleSentenceError(utteranceId: String?, errorCode: Int? = null) {
        if (!utteranceId.orEmpty().startsWith(currentUtteranceBatchId)) return
        _state.update {
            it.copy(
                ttsDiagnosticMessage = "Lỗi phát âm TTS${errorCode?.let { c -> " (mã $c)" } ?: ""}. Đang chuyển sang hiển thị câu tiếp theo."
            )
        }
        handleSentenceDone(utteranceId)
    }

    fun openOverlay(initialTextToSpeak: String? = null) {
        _state.update {
            it.copy(
                isOverlayOpen = true,
                hasMicPermission = checkMicPermission()
            )
        }
        if (!initialTextToSpeak.isNullOrBlank()) {
            startLecture(initialTextToSpeak, autoListenOnFinish = false)
        }
    }

    fun closeOverlay() {
        pendingSpeakAction = null
        stopAllAudio()
        _state.update {
            it.copy(
                isOverlayOpen = false,
                mode = VoiceTutorMode.IDLE,
                activeSpeakingMessageId = null,
                partialTranscript = "",
                audioLevel = 0f
            )
        }
    }

    fun toggleHandsFreeBargeIn(enabled: Boolean) {
        _state.update { it.copy(handsFreeBargeIn = enabled) }
        if (!enabled) {
            stopVad()
        } else if (_state.value.mode == VoiceTutorMode.AI_SPEAKING) {
            startVadMonitor()
        }
    }

    fun toggleSpeakMessage(messageId: Long, rawText: String) {
        val current = _state.value
        if (current.mode == VoiceTutorMode.AI_SPEAKING && current.activeSpeakingMessageId == messageId) {
            stopSpeakingOnly()
            return
        }
        val sentences = splitIntoSentences(rawText)
        if (sentences.isEmpty()) return

        val startBlock = {
            autoListenAfterSpeech = false
            currentUtteranceBatchId = UUID.randomUUID().toString()
            _state.update {
                it.copy(
                    mode = VoiceTutorMode.AI_SPEAKING,
                    sentences = sentences,
                    currentSentenceIndex = 0,
                    currentSentence = sentences.first(),
                    activeSpeakingMessageId = messageId,
                    interruptedContext = null,
                    partialTranscript = "",
                    statusHint = "Đang đọc câu 1/${sentences.size}"
                )
            }
            requestAudioFocus()
            speakSentenceAt(0)
            startSpeakingPulse()
        }

        if (!current.ttsReady && !current.ttsInitFailed) {
            pendingSpeakAction = startBlock
            _state.update { it.copy(statusHint = "Đang khởi tạo bộ đọc giọng nói…") }
        } else {
            startBlock()
        }
    }

    fun startLecture(rawText: String, autoListenOnFinish: Boolean = true) {
        stopListeningInternal()
        val sentences = splitIntoSentences(rawText)
        if (sentences.isEmpty()) return

        val startBlock = {
            autoListenAfterSpeech = autoListenOnFinish
            currentUtteranceBatchId = UUID.randomUUID().toString()
            _state.update {
                it.copy(
                    mode = VoiceTutorMode.AI_SPEAKING,
                    sentences = sentences,
                    currentSentenceIndex = 0,
                    currentSentence = sentences.first(),
                    activeSpeakingMessageId = null,
                    interruptedContext = null,
                    partialTranscript = "",
                    statusHint = "Đang giảng câu 1/${sentences.size} • Nói hoặc chạm để ngắt lời"
                )
            }
            requestAudioFocus()
            speakSentenceAt(0)
            startSpeakingPulse()
            if (_state.value.handsFreeBargeIn && _state.value.isOverlayOpen && checkMicPermission()) {
                startVadMonitor()
            }
        }

        val current = _state.value
        if (!current.ttsReady && !current.ttsInitFailed) {
            pendingSpeakAction = startBlock
            _state.update { it.copy(statusHint = "Đang khởi tạo bộ đọc giọng nói…") }
        } else {
            startBlock()
        }
    }

    /**
     * Immediate Barge-In:
     * Stops TTS mid-sentence, records exact interrupted context, and opens STT listening.
     */
    fun interruptAndListen() {
        pendingSpeakAction = null
        val st = _state.value
        val interruptedCtx = if (st.mode == VoiceTutorMode.AI_SPEAKING && st.sentences.isNotEmpty()) {
            val idx = st.currentSentenceIndex.coerceIn(0, st.sentences.lastIndex)
            InterruptedLectureContext(
                interruptedSentence = st.sentences[idx],
                spokenSoFar = st.sentences.take(idx + 1).joinToString(" "),
                remainingText = st.sentences.drop(idx + 1).joinToString(" ")
            )
        } else {
            null
        }

        stopSpeakingOnly()
        _state.update {
            it.copy(
                mode = if (interruptedCtx != null) VoiceTutorMode.INTERRUPTED else VoiceTutorMode.IDLE,
                interruptedContext = interruptedCtx,
                partialTranscript = "",
                statusHint = if (interruptedCtx != null) {
                    "Đã ngắt lời • Mời em đặt câu hỏi ngay"
                } else {
                    "Đang chuẩn bị nghe câu trả lời…"
                }
            )
        }

        if (checkMicPermission()) {
            startListeningInternal(interruptedCtx)
        } else {
            _state.update {
                it.copy(
                    mode = if (interruptedCtx != null) VoiceTutorMode.INTERRUPTED else VoiceTutorMode.IDLE,
                    statusHint = "Cần quyền micro để nghe giọng nói (hoặc nhập câu hỏi bên dưới)"
                )
            }
        }
    }

    fun resumeRemainingLecture() {
        val ctx = _state.value.interruptedContext
        if (ctx != null && ctx.remainingText.isNotBlank()) {
            startLecture(ctx.remainingText, autoListenOnFinish = true)
        }
    }

    fun submitManualOverlayQuestion(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        val ctx = _state.value.interruptedContext
        stopAllAudio()
        _state.update {
            it.copy(
                mode = VoiceTutorMode.THINKING,
                partialTranscript = trimmed,
                statusHint = "Gia sư đang phân tích…"
            )
        }
        onUtteranceCaptured(trimmed, ctx)
    }

    fun setThinkingState() {
        stopAllAudio()
        _state.update {
            it.copy(
                mode = VoiceTutorMode.THINKING,
                audioLevel = 0.15f,
                statusHint = "Đang suy nghĩ phản hồi Socratic…"
            )
        }
    }

    fun stopListeningAndSubmitPartial() {
        val partial = _state.value.partialTranscript.trim()
        val ctx = _state.value.interruptedContext
        stopListeningInternal()
        if (partial.isNotEmpty()) {
            _state.update { it.copy(mode = VoiceTutorMode.THINKING, statusHint = "Đang phân tích…") }
            onUtteranceCaptured(partial, ctx)
        } else {
            _state.update {
                it.copy(
                    mode = VoiceTutorMode.IDLE,
                    audioLevel = 0f,
                    statusHint = "Chưa nghe rõ, em thử nói lại nhé"
                )
            }
        }
    }

    fun stopAllAudio() {
        pendingSpeakAction = null
        stopSpeakingOnly()
        stopListeningInternal()
    }

    private fun stopSpeakingOnly() {
        currentUtteranceBatchId = UUID.randomUUID().toString()
        stopVad()
        stopSpeakingPulse()
        runCatching { tts?.stop() }
        abandonAudioFocus()
        _state.update {
            it.copy(
                activeSpeakingMessageId = null,
                audioLevel = 0f,
                mode = if (it.mode == VoiceTutorMode.AI_SPEAKING) VoiceTutorMode.IDLE else it.mode
            )
        }
    }

    private fun requestAudioFocus() {
        if (!hasAudioFocus) {
            val result = audioManager.requestAudioFocus(audioFocusRequest)
            hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (hasAudioFocus) {
            runCatching { audioManager.abandonAudioFocusRequest(audioFocusRequest) }
            hasAudioFocus = false
        }
    }

    private fun speakSentenceAt(index: Int) {
        val st = _state.value
        val sentence = st.sentences.getOrNull(index) ?: return
        val spokenText = prepareForSpeech(sentence)
        val utteranceId = "$currentUtteranceBatchId:$index"
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val engine = tts
        if (engine != null && st.ttsReady) {
            val speakResult = engine.speak(spokenText, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            if (speakResult == TextToSpeech.ERROR) {
                _state.update {
                    it.copy(
                        ttsDiagnosticMessage = "Không thể phát âm câu này qua TextToSpeech. Hãy kiểm tra âm lượng Media hoặc cài đặt TTS."
                    )
                }
                fallbackCadenceSentence(index, sentence, utteranceId)
            }
        } else {
            fallbackCadenceSentence(index, sentence, utteranceId)
        }
    }

    private fun fallbackCadenceSentence(index: Int, sentence: String, utteranceId: String) {
        scope.launch {
            val snapBatch = currentUtteranceBatchId
            _state.update { st ->
                st.copy(
                    currentSentenceIndex = index,
                    currentSentence = sentence,
                    statusHint = "Đang hiển thị câu ${index + 1}/${st.sentences.size} (TTS chưa sẵn sàng)"
                )
            }
            delay(2400L)
            if (currentUtteranceBatchId == snapBatch && _state.value.mode == VoiceTutorMode.AI_SPEAKING) {
                handleSentenceDone(utteranceId)
            }
        }
    }

    private fun startSpeakingPulse() {
        speakingPulseJob?.cancel()
        speakingPulseJob = scope.launch {
            var phase = 0f
            while (isActive && _state.value.mode == VoiceTutorMode.AI_SPEAKING) {
                phase += 0.35f
                val level = 0.35f + 0.35f * kotlin.math.abs(kotlin.math.sin(phase))
                _state.update { it.copy(audioLevel = level) }
                delay(90L)
            }
        }
    }

    private fun stopSpeakingPulse() {
        speakingPulseJob?.cancel()
        speakingPulseJob = null
    }

    private fun startVadMonitor() {
        vadJob?.cancel()
        vadJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return@launch

            var recorder: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            try {
                // VOICE_RECOGNITION avoids switching the device into in-call earpiece routing
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    return@launch
                }
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                recorder.startRecording()

                val buffer = ShortArray(minBuf / 2)
                var warmupSamples = 0
                var baseline = 0.06f
                var sustainedSpeechFrames = 0

                while (isActive && _state.value.mode == VoiceTutorMode.AI_SPEAKING) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        var sum = 0.0
                        for (i in 0 until read) {
                            val s = buffer[i].toDouble() / 32768.0
                            sum += s * s
                        }
                        val rms = sqrt(sum / read).toFloat()
                        warmupSamples++
                        if (warmupSamples <= 10) {
                            baseline = (baseline * 0.6f) + (rms * 0.4f)
                        } else {
                            val threshold = maxOf(0.24f, baseline * 2.6f)
                            if (rms > threshold) {
                                sustainedSpeechFrames++
                                if (sustainedSpeechFrames >= 3) {
                                    mainHandler.post {
                                        if (_state.value.mode == VoiceTutorMode.AI_SPEAKING) {
                                            interruptAndListen()
                                        }
                                    }
                                    break
                                }
                            } else {
                                sustainedSpeechFrames = 0
                            }
                        }
                    }
                    delay(50L)
                }
            } catch (_: SecurityException) {
                // Mic permission revoked mid-session
            } catch (_: Exception) {
                // Emulator or hardware without AudioRecord support; tap-to-interrupt remains active
            } finally {
                runCatching { aec?.release() }
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
            }
        }
    }

    private fun stopVad() {
        vadJob?.cancel()
        vadJob = null
    }

    private fun startListeningInternal(interruptedContext: InterruptedLectureContext?) {
        mainHandler.post {
            stopListeningInternal()
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                _state.update {
                    it.copy(
                        mode = if (interruptedContext != null) VoiceTutorMode.INTERRUPTED else VoiceTutorMode.IDLE,
                        statusHint = "Thiết bị chưa cài dịch vụ nhận dạng giọng nói — hãy nhập trực tiếp bên dưới"
                    )
                }
                return@post
            }

            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.update { it.copy(mode = VoiceTutorMode.LISTENING, audioLevel = 0.15f) }
                }

                override fun onBeginningOfSpeech() {
                    _state.update { it.copy(statusHint = "Đang ghi nhận giọng nói của em…") }
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
                    _state.update { it.copy(audioLevel = norm) }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _state.update { it.copy(statusHint = "Đang xử lí câu nói…", audioLevel = 0.1f) }
                }

                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Chưa nghe rõ — nhấn Mic để nói lại hoặc gõ bên dưới"
                        else -> "Không thể nhận dạng giọng nói (mã $error) — thử lại hoặc gõ bên dưới"
                    }
                    _state.update {
                        it.copy(mode = VoiceTutorMode.IDLE, audioLevel = 0f, statusHint = msg)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (text.isNotEmpty()) {
                        _state.update {
                            it.copy(
                                mode = VoiceTutorMode.THINKING,
                                partialTranscript = text,
                                audioLevel = 0.1f,
                                statusHint = "Gia sư đang trả lời…"
                            )
                        }
                        onUtteranceCaptured(text, interruptedContext)
                    } else {
                        _state.update {
                            it.copy(mode = VoiceTutorMode.IDLE, audioLevel = 0f, statusHint = "Chưa nghe rõ, em thử lại nhé")
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        _state.update { it.copy(partialTranscript = partial) }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            _state.update { it.copy(mode = VoiceTutorMode.LISTENING, partialTranscript = "") }
            recognizer.startListening(intent)
        }
    }

    private fun stopListeningInternal() {
        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    fun release() {
        pendingSpeakAction = null
        stopAllAudio()
        runCatching { tts?.shutdown() }
        tts = null
    }

    companion object {
        fun splitIntoSentences(rawText: String): List<String> {
            val cleaned = rawText
                .replace("**", "")
                .replace("`", "")
                .replace("*", "")
                .trim()
            if (cleaned.isEmpty()) return emptyList()

            val rawParts = cleaned
                .split(Regex("""(?<=[.!?;])\s+|\n+"""))
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            val merged = mutableListOf<String>()
            for (part in rawParts) {
                if (merged.isNotEmpty() && merged.last().length < 22) {
                    merged[merged.lastIndex] = "${merged.last()} $part"
                } else {
                    merged += part
                }
            }
            return merged.map { it.take(min(it.length, 240)) }
        }

        fun prepareForSpeech(sentence: String): String {
            return sentence
                .replace("J/(kg·K)", " jun trên kilôgam nhân ken vin ")
                .replace("J/kg", " jun trên kilôgam ")
                .replace("ΔU", "độ biến thiên nội năng đen ta U")
                .replace("Δt", "độ biến thiên nhiệt độ đen ta t")
                .replace("ΔT", "độ biến thiên nhiệt độ đen ta T")
                .replace("ΔΦ", "độ biến thiên từ thông đen ta phi")
                .replace("ΔP", "công suất hao phí đen ta P")
                .replace("Δm", "độ hụt khối đen ta m")
                .replace("ΔE", "năng lượng đen ta E")
                .replace("°C", " độ C")
                .replace("cm²", " xen ti mét vuông ")
                .replace("m²", " mét vuông ")
                .replace("²", " bình phương ")
                .replace("³", " lập phương ")
                .replace("⁵", " mũ năm ")
                .replace("₀", " không ")
                .replace("₁", " một ")
                .replace("₂", " hai ")
                .replace("√", " căn bậc hai ")
                .replace("λ", "lam đa")
                .replace("Φ", "từ thông phi")
                .replace("μ", "mật độ phân tử muy")
                .replace("→", " suy ra ")
                .replace("−", " trừ ")
                .replace("·", " nhân ")
                .replace("×", " nhân ")
                .replace("=", " bằng ")
        }
    }
}
