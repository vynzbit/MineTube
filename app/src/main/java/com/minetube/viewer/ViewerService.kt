package com.minetube.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.minetube.MainActivity
import com.minetube.R
import com.minetube.rtc.MediaConstraintsHolder
import com.minetube.rtc.RtcFactory
import com.minetube.rtc.SignalBlob
import com.minetube.rtc.WebRtcManager
import com.minetube.signaling.FirebaseSignaling
import org.webrtc.PeerConnection

/**
 * Foreground service that owns the VIEWER's WebRTC connection so it survives the app being
 * backgrounded or swiped from recents. While it runs it always shows an ongoing notification with
 * a Disconnect action, so there is never a "running with no notification" ghost state.
 */
class ViewerService : Service() {

    private val tag = "MineTube/ViewSvc"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopEverything(); return START_NOT_STICKY }
            ACTION_START -> {
                val offerSdp = intent.getStringExtra(EXTRA_OFFER_SDP)
                val roomCode = intent.getStringExtra(EXTRA_ROOM_CODE)
                if (offerSdp == null && roomCode == null) { stopEverything(); return START_NOT_STICKY }
                startForegroundNotification()
                try {
                    startViewing(offerSdp, roomCode)
                } catch (t: Throwable) {
                    Log.e(tag, "startViewing failed", t)
                    ViewSession.setState(ViewSession.State.Failed(t.message ?: "Could not connect"))
                    stopEverything()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startViewing(offerSdp: String?, roomCode: String?) {
        ViewSession.setState(ViewSession.State.Connecting)
        RtcFactory.ensureInitialized(this)
        RtcFactory.audioInjector = null // viewer sends plain mic, no system-audio injection

        val manager = WebRtcManager(
            onRemoteVideoTrack = { track -> ViewSession.setRemoteVideo(track) },
            onConnectionState = { state -> onConnectionState(state) },
        )
        manager.create()

        val hasMic = ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            val source = RtcFactory.factory.createAudioSource(MediaConstraintsHolder.empty())
            val micTrack = RtcFactory.factory.createAudioTrack("voice", source)
            manager.addTrack(micTrack)
            micTrack.setEnabled(!ViewSession.micMuted)
            ViewSession.micTrack = micTrack
        }
        ViewSession.manager = manager

        if (roomCode != null && FirebaseSignaling.ensureInit(this)) {
            // Firebase: fetch the offer by code and answer automatically (no reply code to show).
            ViewSession.roomCode = roomCode
            FirebaseSignaling.awaitOfferAndPublishAnswer(
                roomCode,
                buildAnswer = { offer, publish ->
                    manager.acceptOfferAndAnswer(offer) { answerSdp -> publish(answerSdp) }
                },
                onError = { err -> ViewSession.setState(ViewSession.State.Failed(err)) },
            )
        } else if (offerSdp != null) {
            // Manual: produce a reply code for the user to copy/paste back.
            manager.acceptOfferAndAnswer(offerSdp) { answerSdp ->
                ViewSession.setState(ViewSession.State.ReplyReady(SignalBlob.encode(SignalBlob.Kind.ANSWER, answerSdp)))
            }
        } else {
            throw IllegalStateException("No offer or room code")
        }
    }

    private fun onConnectionState(state: PeerConnection.PeerConnectionState) {
        when (state) {
            PeerConnection.PeerConnectionState.CONNECTED -> {
                ViewSession.setState(ViewSession.State.Live)
                startForegroundNotification()
            }
            PeerConnection.PeerConnectionState.FAILED ->
                ViewSession.setState(ViewSession.State.Failed("Connection lost"))
            else -> Unit
        }
    }

    private fun stopEverything() {
        try { FirebaseSignaling.close(ViewSession.roomCode, removeRoom = false) } catch (_: Throwable) {}
        try { ViewSession.manager?.close() } catch (_: Throwable) {}
        ViewSession.clear()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopEverything()
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.watch_notification_channel),
                NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, ViewerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.watch_notification_title))
            .setContentText(getString(R.string.watch_notification_text))
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Disconnect", stopIntent).build())
            .build()

        val hasMic = ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val type = if (hasMic)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        else
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        startForeground(NOTIFICATION_ID, notification, type)
    }

    companion object {
        const val ACTION_START = "com.minetube.VIEW_START"
        const val ACTION_STOP = "com.minetube.VIEW_STOP"
        const val EXTRA_OFFER_SDP = "offer_sdp"
        const val EXTRA_ROOM_CODE = "room_code"
        private const val CHANNEL_ID = "minetube_watch"
        private const val NOTIFICATION_ID = 43

        /** Manual (copy/paste) path: start from a pasted offer blob. */
        fun startIntent(context: Context, offerSdp: String): Intent =
            Intent(context, ViewerService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_OFFER_SDP, offerSdp)

        /** Firebase path: start from a short room code. */
        fun startIntentCode(context: Context, roomCode: String): Intent =
            Intent(context, ViewerService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_ROOM_CODE, roomCode)

        fun stopIntent(context: Context): Intent =
            Intent(context, ViewerService::class.java).setAction(ACTION_STOP)
    }
}
