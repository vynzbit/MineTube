package com.minetube

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.minetube.capture.ScreenShareService
import com.minetube.rtc.MediaConstraintsHolder
import com.minetube.rtc.RtcFactory
import com.minetube.rtc.SignalBlob
import com.minetube.rtc.WebRtcManager
import com.minetube.share.ShareSession
import org.webrtc.PeerConnection
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

private enum class Screen { HOME, SHARE, JOIN }

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = minetubeColors()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }
}

private fun minetubeColors() = darkColorScheme(
    primary = Color(0xFF4C8DFF),
    onPrimary = Color.White,
    background = Color(0xFF0E1420),
    onBackground = Color(0xFFE6ECF5),
    surface = Color(0xFF151C2B),
    onSurface = Color(0xFFE6ECF5),
)

@Composable
private fun AppRoot() {
    var screen by remember { mutableStateOf(Screen.HOME) }
    when (screen) {
        Screen.HOME -> HomeScreen(
            onShare = { screen = Screen.SHARE },
            onJoin = { screen = Screen.JOIN },
        )
        Screen.SHARE -> ShareScreen(onBack = { screen = Screen.HOME })
        Screen.JOIN -> JoinScreen(onBack = { screen = Screen.HOME })
    }
}

/* ----------------------------- HOME ----------------------------- */

@Composable
private fun HomeScreen(onShare: () -> Unit, onJoin: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("MineTube", fontSize = 40.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text(stringRes(R.string.home_tagline), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(28.dp))
        Text("One phone taps Share, the OTHER taps Join.",
            textAlign = TextAlign.Center, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(20.dp))
        BigButton("Share my screen", onShare)
        Spacer(Modifier.height(4.dp))
        Text("I'll play the movie", fontSize = 12.sp, color = Color(0xFF8C97A8))
        Spacer(Modifier.height(16.dp))
        OutlinedBigButton("Join a friend", onJoin)
        Spacer(Modifier.height(4.dp))
        Text("I'll watch my friend's screen", fontSize = 12.sp, color = Color(0xFF8C97A8))
        Spacer(Modifier.height(28.dp))
        Text(stringRes(R.string.drm_notice), fontSize = 12.sp, textAlign = TextAlign.Center,
            color = Color(0xFF8C97A8))
    }
}

/* ----------------------------- SHARE ----------------------------- */

@Composable
private fun ShareScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by ShareSession.state.collectAsState()
    var answerInput by remember { mutableStateOf("") }
    var micMuted by remember { mutableStateOf(false) }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            ContextCompat.startForegroundService(
                context, ScreenShareService.startIntent(context, result.resultCode, data)
            )
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        }
    }

    ScreenScaffold(title = "Share my screen", onBack = {
        context.startService(ScreenShareService.stopIntent(context))
        onBack()
    }) {
        when (val s = state) {
            is ShareSession.State.Idle -> {
                Text("Tap start, then send the code to your friend on WhatsApp. " +
                    "They send a code back, you paste it, and you're watching together.",
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(20.dp))
                BigButton("Start sharing") {
                    permLauncher.launch(requiredSharePermissions())
                }
            }
            is ShareSession.State.Starting -> Loading("Starting…")
            is ShareSession.State.WaitingForViewer -> {
                Text("Your friend must open MineTube and tap “Join a friend” (NOT Share), then paste this:",
                    fontSize = 12.sp, color = Color(0xFF9AA6B8))
                Spacer(Modifier.height(8.dp))
                CodeBlock(label = "1 ) Send THIS code to your friend:", code = s.offerCode)
                Spacer(Modifier.height(20.dp))
                Text("2 ) Paste the code they send back:",
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = answerInput, onValueChange = { answerInput = it },
                    modifier = Modifier.fillMaxWidth(), maxLines = 4,
                    label = { Text("Friend's reply code") },
                )
                Spacer(Modifier.height(12.dp))
                BigButton("Connect") {
                    val decoded = SignalBlob.decode(answerInput)
                    when {
                        decoded == null ->
                            toast(context, "Not a MineTube code. Paste your friend's full reply code.")
                        decoded.kind == SignalBlob.Kind.OFFER ->
                            toast(context, "That's a Share code — your friend must tap 'Join a friend' (not Share) and send you THEIR reply code.")
                        else -> ShareSession.submitAnswer(decoded.sdp)
                    }
                }
            }
            is ShareSession.State.Connecting -> Loading("Connecting…")
            is ShareSession.State.Live -> {
                Text("🟢 Connected! Your friend can see your screen and hear the movie.",
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(24.dp))
                MicToggle(micMuted) {
                    micMuted = !micMuted
                    ShareSession.micMuted = micMuted
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (micMuted) "Mic muted — movie sound still goes through."
                    else "Mic on — your friend hears you + the movie.",
                    fontSize = 12.sp, color = Color(0xFF8C97A8)
                )
                Spacer(Modifier.height(24.dp))
                StopButton {
                    context.startService(ScreenShareService.stopIntent(context))
                    onBack()
                }
            }
            is ShareSession.State.Failed -> {
                Text("Problem: ${s.reason}", color = Color(0xFFFF7A7A))
                Spacer(Modifier.height(16.dp))
                BigButton("Try again") { ShareSession.setState(ShareSession.State.Idle) }
            }
        }
    }
}

/* ----------------------------- JOIN ----------------------------- */

@Composable
private fun JoinScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var offerInput by remember { mutableStateOf("") }
    var answerCode by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Paste the code your friend sent you.") }
    var remoteTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var manager by remember { mutableStateOf<WebRtcManager?>(null) }
    var hasMic by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMic = granted }

    LaunchedEffect(Unit) {
        hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) permLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    DisposableEffect(Unit) {
        onDispose {
            remoteTrack = null
            manager?.close()
        }
    }

    // When video arrives, go fullscreen.
    val track = remoteTrack
    if (track != null) {
        FullscreenVideo(track = track, onLeave = {
            manager?.close(); manager = null
            onBack()
        })
        return
    }

    ScreenScaffold(title = "Join a friend", onBack = onBack) {
        Text(status, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = offerInput, onValueChange = { offerInput = it },
            modifier = Modifier.fillMaxWidth(), maxLines = 4,
            label = { Text("Friend's code") },
        )
        Spacer(Modifier.height(12.dp))
        if (answerCode == null) {
            BigButton("Connect") {
                val decoded = SignalBlob.decode(offerInput)
                if (decoded == null) {
                    toast(context, "Not a MineTube code. Paste the code your friend sent you."); return@BigButton
                }
                if (decoded.kind == SignalBlob.Kind.ANSWER) {
                    toast(context, "That's a reply code. Paste the SHARE code from the person playing the movie."); return@BigButton
                }
                status = "Creating your reply code…"
                RtcFactory.ensureInitialized(context)
                RtcFactory.audioInjector = null // viewer: plain mic, no system audio
                val m = WebRtcManager(
                    onRemoteVideoTrack = { remoteTrack = it },
                    onConnectionState = { st ->
                        if (st == PeerConnection.PeerConnectionState.CONNECTED)
                            status = "Connected — waiting for video…"
                        else if (st == PeerConnection.PeerConnectionState.FAILED)
                            status = "Connection failed. Ask for a fresh code and retry."
                    }
                )
                m.create()
                if (hasMic) {
                    val audioSource = RtcFactory.factory.createAudioSource(MediaConstraintsHolder.empty())
                    val micTrack = RtcFactory.factory.createAudioTrack("voice", audioSource)
                    m.addTrack(micTrack)
                }
                manager = m
                m.acceptOfferAndAnswer(decoded.sdp) { answerSdp ->
                    answerCode = SignalBlob.encode(SignalBlob.Kind.ANSWER, answerSdp)
                    status = "Send your reply code back to your friend, then wait."
                }
            }
        } else {
            CodeBlock(label = "Send THIS reply code back to your friend:", code = answerCode!!)
            Spacer(Modifier.height(16.dp))
            Loading("Waiting for your friend to connect…")
        }
    }
}

/* ----------------------------- Fullscreen video ----------------------------- */

@Composable
private fun FullscreenVideo(track: VideoTrack, onLeave: () -> Unit) {
    val context = LocalContext.current
    val renderer = remember {
        SurfaceViewRenderer(context).apply {
            init(RtcFactory.eglBase.eglBaseContext, null)
            setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            setEnableHardwareScaler(true)
        }
    }

    DisposableEffect(Unit) {
        val activity = context as? ComponentActivity
        val window = activity?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        track.addSink(renderer)
        onDispose {
            track.removeSink(renderer)
            renderer.release()
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, true)
                WindowInsetsControllerCompat(window, window.decorView)
                    .show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.BottomCenter) {
        AndroidView(factory = { renderer }, modifier = Modifier.fillMaxSize())
        OutlinedButton(onClick = onLeave, modifier = Modifier.padding(24.dp)) { Text("Leave") }
    }
}

/* ----------------------------- small UI bits ----------------------------- */

@Composable
private fun ScreenScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text("←") }
            Spacer(Modifier.height(0.dp))
            Text("   $title", fontSize = 22.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground)
        }
        Spacer(Modifier.height(24.dp))
        content()
    }
}

@Composable
private fun BigButton(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Text(text, fontSize = 18.sp)
    }
}

@Composable
private fun OutlinedBigButton(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Text(text, fontSize = 18.sp)
    }
}

@Composable
private fun StopButton(onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB33A3A))) {
        Text("Stop sharing", fontSize = 18.sp, color = Color.White)
    }
}

@Composable
private fun MicToggle(muted: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (muted) Color(0xFF3A4252) else MaterialTheme.colorScheme.primary)) {
        Icon(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, contentDescription = null)
        Text(if (muted) "  Mic muted" else "  Mic on", fontSize = 18.sp)
    }
}

@Composable
private fun Loading(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.height(24.dp))
        Text("   $text", color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun CodeBlock(label: String, code: String) {
    val context = LocalContext.current
    Column {
        Text(label, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Text(code, fontSize = 11.sp, modifier = Modifier.padding(12.dp),
                color = Color(0xFFB7C2D4), maxLines = 3)
        }
        Spacer(Modifier.height(8.dp))
        Row {
            OutlinedButton(onClick = { copyToClipboard(context, code); toast(context, "Copied") }) {
                Text("Copy")
            }
            Spacer(Modifier.height(0.dp))
            Button(onClick = { shareText(context, code) }, modifier = Modifier.padding(start = 12.dp)) {
                Text("Send on WhatsApp")
            }
        }
    }
}

/* ----------------------------- helpers ----------------------------- */

@Composable
private fun stringRes(id: Int): String = androidx.compose.ui.res.stringResource(id)

private fun requiredSharePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    else
        arrayOf(Manifest.permission.RECORD_AUDIO)

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MineTube code", text))
}

private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "Send code"))
}

private fun toast(context: Context, msg: String) {
    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
}
