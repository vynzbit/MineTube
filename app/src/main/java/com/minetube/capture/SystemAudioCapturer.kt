package com.minetube.capture

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log
import com.minetube.rtc.AudioInjector
import com.minetube.rtc.RtcFactory
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Captures the phone's media/system audio (the movie sound) with the Android 10+
 * AudioPlaybackCapture API, and feeds it into WebRTC's outgoing audio buffer.
 *
 *   micMuted == false  ->  outgoing = mic + system audio (mixed)   [talk while watching]
 *   micMuted == true   ->  outgoing = system audio only (mic replaced)
 *
 * Either way the movie sound always travels, so muting the mic can never mute the movie.
 */
class SystemAudioCapturer(
    private val projection: MediaProjection,
) : AudioInjector {

    private val tag = "MineTube/SysAudio"

    @Volatile var micMuted: Boolean = false
    @Volatile private var running = false

    private var record: AudioRecord? = null
    private var captureThread: Thread? = null

    private val sampleRate = RtcFactory.SAMPLE_RATE   // 48000, matches the ADM
    private val channels = 2                           // capture stereo (native movie audio)
    private val bytesPerSecond = sampleRate * channels * 2  // 16-bit

    // PCM ring buffer (16-bit STEREO interleaved), filled by the capture thread, drained + converted
    // to the record callback's channel layout by onMicData.
    private val lock = Any()
    private var ring = ByteArray(bytesPerSecond / 2)   // ~500ms capacity
    private var ringLen = 0
    private val maxRingBytes = bytesPerSecond * 60 / 1000  // keep <=60ms to bound latency
    @Volatile private var flushed = false              // drop pre-connection backlog on first drain
    @Volatile private var formatLogged = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val channelMask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(channelMask)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val rec = AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBuf * 2)
            .setAudioPlaybackCaptureConfig(config)
            .build()

        record = rec
        rec.startRecording()
        running = true

        captureThread = thread(name = "SystemAudioCapture", isDaemon = true) {
            val buf = ByteArray(minBuf)
            while (running) {
                val n = try { rec.read(buf, 0, buf.size) } catch (t: Throwable) { -1 }
                if (n > 0) appendToRing(buf, n) else if (n < 0) break
            }
        }
        Log.d(tag, "system audio capture started @${sampleRate}Hz ${if (channels == 2) "stereo" else "mono"}")
    }

    private fun appendToRing(data: ByteArray, len: Int) {
        synchronized(lock) {
            if (ringLen + len > maxRingBytes) {
                val keep = (maxRingBytes - len).coerceAtLeast(0)
                if (keep in 1 until ringLen) {
                    System.arraycopy(ring, ringLen - keep, ring, 0, keep)
                    ringLen = keep
                } else {
                    ringLen = 0
                }
            }
            if (ring.size < ringLen + len) {
                ring = ring.copyOf((ringLen + len).coerceAtLeast(ring.size * 2))
            }
            System.arraycopy(data, 0, ring, ringLen, len)
            ringLen += len
        }
    }

    /** Copies up to [want] bytes of system PCM into [out]; returns how many were available. */
    private fun drainFromRing(out: ByteArray, want: Int): Int {
        synchronized(lock) {
            val n = minOf(want, ringLen)
            if (n <= 0) return 0
            System.arraycopy(ring, 0, out, 0, n)
            if (ringLen > n) System.arraycopy(ring, n, ring, 0, ringLen - n)
            ringLen -= n
            return n
        }
    }

    override fun onMicData(audioFormat: Int, channelCount: Int, sampleRate: Int, buffer: ByteBuffer) {
        if (!running) return
        if (!formatLogged) {
            formatLogged = true
            Log.d(tag, "ADM record callback format: channels=$channelCount rate=$sampleRate bytes=${buffer.remaining()}")
        }
        val pos = buffer.position()
        val bytes = buffer.remaining()
        // On the first callback (connection just went live), drop the backlog that filled while
        // waiting to connect — keep only the newest chunk so audio isn't delayed.
        if (!flushed) {
            synchronized(lock) {
                if (ringLen > bytes) {
                    System.arraycopy(ring, ringLen - bytes, ring, 0, bytes)
                    ringLen = bytes
                }
            }
            flushed = true
        }

        // Build `bytes` of system audio in the callback's channel layout from our STEREO ring.
        val cc = if (channelCount < 1) 1 else channelCount
        val sys = ByteArray(bytes)              // zero-padded on underrun
        if (cc >= 2) {
            drainFromRing(sys, bytes)           // ring is already stereo-interleaved
        } else {
            // Downmix stereo ring -> mono: 2 stereo bytes-in per 1 mono byte-out pair.
            val stereo = ByteArray(bytes * 2)
            val got = drainFromRing(stereo, bytes * 2)
            var o = 0
            var s = 0
            while (o + 1 < bytes) {
                val l = if (s + 1 < got) sample16(stereo[s], stereo[s + 1]) else 0
                val r = if (s + 3 < got) sample16(stereo[s + 2], stereo[s + 3]) else 0
                val m = (l + r) / 2
                sys[o] = (m and 0xff).toByte()
                sys[o + 1] = ((m shr 8) and 0xff).toByte()
                o += 2; s += 4
            }
        }

        if (micMuted) {
            for (i in 0 until bytes) buffer.put(pos + i, sys[i])
            return
        }

        // Mix system audio into the mic buffer (16-bit little-endian, clamped).
        var i = 0
        while (i + 1 < bytes) {
            val mic = sample16(buffer.get(pos + i), buffer.get(pos + i + 1))
            val s2 = sample16(sys[i], sys[i + 1])
            var mixed = mic + s2
            if (mixed > Short.MAX_VALUE) mixed = Short.MAX_VALUE.toInt()
            if (mixed < Short.MIN_VALUE) mixed = Short.MIN_VALUE.toInt()
            buffer.put(pos + i, (mixed and 0xff).toByte())
            buffer.put(pos + i + 1, ((mixed shr 8) and 0xff).toByte())
            i += 2
        }
    }

    fun stop() {
        running = false
        try { captureThread?.join(500) } catch (_: Throwable) {}
        captureThread = null
        try { record?.stop() } catch (_: Throwable) {}
        try { record?.release() } catch (_: Throwable) {}
        record = null
        Log.d(tag, "system audio capture stopped")
    }

    private fun sample16(low: Byte, high: Byte): Int {
        // Combine two little-endian bytes into a signed 16-bit sample.
        return (((high.toInt() shl 8) or (low.toInt() and 0xff)).toShort()).toInt()
    }
}
