package com.pcconnect.android.phonehost

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pcconnect.android.MainActivity
import com.pcconnect.android.R
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Foreground MediaProjection service capturing the Android display and feeding JPEG frames
 * to [PhoneHostEngine] for live viewing on Windows PC.
 */
class PhoneScreenCastService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    @Volatile
    private var audioLoopRunning: Boolean = false
    private var audioThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCaptureAndSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundProjectionNotification()
        PhoneHostEngine.startHosting(this)
        startProjection(resultCode, data)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cleanupProjection()
        PhoneHostEngine.setScreenCastingState(false)
        super.onDestroy()
    }

    private fun startForegroundProjectionNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Phone Screen Share to PC",
                NotificationManager.IMPORTANCE_LOW,
            )
            mgr?.createNotificationChannel(ch)
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pcconnect)
            .setContentTitle("Sharing Phone Screen to Windows")
            .setContentText("Tap to manage Phone on Windows session")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        cleanupProjection()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        val projection = mgr.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        val (realW, realH) = realScreenSize()
        val capWidth = realW.coerceAtMost(960)
        val scale = capWidth.toFloat() / realW.toFloat().coerceAtLeast(1f)
        val capHeight = (realH * scale).roundToInt().coerceAtLeast(320)

        val thread = HandlerThread("PhoneScreenCapture").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCaptureAndSelf()
                }
            },
            handler,
        )

        val reader = ImageReader.newInstance(capWidth, capHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener(
            { imgReader ->
                val image = imgReader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    if (!PhoneHostEngine.shouldCaptureFrameNow()) return@setOnImageAvailableListener
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * image.width
                    val raw = Bitmap.createBitmap(
                        image.width + rowPadding / pixelStride,
                        image.height,
                        Bitmap.Config.ARGB_8888,
                    )
                    raw.copyPixelsFromBuffer(buffer)
                    val cropped = if (rowPadding > 0) {
                        Bitmap.createBitmap(raw, 0, 0, image.width, image.height).also { raw.recycle() }
                    } else {
                        raw
                    }

                    val snap = PhoneHostEngine.snapshot.value
                    val maxW = snap.maxWidth.coerceAtMost(cropped.width)
                    val targetH = ((cropped.height.toFloat() / cropped.width.toFloat()) * maxW)
                        .roundToInt().coerceAtLeast(1)
                    val scaled = if (maxW < cropped.width) {
                        Bitmap.createScaledBitmap(cropped, maxW, targetH, true).also { cropped.recycle() }
                    } else {
                        cropped
                    }

                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, snap.jpegQuality, baos)
                    val outW = scaled.width
                    val outH = scaled.height
                    scaled.recycle()

                    PhoneHostEngine.submitJpegFrame(baos.toByteArray(), outW, outH)
                } catch (_: Exception) {
                } finally {
                    image.close()
                }
            },
            handler,
        )

        virtualDisplay = projection.createVirtualDisplay(
            "PCConnectPhoneCast",
            capWidth,
            capHeight,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler,
        )
        PhoneHostEngine.setScreenCastingState(true)
        startOptionalAudioCapture(projection)
    }

    @Suppress("MissingPermission")
    private fun startOptionalAudioCapture(projection: MediaProjection) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        audioLoopRunning = true
        audioThread = Thread {
            var recorder: AudioRecord? = null
            try {
                val sampleRate = 44_100
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(8192)
                val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                recorder = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf)
                    .build()
                if (recorder.state != AudioRecord.STATE_INITIALIZED) return@Thread
                recorder.startRecording()
                val buf = ByteArray(4096)
                while (audioLoopRunning) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0 && PhoneHostEngine.snapshot.value.audioStreamingEnabled) {
                        PhoneHostEngine.submitAudioChunk(sampleRate, 2, buf.copyOf(read))
                    } else if (!PhoneHostEngine.snapshot.value.audioStreamingEnabled) {
                        Thread.sleep(150)
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
            }
        }.apply {
            isDaemon = true
            name = "PhoneAudioPlaybackCapture"
            start()
        }
    }

    private fun stopCaptureAndSelf() {
        cleanupProjection()
        PhoneHostEngine.setScreenCastingState(false)
        stopSelf()
    }

    private fun cleanupProjection() {
        audioLoopRunning = false
        try { audioThread?.join(350) } catch (_: Exception) { }
        audioThread = null
        try { virtualDisplay?.release() } catch (_: Exception) { }
        try { imageReader?.close() } catch (_: Exception) { }
        try { mediaProjection?.stop() } catch (_: Exception) { }
        try { captureThread?.quitSafely() } catch (_: Exception) { }
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        captureThread = null
        captureHandler = null
    }

    @Suppress("DEPRECATION")
    private fun realScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } else {
                val metrics = android.util.DisplayMetrics()
                wm.defaultDisplay?.getRealMetrics(metrics)
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                    return metrics.widthPixels to metrics.heightPixels
                }
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    companion object {
        const val ACTION_START = "com.pcconnect.android.PHONE_CAST_START"
        const val ACTION_STOP = "com.pcconnect.android.PHONE_CAST_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "pcconnect_phone_cast"
        private const val NOTIFICATION_ID = 48209
    }
}
