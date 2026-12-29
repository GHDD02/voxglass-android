package com.voxglass.app.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.voxglass.app.MainActivity
import com.voxglass.app.R
import com.voxglass.app.data.TranscriptSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class CaptureChunk(
    val pcm16k: FloatArray,
    val rms: Float,
    val elapsedSec: Float
)

data class CaptureStatus(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val source: TranscriptSource = TranscriptSource.MICROPHONE,
    val elapsedSec: Float = 0f,
    val wavPath: String? = null,
    val error: String? = null
)

private data class CaptureAudioConfig(
    val record: AudioRecord?,
    val isFloat: Boolean,
    val sampleRate: Int,
    val channels: Int
)

/**
 * Android 14/15 compliant foreground capture service supporting Microphone and System Audio
 * (AudioPlaybackCapture via MediaProjection on API 29+).
 * Includes optional hardware NoiseSuppressor (MIC), stereo Mid-Side cinema dialogue extraction
 * (SYSTEM), and real-time native C DSP (85 Hz HPF + soft compressor + tanh limiter).
 */
class LiveCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessionToken = AtomicLong(0L)
    private var captureJob: Job? = null
    private var consumerJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var mediaProjection: MediaProjection? = null
    private var wavWriter: WavWriter? = null

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var running: Boolean = false

    private var activeSource: TranscriptSource = TranscriptSource.MICROPHONE
    private var totalSamplesCaptured: Long = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureInternal(notifyError = null)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_START_MIC -> {
                    val dspEnabled = intent.getBooleanExtra(EXTRA_DSP_ENABLED, true)
                    val micNsEnabled = intent.getBooleanExtra(EXTRA_MIC_NS_ENABLED, true)
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        _status.value = CaptureStatus(isRunning = false, error = "Нет разрешения на микрофон")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    startForegroundWithType(
                        source = TranscriptSource.MICROPHONE,
                        fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        } else {
                            0
                        }
                    )
                    startAudioLoop(TranscriptSource.MICROPHONE, null, dspEnabled, micNsEnabled)
                }

                ACTION_START_SYSTEM -> {
                    val dspEnabled = intent.getBooleanExtra(EXTRA_DSP_ENABLED, true)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        _status.value = CaptureStatus(isRunning = false, error = "Захват системного звука требует Android 10+")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        _status.value = CaptureStatus(isRunning = false, error = "Нет разрешения RECORD_AUDIO")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                    val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                    }
                    if (resultCode != Activity.RESULT_OK || data == null) {
                        _status.value = CaptureStatus(isRunning = false, error = "Разрешение на захват звука не предоставлено")
                        stopSelf()
                        return START_NOT_STICKY
                    }

                    // Android 14/15 requirement: startForeground(MEDIA_PROJECTION) strictly AFTER consent and BEFORE getMediaProjection.
                    startForegroundWithType(
                        source = TranscriptSource.SYSTEM,
                        fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                        } else {
                            0
                        }
                    )

                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = mpm.getMediaProjection(resultCode, data)
                    if (projection == null) {
                        _status.value = CaptureStatus(isRunning = false, error = "Не удалось получить сессию MediaProjection")
                        stopForegroundAndSelf()
                        return START_NOT_STICKY
                    }
                    projection.registerCallback(projectionCallback, null)
                    mediaProjection = projection
                    startAudioLoop(TranscriptSource.SYSTEM, projection, dspEnabled, micNsEnabled = false)
                }

                ACTION_PAUSE -> {
                    if (running) {
                        paused = true
                        _status.value = _status.value.copy(isPaused = true)
                        updateNotification()
                    }
                }

                ACTION_RESUME -> {
                    if (running) {
                        paused = false
                        _status.value = _status.value.copy(isPaused = false)
                        updateNotification()
                    }
                }

                ACTION_STOP -> {
                    stopCaptureInternal(notifyError = null)
                }
            }
        } catch (t: Throwable) {
            running = false
            _status.value = CaptureStatus(
                isRunning = false,
                error = t.message ?: "Ошибка запуска записи"
            )
            stopForegroundAndSelf()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithType(source: TranscriptSource, fgsType: Int) {
        activeSource = source
        val notification = buildNotification(source, isPaused = false)
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    @SuppressLint("MissingPermission")
    private fun startAudioLoop(
        source: TranscriptSource,
        projection: MediaProjection?,
        dspEnabled: Boolean,
        micNsEnabled: Boolean
    ) {
        sessionToken.incrementAndGet()
        stopCaptureJobsImmediately()
        paused = false
        running = true
        totalSamplesCaptured = 0L

        val recDir = File(filesDir, "recordings").apply { mkdirs() }
        val wavFile = File(recDir, "voxglass_${System.currentTimeMillis()}.wav")
        wavWriter = runCatching { WavWriter(wavFile, 16_000) }.getOrNull()

        val cfg = createAudioRecord(source, projection, preferStereo = (source == TranscriptSource.SYSTEM && dspEnabled))
        val record = cfg.record
        if (record == null) {
            running = false
            runCatching { wavWriter?.close() }
            wavWriter = null
            _status.value = CaptureStatus(isRunning = false, error = "Не удалось открыть аудиопоток")
            stopForegroundAndSelf()
            return
        }

        audioRecord = record
        if (source == TranscriptSource.MICROPHONE && micNsEnabled && NoiseSuppressor.isAvailable()) {
            noiseSuppressor = runCatching {
                NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        }

        _status.value = CaptureStatus(
            isRunning = true,
            isPaused = false,
            source = source,
            elapsedSec = 0f,
            wavPath = wavWriter?.file?.absolutePath,
            error = null
        )

        val chunkChannel = Channel<CaptureChunk>(capacity = 256)
        consumerJob = serviceScope.launch {
            for (c in chunkChannel) {
                _chunks.emit(c)
            }
        }

        val myToken = sessionToken.get()
        captureJob = serviceScope.launch(Dispatchers.IO) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var dspHandle = 0L
            try {
                if (dspEnabled) {
                    runCatching {
                        NativeBridge.ensureLoaded()
                        dspHandle = NativeBridge.nativeDspCreate()
                    }
                }
                record.startRecording()
                val actualSampleRate = cfg.sampleRate
                val channels = cfg.channels
                val isFloat = cfg.isFloat
                val chunkFrames = (actualSampleRate / 10).coerceAtLeast(1_600) // ~100 ms
                val chunkSamples = chunkFrames * channels
                val floatBuf = FloatArray(chunkSamples)
                val shortBuf = ShortArray(chunkSamples)
                var lastNotifSec = -1
                var agcGain = 1.0f
                var remainder = FloatArray(0)
                var stereoCarry: Float? = null

                while (isActive && running && sessionToken.get() == myToken) {
                    val readCount = if (isFloat) {
                        record.read(floatBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    } else {
                        record.read(shortBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    }
                    if (readCount < 0) {
                        if (running && sessionToken.get() == myToken) {
                            _status.value = _status.value.copy(
                                error = "Аудиопоток прерван системой (код $readCount)"
                            )
                        }
                        break
                    }
                    if (readCount == 0) {
                        if (!running) break
                        continue
                    }
                    if (paused) continue

                    val rawMono = if (channels == 2) {
                        val carryOffset = if (stereoCarry != null) 1 else 0
                        val totalInterleaved = readCount + carryOffset
                        val frames = totalInterleaved / 2
                        if (frames == 0) {
                            stereoCarry = if (isFloat) floatBuf[0].coerceIn(-1f, 1f) else (shortBuf[0] / 32768f).coerceIn(-1f, 1f)
                            continue
                        }
                        val interleaved = FloatArray(frames * 2)
                        var dst = 0
                        stereoCarry?.let {
                            interleaved[dst++] = it
                            stereoCarry = null
                        }
                        val copyCount = frames * 2 - carryOffset
                        if (isFloat) {
                            for (i in 0 until copyCount) interleaved[dst++] = floatBuf[i].coerceIn(-1f, 1f)
                        } else {
                            for (i in 0 until copyCount) interleaved[dst++] = (shortBuf[i] / 32768f).coerceIn(-1f, 1f)
                        }
                        if (copyCount < readCount) {
                            stereoCarry = if (isFloat) {
                                floatBuf[copyCount].coerceIn(-1f, 1f)
                            } else {
                                (shortBuf[copyCount] / 32768f).coerceIn(-1f, 1f)
                            }
                        }

                        if (dspHandle != 0L) {
                            NativeBridge.nativeDspStereoToMonoCinema(dspHandle, interleaved, frames, actualSampleRate)
                        } else {
                            FloatArray(frames) { i ->
                                (0.5f * (interleaved[2 * i] + interleaved[2 * i + 1])).coerceIn(-1f, 1f)
                            }
                        }
                    } else {
                        if (isFloat) {
                            FloatArray(readCount) { i -> floatBuf[i].coerceIn(-1f, 1f) }
                        } else {
                            FloatArray(readCount) { i -> (shortBuf[i] / 32768f).coerceIn(-1f, 1f) }
                        }
                    }

                    val pcm16k = if (actualSampleRate == 16_000) {
                        rawMono
                    } else {
                        val combined = if (remainder.isEmpty()) {
                            rawMono
                        } else {
                            FloatArray(remainder.size + rawMono.size).also {
                                remainder.copyInto(it, 0)
                                rawMono.copyInto(it, remainder.size)
                            }
                        }
                        val (toProcess, left) = splitForCleanResample(combined, actualSampleRate)
                        remainder = left
                        if (toProcess.isEmpty()) continue
                        AudioResampler.resampleTo16k(toProcess, actualSampleRate)
                    }
                    if (pcm16k.isEmpty()) continue

                    val outPcm = if (dspHandle != 0L) {
                        NativeBridge.nativeDspProcessMono(
                            dspHandle = dspHandle,
                            pcm = pcm16k,
                            offset = 0,
                            length = pcm16k.size,
                            cinemaMode = (source == TranscriptSource.SYSTEM)
                        )
                        pcm16k
                    } else {
                        var sumSqRaw = 0.0
                        for (v in pcm16k) sumSqRaw += v * v
                        val rawRms = sqrt(sumSqRaw / pcm16k.size).toFloat()
                        val targetGain = if (rawRms > 0.003f && rawRms < 0.08f) {
                            (0.11f / rawRms).coerceIn(1.0f, 4.0f)
                        } else {
                            1.0f
                        }
                        agcGain = agcGain * 0.7f + targetGain * 0.3f
                        if (agcGain > 1.05f) {
                            FloatArray(pcm16k.size) { i -> (pcm16k[i] * agcGain).coerceIn(-1f, 1f) }
                        } else {
                            pcm16k
                        }
                    }

                    var sumSq = 0.0
                    for (v in outPcm) sumSq += v * v
                    val finalRms = sqrt(sumSq / outPcm.size).toFloat().coerceIn(0f, 1f)

                    wavWriter?.writeFloatSamples(outPcm)
                    totalSamplesCaptured += outPcm.size
                    val elapsedSec = totalSamplesCaptured / 16_000f

                    chunkChannel.trySend(CaptureChunk(outPcm, finalRms, elapsedSec))
                    _status.value = _status.value.copy(elapsedSec = elapsedSec)

                    val secInt = elapsedSec.toInt()
                    if (secInt != lastNotifSec && secInt % 2 == 0) {
                        lastNotifSec = secInt
                        updateNotification()
                    }
                }
            } catch (t: Throwable) {
                if (running && sessionToken.get() == myToken) {
                    _status.value = _status.value.copy(error = t.message ?: "Ошибка захвата аудио")
                }
            } finally {
                if (dspHandle != 0L) {
                    runCatching { NativeBridge.nativeDspFree(dspHandle) }
                }
                chunkChannel.close()
            }
        }
    }

    private fun splitForCleanResample(samples: FloatArray, srcRate: Int): Pair<FloatArray, FloatArray> {
        val factor = when (srcRate) {
            48_000 -> 3
            32_000 -> 2
            else -> return samples to FloatArray(0)
        }
        val usable = (samples.size / factor) * factor
        if (usable == samples.size) return samples to FloatArray(0)
        if (usable == 0) return FloatArray(0) to samples
        return samples.copyOfRange(0, usable) to samples.copyOfRange(usable, samples.size)
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        source: TranscriptSource,
        projection: MediaProjection?,
        preferStereo: Boolean
    ): CaptureAudioConfig {
        fun tryBuild(audioSource: Int?, sampleRate: Int, encoding: Int, channelConfig: Int): AudioRecord? {
            return runCatching {
                val minBytes = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
                if (minBytes <= 0) return@runCatching null
                val channels = if (channelConfig == AudioFormat.CHANNEL_IN_STEREO) 2 else 1
                val bytesPerSample = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                val bufferBytes = maxOf(minBytes * 2, sampleRate * channels * bytesPerSample / 2)
                val format = AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelConfig)
                    .build()
                val builder = AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)

                if (source == TranscriptSource.SYSTEM && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && projection != null) {
                    val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                    builder.setAudioPlaybackCaptureConfig(config)
                } else {
                    builder.setAudioSource(audioSource ?: MediaRecorder.AudioSource.MIC)
                }

                val ar = builder.build()
                if (ar.state == AudioRecord.STATE_INITIALIZED) ar else {
                    ar.release()
                    null
                }
            }.getOrNull()
        }

        if (source == TranscriptSource.SYSTEM) {
            if (preferStereo) {
                val stereoRates = intArrayOf(48_000, 44_100, 16_000)
                for (rate in stereoRates) {
                    tryBuild(null, rate, AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_IN_STEREO)?.let {
                        return CaptureAudioConfig(it, isFloat = false, sampleRate = rate, channels = 2)
                    }
                }
                for (rate in stereoRates) {
                    tryBuild(null, rate, AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.CHANNEL_IN_STEREO)?.let {
                        return CaptureAudioConfig(it, isFloat = true, sampleRate = rate, channels = 2)
                    }
                }
            }
            val monoRates = intArrayOf(16_000, 48_000, 44_100)
            for (rate in monoRates) {
                tryBuild(null, rate, AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_IN_MONO)?.let {
                    return CaptureAudioConfig(it, isFloat = false, sampleRate = rate, channels = 1)
                }
            }
            for (rate in monoRates) {
                tryBuild(null, rate, AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.CHANNEL_IN_MONO)?.let {
                    return CaptureAudioConfig(it, isFloat = true, sampleRate = rate, channels = 1)
                }
            }
            return CaptureAudioConfig(null, isFloat = false, sampleRate = 16_000, channels = 1)
        }

        val candidates = listOf(
            Triple(MediaRecorder.AudioSource.MIC, 16_000, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.MIC, 48_000, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.MIC, 44_100, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.ENCODING_PCM_FLOAT),
            Triple(MediaRecorder.AudioSource.MIC, 16_000, AudioFormat.ENCODING_PCM_FLOAT)
        )
        for ((src, rate, enc) in candidates) {
            tryBuild(src, rate, enc, AudioFormat.CHANNEL_IN_MONO)?.let {
                return CaptureAudioConfig(
                    record = it,
                    isFloat = (enc == AudioFormat.ENCODING_PCM_FLOAT),
                    sampleRate = rate,
                    channels = 1
                )
            }
        }
        return CaptureAudioConfig(null, isFloat = false, sampleRate = 16_000, channels = 1)
    }

    private fun releaseNoiseSuppressor() {
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
    }

    private fun stopCaptureJobsImmediately() {
        running = false
        runCatching { audioRecord?.stop() }
        captureJob?.cancel()
        captureJob = null
        consumerJob?.cancel()
        consumerJob = null
        releaseNoiseSuppressor()
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { wavWriter?.close() }
        wavWriter = null
    }

    private fun stopCaptureInternal(notifyError: String?) {
        val myToken = sessionToken.get()
        val cJob = captureJob
        val consJob = consumerJob
        val record = audioRecord
        val ns = noiseSuppressor
        val writer = wavWriter
        val proj = mediaProjection
        captureJob = null
        consumerJob = null
        audioRecord = null
        noiseSuppressor = null
        wavWriter = null
        mediaProjection = null
        running = false

        runCatching { record?.stop() }

        serviceScope.launch {
            withTimeoutOrNull(450L) {
                cJob?.join()
                consJob?.join()
            }
            cJob?.cancel()
            consJob?.cancel()
            runCatching { ns?.release() }
            runCatching { record?.release() }
            runCatching { writer?.close() }
            proj?.let {
                runCatching { it.unregisterCallback(projectionCallback) }
                runCatching { it.stop() }
            }
            if (sessionToken.get() == myToken) {
                val lastElapsed = totalSamplesCaptured / 16_000f
                _status.value = CaptureStatus(
                    isRunning = false,
                    isPaused = false,
                    source = activeSource,
                    elapsedSec = lastElapsed,
                    wavPath = writer?.file?.absolutePath ?: _status.value.wavPath,
                    error = notifyError
                )
                stopForegroundAndSelf()
            }
        }
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopCaptureJobsImmediately()
        mediaProjection?.let { proj ->
            runCatching { proj.unregisterCallback(projectionCallback) }
            runCatching { proj.stop() }
        }
        mediaProjection = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_capture),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_capture_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(activeSource, paused))
    }

    private fun buildNotification(source: TranscriptSource, isPaused: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pauseOrResumeIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LiveCaptureService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, LiveCaptureService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val sec = (totalSamplesCaptured / 16_000L).toInt()
        val timeText = "%02d:%02d".format(sec / 60, sec % 60)
        val modeText = if (source == TranscriptSource.SYSTEM) "Системный звук" else "Микрофон"
        val stateText = if (isPaused) "Пауза · $timeText" else "Идёт запись · $timeText"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("VoxGlass · $modeText")
            .setContentText(stateText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                0,
                getString(if (isPaused) R.string.notif_resume else R.string.notif_pause),
                pauseOrResumeIntent
            )
            .addAction(0, getString(R.string.notif_stop), stopIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "voxglass_capture"
        private const val NOTIFICATION_ID = 4201

        const val ACTION_START_MIC = "com.voxglass.app.action.START_MIC"
        const val ACTION_START_SYSTEM = "com.voxglass.app.action.START_SYSTEM"
        const val ACTION_PAUSE = "com.voxglass.app.action.PAUSE"
        const val ACTION_RESUME = "com.voxglass.app.action.RESUME"
        const val ACTION_STOP = "com.voxglass.app.action.STOP"

        const val EXTRA_PROJECTION_RESULT_CODE = "projection_result_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"
        const val EXTRA_DSP_ENABLED = "dsp_enabled"
        const val EXTRA_MIC_NS_ENABLED = "mic_ns_enabled"

        private val _status = MutableStateFlow(CaptureStatus())
        val status: StateFlow<CaptureStatus> = _status.asStateFlow()

        private val _chunks = MutableSharedFlow<CaptureChunk>(extraBufferCapacity = 256)
        val chunks: SharedFlow<CaptureChunk> = _chunks.asSharedFlow()

        fun startMic(context: Context, dspEnabled: Boolean = true, micNoiseSuppressor: Boolean = true) {
            val intent = Intent(context, LiveCaptureService::class.java).apply {
                action = ACTION_START_MIC
                putExtra(EXTRA_DSP_ENABLED, dspEnabled)
                putExtra(EXTRA_MIC_NS_ENABLED, micNoiseSuppressor)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startSystem(context: Context, resultCode: Int, data: Intent, dspEnabled: Boolean = true) {
            val intent = Intent(context, LiveCaptureService::class.java).apply {
                action = ACTION_START_SYSTEM
                putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
                putExtra(EXTRA_DSP_ENABLED, dspEnabled)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            if (!_status.value.isRunning) return
            runCatching {
                context.startService(Intent(context, LiveCaptureService::class.java).apply { action = ACTION_PAUSE })
            }
        }

        fun resume(context: Context) {
            if (!_status.value.isRunning) return
            runCatching {
                context.startService(Intent(context, LiveCaptureService::class.java).apply { action = ACTION_RESUME })
            }
        }

        fun stop(context: Context) {
            if (!_status.value.isRunning) return
            runCatching {
                context.startService(Intent(context, LiveCaptureService::class.java).apply { action = ACTION_STOP })
            }.onFailure {
                runCatching { context.stopService(Intent(context, LiveCaptureService::class.java)) }
            }
        }
    }
}
