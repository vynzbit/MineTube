package com.minetube.viewer

import com.minetube.rtc.WebRtcManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.webrtc.AudioTrack
import org.webrtc.VideoTrack

/**
 * Process-wide bridge between the viewing UI (Activity) and the foreground [ViewerService] that
 * owns the viewer's connection. The connection lives in the service, so it survives the Activity
 * being backgrounded or closed — only an explicit Disconnect ends it.
 */
object ViewSession {

    sealed interface State {
        data object Idle : State
        data object Connecting : State
        /** Answer ready; show [answerCode] for the viewer to send back to the sharer. */
        data class ReplyReady(val answerCode: String) : State
        data object Live : State
        data class Failed(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** The remote movie video; the Activity attaches/detaches a renderer to this. */
    private val _remoteVideo = MutableStateFlow<VideoTrack?>(null)
    val remoteVideo: StateFlow<VideoTrack?> = _remoteVideo

    @Volatile
    var micMuted: Boolean = false
        set(value) {
            field = value
            micTrack?.setEnabled(!value)
        }

    @Volatile internal var manager: WebRtcManager? = null
    @Volatile internal var micTrack: AudioTrack? = null
    @Volatile internal var roomCode: String? = null

    internal fun setState(s: State) { _state.value = s }
    internal fun setRemoteVideo(track: VideoTrack?) { _remoteVideo.value = track }

    fun isActive(): Boolean = _state.value !is State.Idle

    internal fun clear() {
        manager = null
        micTrack = null
        roomCode = null
        micMuted = false
        _remoteVideo.value = null
        _state.value = State.Idle
    }
}
