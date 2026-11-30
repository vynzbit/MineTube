package com.minetube.rtc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalBlobTest {

    private val sampleSdp = """
        v=0
        o=- 46117317 2 IN IP4 127.0.0.1
        s=-
        t=0 0
        a=group:BUNDLE 0 1
        m=video 9 UDP/TLS/RTP/SAVPF 96
        a=candidate:1 1 udp 2113 192.168.1.5 50000 typ host
        m=audio 9 UDP/TLS/RTP/SAVPF 111
    """.trimIndent()

    @Test
    fun offer_roundTrips() {
        val code = SignalBlob.encode(SignalBlob.Kind.OFFER, sampleSdp)
        val decoded = SignalBlob.decode(code)!!
        assertEquals(SignalBlob.Kind.OFFER, decoded.kind)
        assertEquals(sampleSdp, decoded.sdp)
    }

    @Test
    fun answer_roundTrips() {
        val code = SignalBlob.encode(SignalBlob.Kind.ANSWER, sampleSdp)
        val decoded = SignalBlob.decode(code)!!
        assertEquals(SignalBlob.Kind.ANSWER, decoded.kind)
        assertEquals(sampleSdp, decoded.sdp)
    }

    @Test
    fun code_isSingleLine_pasteSafe() {
        val code = SignalBlob.encode(SignalBlob.Kind.OFFER, sampleSdp)
        assertTrue("code must not contain whitespace", code.none { it.isWhitespace() })
    }

    @Test
    fun garbage_decodesToNull() {
        assertNull(SignalBlob.decode("hello friend"))
        assertNull(SignalBlob.decode(""))
        assertNull(SignalBlob.decode("MT1-OFFER-not_valid_base64_@@@"))
    }

    @Test
    fun whitespace_isTrimmed() {
        val code = SignalBlob.encode(SignalBlob.Kind.ANSWER, sampleSdp)
        val decoded = SignalBlob.decode("  \n$code\n ")!!
        assertEquals(sampleSdp, decoded.sdp)
    }
}
