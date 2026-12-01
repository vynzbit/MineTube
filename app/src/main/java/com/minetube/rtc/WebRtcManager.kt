package com.minetube.rtc

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/**
 * Wraps a single PeerConnection for one role.
 *
 * Signaling is non-trickle: after ICE gathering completes, the local SDP already contains every
 * candidate inline, so a whole session is just one SDP string each way (offer, then answer).
 */
class WebRtcManager(
    private val onRemoteVideoTrack: (VideoTrack) -> Unit,
    private val onConnectionState: (PeerConnection.PeerConnectionState) -> Unit,
) {
    private val tag = "MineTube/Rtc"
    private val main = Handler(Looper.getMainLooper())

    private var pc: PeerConnection? = null
    private var pendingEmit: ((String) -> Unit)? = null

    @Volatile private var emitted = false

    private val observer = object : PeerConnection.Observer {
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            Log.d(tag, "iceGathering=$state")
            if (state == PeerConnection.IceGatheringState.COMPLETE) emitLocalDescription()
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            Log.d(tag, "connectionState=$newState")
            main.post { onConnectionState(newState) }
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track()
            if (track is VideoTrack) {
                main.post { onRemoteVideoTrack(track) }
            }
        }

        // Required but unused for our flow:
        override fun onSignalingChange(newState: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceCandidate(candidate: IceCandidate) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
        override fun onAddStream(stream: MediaStream) {}
        override fun onRemoveStream(stream: MediaStream) {}
        override fun onDataChannel(dc: DataChannel) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {}
    }

    fun create() {
        val config = PeerConnection.RTCConfiguration(IceServers.default()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            // Keep movie audio low-latency: let the jitter buffer catch up quickly (default is off).
            // 50 packets is libwebrtc's documented default size; fast-accelerate trims built-up delay.
            audioJitterBufferFastAccelerate = true
            audioJitterBufferMaxPackets = 50
        }
        pc = RtcFactory.factory.createPeerConnection(config, observer)
            ?: error("Failed to create PeerConnection")
    }

    fun addTrack(track: MediaStreamTrack, streamId: String = "minetube") {
        pc?.addTrack(track, listOf(streamId))
    }

    /** Sharer: create an offer and emit the full SDP once ICE has gathered. */
    fun createOffer(onReady: (String) -> Unit) {
        val connection = pc ?: return
        armEmit(onReady)
        connection.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription) {
                connection.setLocalDescription(SimpleSdpObserver(), highQuality(description))
                scheduleFallbackEmit()
            }
        }, MediaConstraints())
    }

    /** Viewer: accept the sharer's offer and emit the answer SDP once ICE has gathered. */
    fun acceptOfferAndAnswer(remoteOfferSdp: String, onReady: (String) -> Unit) {
        val connection = pc ?: return
        armEmit(onReady)
        connection.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                connection.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(description: SessionDescription) {
                        connection.setLocalDescription(SimpleSdpObserver(), highQuality(description))
                        scheduleFallbackEmit()
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, remoteOfferSdp))
    }

    /** Sharer: apply the viewer's answer. */
    fun acceptAnswer(remoteAnswerSdp: String) {
        pc?.setRemoteDescription(
            SimpleSdpObserver(),
            SessionDescription(SessionDescription.Type.ANSWER, remoteAnswerSdp)
        )
    }

    /** Cap the outgoing video bitrate so quality stays smooth and predictable. */
    fun setMaxVideoBitrate(bitrateBps: Int) {
        val sender = pc?.senders?.firstOrNull { it.track()?.kind() == MediaStreamTrack.VIDEO_TRACK_KIND }
            ?: return
        val params = sender.parameters ?: return
        for (encoding in params.encodings) {
            encoding.maxBitrateBps = bitrateBps
        }
        sender.parameters = params
    }

    /**
     * Protect the movie audio: a high bitrate ceiling + a floor so it never collapses to "phone
     * call" quality, and high priority so the video stream can't starve it of bandwidth.
     */
    fun setAudioQuality(maxBps: Int, minBps: Int) {
        val sender = pc?.senders?.firstOrNull { it.track()?.kind() == MediaStreamTrack.AUDIO_TRACK_KIND }
            ?: return
        val params = sender.parameters ?: return
        for (encoding in params.encodings) {
            encoding.maxBitrateBps = maxBps
            encoding.minBitrateBps = minBps
            encoding.bitratePriority = 3.0
        }
        sender.parameters = params
    }

    /** Tune SDP for high-fidelity STEREO Opus (WebRTC's default is mono, speech-tuned → distorts music). */
    private fun highQuality(desc: SessionDescription): SessionDescription =
        SessionDescription(desc.type, preferHighFidelityAudio(desc.description))

    private fun preferHighFidelityAudio(sdp: String): String {
        val lines = sdp.split("\r\n").toMutableList()
        val opusPt = lines.firstOrNull { it.startsWith("a=rtpmap:") && it.contains("opus/48000") }
            ?.substringAfter("a=rtpmap:")?.substringBefore(" ") ?: return sdp
        val params = "stereo=1;sprop-stereo=1;maxaveragebitrate=160000;maxplaybackrate=48000;useinbandfec=1"
        var found = false
        for (i in lines.indices) {
            if (lines[i].startsWith("a=fmtp:$opusPt ")) { lines[i] = "a=fmtp:$opusPt $params"; found = true }
        }
        if (!found) {
            val idx = lines.indexOfFirst { it.startsWith("a=rtpmap:$opusPt ") }
            if (idx >= 0) lines.add(idx + 1, "a=fmtp:$opusPt $params")
        }
        return lines.joinToString("\r\n")
    }

    private fun armEmit(onReady: (String) -> Unit) {
        emitted = false
        pendingEmit = onReady
    }

    private fun scheduleFallbackEmit() {
        // Some networks are slow to report COMPLETE; emit whatever we have after 5s.
        main.postDelayed({ emitLocalDescription() }, 5000)
    }

    @Synchronized
    private fun emitLocalDescription() {
        if (emitted) return
        val local = pc?.localDescription ?: return
        emitted = true
        val cb = pendingEmit
        pendingEmit = null
        main.post { cb?.invoke(local.description) }
    }

    fun close() {
        try { pc?.dispose() } catch (t: Throwable) { Log.w(tag, "dispose", t) }
        pc = null
    }
}
