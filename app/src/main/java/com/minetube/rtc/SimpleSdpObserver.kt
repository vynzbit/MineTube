package com.minetube.rtc

import android.util.Log
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/** SdpObserver with no-op defaults so callers override only what they need. */
open class SimpleSdpObserver(private val tag: String = "MineTube/Sdp") : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(error: String) {
        Log.w(tag, "createSdp failed: $error")
    }
    override fun onSetFailure(error: String) {
        Log.w(tag, "setSdp failed: $error")
    }
}
