package com.minetube.rtc

import org.webrtc.PeerConnection

/**
 * ICE servers for NAT traversal.
 *  - Google STUN: lets the two phones find each other directly (works on same Wi-Fi and most
 *    home networks). Free, no account.
 *  - Open Relay (Metered) free TURN: a relay fallback for strict/mobile NAT where a direct path
 *    fails. Free public credentials; nothing for the user to host.
 *
 * If you want maximum reliability, create your own free TURN (e.g. metered.ca) and replace these.
 */
object IceServers {
    fun default(): List<PeerConnection.IceServer> = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("turn:openrelay.metered.ca:80")
            .setUsername("openrelayproject").setPassword("openrelayproject").createIceServer(),
        PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443")
            .setUsername("openrelayproject").setPassword("openrelayproject").createIceServer(),
        PeerConnection.IceServer.builder("turns:openrelay.metered.ca:443?transport=tcp")
            .setUsername("openrelayproject").setPassword("openrelayproject").createIceServer(),
    )
}
