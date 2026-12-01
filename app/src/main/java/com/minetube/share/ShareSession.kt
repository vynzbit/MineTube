package com.minetube.share

import com.minetube.capture.SystemAudioCapturer
import com.minetube.rtc.WebRtcManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Process-wide bridge between the sharing UI (Activity) and the foreground service that actually
 * captures the screen + system audio. Single process, so they share this directly.
 */
object ShareSession {

    sealed interface State {
        data object Idle : State
        data object Starting : State
        /** Capture is live; show [offerCode] for the user to send on WhatsApp. */
        data class WaitingForViewer(val offerCode: String) : State
        data object Connecting : State
        data object Live : State
        data class Failed(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    @Volatile
    var micMuted: Boolean = false
        set(value) {
            field = value
            capturer?.micMuted = value
        }

    @Volatile internal var manager: WebRtcManager? = null
    @Volatile internal var capturer: SystemAudioCapturer? = null
    @Volatile internal var roomCode: String? = null

    fun setState(s: State) { _state.value = s }

    /** Called by the UI once the viewer pastes their answer code back. */
    fun submitAnswer(answerSdp: String) {
        manager?.acceptAnswer(answerSdp)
        _state.value = State.Connecting
    }

    fun clear() {
        manager = null
        capturer = null
        roomCode = null
        micMuted = false
        _state.value = State.Idle
    }
}
