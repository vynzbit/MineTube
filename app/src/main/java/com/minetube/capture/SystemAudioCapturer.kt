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
    private val channels = 2                           // stereo, matches the ADM stereo input
    private val bytesPerSecond = sampleRate * channels * 2  // 16-bit

    // PCM ring buffer (16-bit stereo), filled by the capture thread, drained by the audio callback.
    private val lock = Any()
    private var ring = ByteArray(bytesPerSecond / 2)   // ~500ms capacity
    private var ringLen = 0
    private val maxRingBytes = bytesPerSecond / 5       // keep <=200ms to bound latency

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
            var reads = 0L
            while (running) {
                val n = try { rec.read(buf, 0, buf.size) } catch (t: Throwable) { -1 }
                if (n > 0) {
                    appendToRing(buf, n)
                    reads++
                    if (reads % 20L == 0L) {
                        Log.d(tag, "CAPTURE rms=${rms16(buf, n)} bytes=$n  (play a video now; rms>0 = movie sound IS being captured)")
                    }
                } else if (n < 0) break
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
        val pos = buffer.position()
        val bytes = buffer.remaining()
        val sys = ByteArray(bytes)
        val got = drainFromRing(sys, bytes)
        logDiag(channelCount, sampleRate, sys, got, bytes)

        if (micMuted) {
            // Replace mic with system audio (pad with silence on underrun).
            var i = 0
            while (i < bytes) {
                buffer.put(pos + i, if (i < got) sys[i] else 0)
                i++
            }
            return
        }

        // Mix system audio into the mic buffer (16-bit little-endian, clamped).
        var i = 0
        while (i + 1 < bytes) {
            val mic = sample16(buffer.get(pos + i), buffer.get(pos + i + 1))
            val s = if (i + 1 < got) sample16(sys[i], sys[i + 1]) else 0
            var mixed = mic + s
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

    // --- diagnostics (visible via `adb logcat -s MineTube/SysAudio`) ---
    private var cbCount = 0L
    private var firstCallbackLogged = false

    private fun logDiag(channelCount: Int, sampleRate: Int, sys: ByteArray, got: Int, bytes: Int) {
        cbCount++
        if (!firstCallbackLogged) {
            firstCallbackLogged = true
            Log.d(tag, "CALLBACK LIVE ✓ onMicData firing (ch=$channelCount rate=$sampleRate bufBytes=$bytes)")
        }
        if (cbCount % 100L == 0L) { // ~once per second (10ms buffers)
            Log.d(tag, "sysAudio rms=${rms16(sys, got)} got=$got/$bytes micMuted=$micMuted  (rms>0 = movie sound IS being captured)")
        }
    }

    private fun rms16(b: ByteArray, len: Int): Int {
        if (len < 2) return 0
        var sum = 0.0
        var n = 0
        var i = 0
        while (i + 1 < len) { val s = sample16(b[i], b[i + 1]).toDouble(); sum += s * s; n++; i += 2 }
        return if (n == 0) 0 else Math.sqrt(sum / n).toInt()
    }
}
