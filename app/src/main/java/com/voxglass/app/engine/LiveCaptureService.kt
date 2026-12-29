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

/**
 * Android 14/15 compliant foreground capture service supporting Microphone and System Audio
 * (AudioPlaybackCapture via MediaProjection on API 29+).
 * Prefers PCM_16BIT + MIC source (reliable hardware gain across OEM phones) with clean fallback
 * to VOICE_RECOGNITION and 48 kHz / 44.1 kHz resampled to 16 kHz, plus gentle live soft-AGC.
 */
class LiveCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var captureJob: Job? = null
    private var consumerJob: Job? = null
    private var audioRecord: AudioRecord? = null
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
                    startAudioLoop(TranscriptSource.MICROPHONE, null)
                }

                ACTION_START_SYSTEM -> {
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
                    // Android 14/15 requirement: register callback before starting capture.
                    projection.registerCallback(projectionCallback, null)
                    mediaProjection = projection
                    startAudioLoop(TranscriptSource.SYSTEM, projection)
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
    private fun startAudioLoop(source: TranscriptSource, projection: MediaProjection?) {
        stopCaptureJobsImmediately()
        paused = false
        running = true
        totalSamplesCaptured = 0L

        val recDir = File(filesDir, "recordings").apply { mkdirs() }
        val wavFile = File(recDir, "voxglass_${System.currentTimeMillis()}.wav")
        wavWriter = runCatching { WavWriter(wavFile, 16_000) }.getOrNull()

        val (record, isFloat, actualSampleRate) = createAudioRecord(source, projection)
        if (record == null) {
            running = false
            runCatching { wavWriter?.close() }
            wavWriter = null
            _status.value = CaptureStatus(isRunning = false, error = "Не удалось открыть аудиопоток")
            stopForegroundAndSelf()
            return
        }

        audioRecord = record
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

        captureJob = serviceScope.launch(Dispatchers.IO) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try {
                record.startRecording()
                val chunkSamples = (actualSampleRate / 10).coerceAtLeast(1_600) // ~100 ms
                val floatBuf = FloatArray(chunkSamples)
                val shortBuf = ShortArray(chunkSamples)
                var lastNotifSec = -1
                var agcGain = 1.0f
                var remainder = FloatArray(0)

                while (isActive && running) {
                    val readCount = if (isFloat) {
                        record.read(floatBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    } else {
                        record.read(shortBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    }
                    if (readCount <= 0) {
                        if (!running) break
                        continue
                    }
                    if (paused) continue

                    val rawMono = FloatArray(readCount)
                    if (isFloat) {
                        for (i in 0 until readCount) {
                            rawMono[i] = floatBuf[i].coerceIn(-1f, 1f)
                        }
                    } else {
                        for (i in 0 until readCount) {
                            rawMono[i] = (shortBuf[i] / 32768f).coerceIn(-1f, 1f)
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

                    var sumSq = 0.0
                    for (v in pcm16k) {
                        sumSq += v * v
                    }
                    val rawRms = sqrt(sumSq / pcm16k.size).toFloat()

                    // Gentle smoothed soft-AGC for quiet phone microphones (capped at 4x, gated above noise floor)
                    val targetGain = if (rawRms > 0.003f && rawRms < 0.08f) {
                        (0.11f / rawRms).coerceIn(1.0f, 4.0f)
                    } else {
                        1.0f
                    }
                    agcGain = agcGain * 0.7f + targetGain * 0.3f

                    val outPcm = if (agcGain > 1.05f) {
                        FloatArray(pcm16k.size) { i -> (pcm16k[i] * agcGain).coerceIn(-1f, 1f) }
                    } else {
                        pcm16k
                    }
                    val boostedRms = (rawRms * agcGain).coerceIn(0f, 1f)

                    wavWriter?.writeFloatSamples(outPcm)
                    totalSamplesCaptured += outPcm.size
                    val elapsedSec = totalSamplesCaptured / 16_000f

                    chunkChannel.trySend(CaptureChunk(outPcm, boostedRms, elapsedSec))
                    _status.value = _status.value.copy(elapsedSec = elapsedSec)

                    val secInt = elapsedSec.toInt()
                    if (secInt != lastNotifSec && secInt % 2 == 0) {
                        lastNotifSec = secInt
                        updateNotification()
                    }
                }
            } catch (t: Throwable) {
                if (running) {
                    _status.value = _status.value.copy(error = t.message ?: "Ошибка захвата аудио")
                }
            } finally {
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
        projection: MediaProjection?
    ): Triple<AudioRecord?, Boolean, Int> {
        val channelConfig = AudioFormat.CHANNEL_IN_MONO

        fun tryBuild(audioSource: Int?, sampleRate: Int, encoding: Int): AudioRecord? {
            return runCatching {
                val minBytes = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
                if (minBytes <= 0) return@runCatching null
                val bytesPerSample = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                val bufferBytes = maxOf(minBytes * 2, sampleRate * bytesPerSample / 2)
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
            val rates = intArrayOf(16_000, 48_000, 44_100)
            for (rate in rates) {
                tryBuild(null, rate, AudioFormat.ENCODING_PCM_16BIT)?.let { return Triple(it, false, rate) }
            }
            for (rate in rates) {
                tryBuild(null, rate, AudioFormat.ENCODING_PCM_FLOAT)?.let { return Triple(it, true, rate) }
            }
            return Triple(null, false, 16_000)
        }

        // Prefer PCM_16BIT + MIC first for reliable OEM hardware gain; fall back cleanly.
        val candidates = listOf(
            Triple(MediaRecorder.AudioSource.MIC, 16_000, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.MIC, 48_000, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.MIC, 44_100, AudioFormat.ENCODING_PCM_16BIT),
            Triple(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.ENCODING_PCM_FLOAT),
            Triple(MediaRecorder.AudioSource.MIC, 16_000, AudioFormat.ENCODING_PCM_FLOAT)
        )
        for ((src, rate, enc) in candidates) {
            tryBuild(src, rate, enc)?.let {
                return Triple(it, enc == AudioFormat.ENCODING_PCM_FLOAT, rate)
            }
        }
        return Triple(null, false, 16_000)
    }

    private fun stopCaptureJobsImmediately() {
        running = false
        runCatching { audioRecord?.stop() }
        captureJob?.cancel()
        captureJob = null
        consumerJob?.cancel()
        consumerJob = null
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { wavWriter?.close() }
        wavWriter = null
    }

    private fun stopCaptureInternal(notifyError: String?) {
        val cJob = captureJob
        val consJob = consumerJob
        val record = audioRecord
        val writer = wavWriter
        val proj = mediaProjection
        captureJob = null
        consumerJob = null
        audioRecord = null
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
            runCatching { record?.release() }
            runCatching { writer?.close() }
            proj?.let {
                runCatching { it.unregisterCallback(projectionCallback) }
                runCatching { it.stop() }
            }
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

        private val _status = MutableStateFlow(CaptureStatus())
        val status: StateFlow<CaptureStatus> = _status.asStateFlow()

        private val _chunks = MutableSharedFlow<CaptureChunk>(extraBufferCapacity = 256)
        val chunks: SharedFlow<CaptureChunk> = _chunks.asSharedFlow()

        fun startMic(context: Context) {
            val intent = Intent(context, LiveCaptureService::class.java).apply {
                action = ACTION_START_MIC
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startSystem(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, LiveCaptureService::class.java).apply {
                action = ACTION_START_SYSTEM
                putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            context.startService(Intent(context, LiveCaptureService::class.java).apply { action = ACTION_PAUSE })
        }

        fun resume(context: Context) {
            context.startService(Intent(context, LiveCaptureService::class.java).apply { action = ACTION_RESUME })
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LiveCaptureService::class.java).apply { action = ACTION_STOP })
        }
    }
}
