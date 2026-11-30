package com.minetube.rtc

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * A "connection code" that the two phones exchange over WhatsApp.
 *
 * With non-trickle ICE, once ICE gathering completes the local SDP already contains all
 * candidates inline, so a full session is just: a role (offer/answer) + one SDP string.
 *
 * We gzip + Base64 the SDP into a single paste-safe line so it survives copy/paste in any
 * chat app (no newlines/spaces to get mangled).
 */
object SignalBlob {

    private const val OFFER_PREFIX = "MT1-OFFER-"
    private const val ANSWER_PREFIX = "MT1-ANSWER-"

    enum class Kind { OFFER, ANSWER }

    data class Decoded(val kind: Kind, val sdp: String)

    fun encode(kind: Kind, sdp: String): String {
        val prefix = if (kind == Kind.OFFER) OFFER_PREFIX else ANSWER_PREFIX
        return prefix + gzipBase64(sdp)
    }

    /** Returns null if the text is not a valid MineTube code. */
    fun decode(raw: String): Decoded? {
        val text = raw.trim()
        return when {
            text.startsWith(OFFER_PREFIX) ->
                runCatching { Decoded(Kind.OFFER, ungzipBase64(text.removePrefix(OFFER_PREFIX))) }.getOrNull()
            text.startsWith(ANSWER_PREFIX) ->
                runCatching { Decoded(Kind.ANSWER, ungzipBase64(text.removePrefix(ANSWER_PREFIX))) }.getOrNull()
            else -> null
        }
    }

    private fun gzipBase64(s: String): String {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(s.toByteArray(Charsets.UTF_8)) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bos.toByteArray())
    }

    private fun ungzipBase64(s: String): String {
        val bytes = Base64.getUrlDecoder().decode(s)
        GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
            return gz.readBytes().toString(Charsets.UTF_8)
        }
    }
}
