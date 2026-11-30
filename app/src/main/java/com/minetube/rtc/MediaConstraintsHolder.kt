package com.minetube.rtc

import org.webrtc.MediaConstraints

/** Tiny factory so UI code doesn't import org.webrtc directly. */
object MediaConstraintsHolder {
    fun empty(): MediaConstraints = MediaConstraints()
}
