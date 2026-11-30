package com.minetube.rtc

import org.webrtc.MediaConstraints

object MediaConstraintsHolder {

    fun empty(): MediaConstraints = MediaConstraints()

    /**
     * Audio source for the SHARER. WebRTC's default audio processing (AGC, noise suppression,
     * echo cancel, high-pass) is tuned for speech and badly distorts music / movie audio, so we
     * turn it all off. The movie sound then passes through clean.
     */
    fun highFidelityAudio(): MediaConstraints = MediaConstraints().apply {
        listOf(
            "googEchoCancellation",
            "googAutoGainControl",
            "googHighpassFilter",
            "googNoiseSuppression",
            "googTypingNoiseDetection",
            "googAudioMirroring",
        ).forEach { mandatory.add(MediaConstraints.KeyValuePair(it, "false")) }
    }
}
