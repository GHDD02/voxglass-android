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
 * (AudioPlaybackCapture via MediaProjection on API 29+). Passes ONLY the active FGS type flag.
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
        when (intent?.action) {
            ACTION_START_MIC -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    _status.value = CaptureStatus(error = "Нет разрешения на микрофон")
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
                    _status.value = CaptureStatus(error = "Захват системного звука требует Android 10+")
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    _status.value = CaptureStatus(error = "Нет разрешения RECORD_AUDIO")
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
                    _status.value = CaptureStatus(error = "Разрешение на захват звука не предоставлено")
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
                    _status.value = CaptureStatus(error = "Не удалось получить сессию MediaProjection")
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
        return START_NOT_STICKY
    }

    private fun startForegroundWithType(source: TranscriptSource, fgsType: Int) {
        activeSource = source
        val notification = buildNotification(source, isPaused = false)
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    @SuppressLint("MissingPermission")
    private fun startAudioLoop(source: TranscriptSource, projection: MediaProjection?) {
        stopCaptureJobsOnly()
        paused = false
        running = true
        totalSamplesCaptured = 0L

        val recDir = File(filesDir, "recordings").apply { mkdirs() }
        val wavFile = File(recDir, "voxglass_${System.currentTimeMillis()}.wav")
        wavWriter = runCatching { WavWriter(wavFile, 16_000) }.getOrNull()

        val recordResult = createAudioRecord(source, projection)
        val record = recordResult.first
        val isFloat = recordResult.second
        if (record == null) {
            running = false
            _status.value = CaptureStatus(error = "Не удалось открыть аудиопоток")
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

        val chunkChannel = Channel<CaptureChunk>(capacity = 32)
        consumerJob = serviceScope.launch {
            for (c in chunkChannel) {
                _chunks.emit(c)
            }
        }

        captureJob = serviceScope.launch(Dispatchers.IO) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try {
                record.startRecording()
                val chunkSamples = 1_600 // 100 ms at 16 kHz
                val floatBuf = FloatArray(chunkSamples)
                val shortBuf = ShortArray(chunkSamples)
                var lastNotifSec = -1

                while (isActive && running) {
                    val readCount = if (isFloat) {
                        record.read(floatBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    } else {
                        record.read(shortBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    }
                    if (readCount <= 0) continue
                    if (paused) continue

                    val pcm = FloatArray(readCount)
                    var sumSq = 0.0
                    if (isFloat) {
                        for (i in 0 until readCount) {
                            val v = floatBuf[i].coerceIn(-1f, 1f)
                            pcm[i] = v
                            sumSq += v * v
                        }
                    } else {
                        for (i in 0 until readCount) {
                            val v = (shortBuf[i] / 32768f).coerceIn(-1f, 1f)
                            pcm[i] = v
                            sumSq += v * v
                        }
                    }
                    val rms = sqrt(sumSq / readCount).toFloat()
                    wavWriter?.writeFloatSamples(pcm)
                    totalSamplesCaptured += readCount
                    val elapsedSec = totalSamplesCaptured / 16_000f

                    chunkChannel.trySend(CaptureChunk(pcm, rms, elapsedSec))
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

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(source: TranscriptSource, projection: MediaProjection?): Pair<AudioRecord?, Boolean> {
        val sampleRate = 16_000
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val minFloat = AudioRecord.getMinBufferSize(sampleRate, channelConfig, AudioFormat.ENCODING_PCM_FLOAT)
        val tryFloat = minFloat > 0
        val floatBufBytes = maxOf(minFloat, sampleRate * 4 / 2)
        val min16 = AudioRecord.getMinBufferSize(sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT)
        val pcm16BufBytes = maxOf(min16.coerceAtLeast(3200), sampleRate * 2 / 2)

        fun buildWith(encoding: Int, bufferBytes: Int): AudioRecord? {
            return runCatching {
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
                    builder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                }

                val ar = builder.build()
                if (ar.state == AudioRecord.STATE_INITIALIZED) ar else {
                    ar.release()
                    null
                }
            }.getOrNull()
        }

        if (tryFloat) {
            buildWith(AudioFormat.ENCODING_PCM_FLOAT, floatBufBytes)?.let { return it to true }
        }
        return buildWith(AudioFormat.ENCODING_PCM_16BIT, pcm16BufBytes) to false
    }

    private fun stopCaptureJobsOnly() {
        running = false
        captureJob?.cancel()
        captureJob = null
        consumerJob?.cancel()
        consumerJob = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { wavWriter?.close() }
        wavWriter = null
    }

    private fun stopCaptureInternal(notifyError: String?) {
        val lastElapsed = totalSamplesCaptured / 16_000f
        val lastWav = wavWriter?.file?.absolutePath ?: _status.value.wavPath
        stopCaptureJobsOnly()
        mediaProjection?.let { proj ->
            runCatching { proj.unregisterCallback(projectionCallback) }
            runCatching { proj.stop() }
        }
        mediaProjection = null
        _status.value = CaptureStatus(
            isRunning = false,
            isPaused = false,
            source = activeSource,
            elapsedSec = lastElapsed,
            wavPath = lastWav,
            error = notifyError
        )
        stopForegroundAndSelf()
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopCaptureJobsOnly()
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

        private val _chunks = MutableSharedFlow<CaptureChunk>(extraBufferCapacity = 64)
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
