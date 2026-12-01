package com.minetube.rtc

import android.content.Context
import android.media.AudioAttributes
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import org.webrtc.audio.AudioRecordDataCallback
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer

/**
 * Receives the live outgoing audio buffer (what WebRTC captured from the mic) just before it is
 * encoded, so an implementation can mix in / replace it with the phone's system (movie) audio.
 */
interface AudioInjector {
    fun onMicData(audioFormat: Int, channelCount: Int, sampleRate: Int, buffer: ByteBuffer)
}

/**
 * Process-wide WebRTC factory. A device is either a sharer OR a viewer at a time, so one factory
 * (and one audio device module) is enough. The ADM is built once with a data callback that
 * delegates to [audioInjector]; the sharer sets that injector, the viewer leaves it null.
 */
object RtcFactory {

    lateinit var eglBase: EglBase
        private set
    lateinit var factory: PeerConnectionFactory
        private set

    /** Forced capture/playback sample rate so system-audio mixing lines up byte-for-byte. */
    const val SAMPLE_RATE = 48000

    @Volatile
    var audioInjector: AudioInjector? = null

    private var initialized = false

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        val app = context.applicationContext

        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(app)
                .createInitializationOptions()
        )

        eglBase = EglBase.create()

        // Play received audio on the MEDIA stream (loudspeaker, full media volume) instead of
        // WebRTC's default VOICE_COMMUNICATION (earpiece, quiet, "phone-call" sound). This is the
        // fix for movie audio coming through dull/quiet like a call.
        val mediaPlayback = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()

        val adm = JavaAudioDeviceModule.builder(app)
            .setSampleRate(SAMPLE_RATE)
            .setAudioAttributes(mediaPlayback)
            // Stereo input/output: WebRTC switches Opus to music mode for stereo (and voice mode
            // for mono), so stereo gives much better movie audio. The capturer converts its PCM to
            // whatever channel count the record callback actually reports, so it can never desync.
            .setUseStereoInput(true)
            .setUseStereoOutput(true)
            // We capture system audio ourselves; echo cancel / noise suppress would mangle it.
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .setAudioRecordDataCallback(object : AudioRecordDataCallback {
                override fun onAudioDataRecorded(
                    audioFormat: Int,
                    channelCount: Int,
                    sampleRate: Int,
                    audioBuffer: ByteBuffer
                ) {
                    audioInjector?.onMicData(audioFormat, channelCount, sampleRate, audioBuffer)
                }
            })
            .createAudioDeviceModule()

        val encoderFactory = DefaultVideoEncoderFactory(
            eglBase.eglBaseContext, /* enableIntelVp8Encoder = */ true, /* enableH264HighProfile = */ true
        )
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        factory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options())
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()

        initialized = true
    }
}
