package com.minetube.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.minetube.MainActivity
import com.minetube.R
import com.minetube.rtc.MediaConstraintsHolder
import com.minetube.rtc.RtcFactory
import com.minetube.rtc.SignalBlob
import com.minetube.rtc.WebRtcManager
import com.minetube.signaling.FirebaseSignaling
import com.minetube.signaling.RoomCode
import com.minetube.share.ShareSession
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper

/**
 * Foreground service that owns the MediaProjection. It captures the screen (video) and the
 * system/movie audio, builds the sharer-side PeerConnection, and produces the offer code.
 */
class ScreenShareService : Service() {

    private val tag = "MineTube/Service"

    private var capturer: ScreenCapturerAndroid? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var sysAudio: SystemAudioCapturer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopEverything(); return START_NOT_STICKY }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = intent.parcelable<Intent>(EXTRA_RESULT_DATA)
                if (resultCode == 0 || data == null) {
                    stopEverything(); return START_NOT_STICKY
                }
                startForegroundNotification(live = false)
                try {
                    startSharing(resultCode, data)
                } catch (t: Throwable) {
                    Log.e(tag, "startSharing failed", t)
                    ShareSession.setState(ShareSession.State.Failed(t.message ?: "Could not start"))
                    stopEverything()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startSharing(resultCode: Int, data: Intent) {
        ShareSession.setState(ShareSession.State.Starting)
        RtcFactory.ensureInitialized(this)
        val factory = RtcFactory.factory

        // --- Screen video (owns the MediaProjection) ---
        val projectionCallback = object : MediaProjection.Callback() {
            override fun onStop() {
                Log.d(tag, "MediaProjection stopped (screen lock / user)")
                stopEverything()
            }
        }
        val screenCapturer = ScreenCapturerAndroid(data, projectionCallback)
        val videoSource = factory.createVideoSource(/* isScreencast = */ true)
        val helper = SurfaceTextureHelper.create("ScreenCapture", RtcFactory.eglBase.eglBaseContext)
        screenCapturer.initialize(helper, applicationContext, videoSource.capturerObserver)
        val (width, height) = targetSize()
        screenCapturer.startCapture(width, height, 30)
        capturer = screenCapturer
        surfaceHelper = helper
        val videoTrack = factory.createVideoTrack("screen", videoSource)

        // --- System (movie) audio from the SAME projection ---
        val projection = screenCapturer.mediaProjection
            ?: error("MediaProjection was not available after startCapture")
        val systemAudio = SystemAudioCapturer(projection)
        systemAudio.micMuted = ShareSession.micMuted
        RtcFactory.audioInjector = systemAudio
        systemAudio.start()
        sysAudio = systemAudio

        // --- Audio track: mic input, with system audio mixed/overlaid by the injector.
        // High-fidelity constraints turn off speech processing (AGC/NS/AEC) that distorts music. ---
        val audioSource = factory.createAudioSource(MediaConstraintsHolder.highFidelityAudio())
        val audioTrack = factory.createAudioTrack("voice", audioSource)

        // --- PeerConnection (sharer) ---
        val manager = WebRtcManager(
            onRemoteVideoTrack = { /* sharer does not render the viewer */ },
            onConnectionState = { state -> onConnectionState(state) }
        )
        manager.create()
        manager.addTrack(videoTrack)
        manager.addTrack(audioTrack)
        ShareSession.manager = manager
        ShareSession.capturer = systemAudio

        manager.createOffer { offerSdp ->
            // Lower video bitrate leaves bandwidth for audio and cuts video pipeline latency
            // (which otherwise drags audio late to stay in sync).
            manager.setMaxVideoBitrate(5_000_000)
            manager.setAudioQuality(maxBps = 160_000, minBps = 128_000)
            if (FirebaseSignaling.ensureInit(this)) {
                // Short room code via Firebase — no big blob to copy/paste.
                val code = RoomCode.generate()
                ShareSession.roomCode = code
                FirebaseSignaling.publishOfferAndAwaitAnswer(
                    code, offerSdp,
                    onAnswer = { answer -> manager.acceptAnswer(answer) },
                    onError = { err -> ShareSession.setState(ShareSession.State.Failed(err)) },
                )
                ShareSession.setState(ShareSession.State.WaitingForViewer(code))
            } else {
                // Fallback: manual copy/paste blob.
                val blob = SignalBlob.encode(SignalBlob.Kind.OFFER, offerSdp)
                ShareSession.setState(ShareSession.State.WaitingForViewer(blob))
            }
        }
    }

    private fun onConnectionState(state: PeerConnection.PeerConnectionState) {
        when (state) {
            PeerConnection.PeerConnectionState.CONNECTED -> {
                ShareSession.setState(ShareSession.State.Live)
                startForegroundNotification(live = true)
            }
            PeerConnection.PeerConnectionState.FAILED -> {
                ShareSession.setState(ShareSession.State.Failed("Connection lost"))
            }
            else -> Unit
        }
    }

    private fun stopEverything() {
        try { RtcFactory.audioInjector = null } catch (_: Throwable) {}
        try { sysAudio?.stop() } catch (_: Throwable) {}
        try { capturer?.stopCapture() } catch (_: Throwable) {}
        try { capturer?.dispose() } catch (_: Throwable) {}
        try { surfaceHelper?.dispose() } catch (_: Throwable) {}
        try { FirebaseSignaling.close(ShareSession.roomCode, removeRoom = true) } catch (_: Throwable) {}
        try { ShareSession.manager?.close() } catch (_: Throwable) {}
        sysAudio = null
        capturer = null
        surfaceHelper = null
        ShareSession.clear()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION") stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopEverything()
    }

    // --- notification ---

    private fun startForegroundNotification(live: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.sharing_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        nm.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.sharing_notification_title))
            .setContentText(getString(R.string.sharing_notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .build()

        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        startForeground(NOTIFICATION_ID, notification, type)
    }

    // --- helpers ---

    /** Full display size, scaled so the longer side is <= 1600 and both sides are even. */
    private fun targetSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        var w: Int
        var h: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            w = bounds.width(); h = bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            w = dm.widthPixels; h = dm.heightPixels
        }
        // Keep native resolution for sharpness; only clamp very large displays.
        val longer = maxOf(w, h)
        if (longer > 2560) {
            val scale = 2560.0 / longer
            w = (w * scale).toInt()
            h = (h * scale).toInt()
        }
        return Pair(w and 1.inv(), h and 1.inv())
    }

    companion object {
        const val ACTION_START = "com.minetube.START"
        const val ACTION_STOP = "com.minetube.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "minetube_share"
        private const val NOTIFICATION_ID = 42

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)

        fun stopIntent(context: Context): Intent =
            Intent(context, ScreenShareService::class.java).setAction(ACTION_STOP)
    }
}

private inline fun <reified T> Intent.parcelable(key: String): T? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, T::class.java)
    } else {
        @Suppress("DEPRECATION") getParcelableExtra(key) as? T
    }
