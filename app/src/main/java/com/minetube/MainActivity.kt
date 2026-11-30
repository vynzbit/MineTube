package com.minetube

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.minetube.capture.ScreenShareService
import com.minetube.rtc.MediaConstraintsHolder
import com.minetube.rtc.RtcFactory
import com.minetube.rtc.SignalBlob
import com.minetube.rtc.WebRtcManager
import com.minetube.share.ShareSession
import kotlinx.coroutines.delay
import org.webrtc.AudioTrack
import org.webrtc.PeerConnection
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

private enum class Screen { HOME, SHARE, JOIN }

private val BrandBlue = Color(0xFF4C8DFF)
private val Bg = Color(0xFF0E1420)
private val CardBg = Color(0xFF161F30)
private val Muted = Color(0xFF8C97A8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = minetubeColors()) {
                Surface(Modifier.fillMaxSize(), color = Bg) { AppRoot() }
            }
        }
    }
}

private fun minetubeColors() = darkColorScheme(
    primary = BrandBlue, onPrimary = Color.White,
    background = Bg, onBackground = Color(0xFFE6ECF5),
    surface = CardBg, onSurface = Color(0xFFE6ECF5),
)

@Composable
private fun AppRoot() {
    var screen by remember { mutableStateOf(Screen.HOME) }
    when (screen) {
        Screen.HOME -> HomeScreen({ screen = Screen.SHARE }, { screen = Screen.JOIN })
        Screen.SHARE -> ShareScreen { screen = Screen.HOME }
        Screen.JOIN -> JoinScreen { screen = Screen.HOME }
    }
}

/* ----------------------------- HOME ----------------------------- */

@Composable
private fun HomeScreen(onShare: () -> Unit, onJoin: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(28.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("MineTube", fontSize = 42.sp, fontWeight = FontWeight.Black, color = BrandBlue)
        Spacer(Modifier.height(8.dp))
        Text("Watch together — full screen, with movie sound.",
            textAlign = TextAlign.Center, color = Color(0xFFE6ECF5))
        Spacer(Modifier.height(36.dp))
        Surface(color = CardBg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Text("One phone taps  Share  ·  the other taps  Join",
                Modifier.padding(14.dp), textAlign = TextAlign.Center,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFCBD5E6))
        }
        Spacer(Modifier.height(24.dp))
        PrimaryButton("Share my screen", onShare)
        Caption("I'll play the movie")
        Spacer(Modifier.height(18.dp))
        SecondaryButton("Join a friend", onJoin)
        Caption("I'll watch my friend's screen")
        Spacer(Modifier.height(32.dp))
        Text(stringRes(R.string.drm_notice), fontSize = 12.sp,
            textAlign = TextAlign.Center, color = Muted)
    }
}

/* ----------------------------- SHARE ----------------------------- */

@Composable
private fun ShareScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by ShareSession.state.collectAsState()
    var answerInput by remember { mutableStateOf("") }
    var micMuted by remember { mutableStateOf(false) }

    val leave = {
        context.startService(ScreenShareService.stopIntent(context)); onBack()
    }
    BackHandler(onBack = leave)
    KeepScreenOn()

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
        } else toast(context, "Mic permission needed to share movie sound")
    }

    Scaffold("Share my screen") {
        when (val s = state) {
            is ShareSession.State.Idle -> {
                InfoText("Tap start, then send the code to your friend. They open MineTube, tap " +
                    "“Join a friend”, and send a code back — paste it here and you're watching together.")
                Spacer(Modifier.height(20.dp))
                PrimaryButton("Start sharing") { permLauncher.launch(requiredSharePermissions()) }
            }
            is ShareSession.State.Starting -> Loading("Starting…")
            is ShareSession.State.WaitingForViewer -> {
                StepLabel("Step 1 — send this to your friend")
                InfoText("They tap “Join a friend” (not Share), then paste this code.")
                Spacer(Modifier.height(10.dp))
                CodeCard(s.offerCode)
                Spacer(Modifier.height(24.dp))
                StepLabel("Step 2 — paste their reply code")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(answerInput, { answerInput = it },
                    modifier = Modifier.fillMaxWidth(), maxLines = 4,
                    label = { Text("Friend's reply code") })
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Connect") {
                    val d = SignalBlob.decode(answerInput)
                    when {
                        d == null -> toast(context, "Not a MineTube code. Paste your friend's full reply code.")
                        d.kind == SignalBlob.Kind.OFFER ->
                            toast(context, "That's a Share code — your friend must tap 'Join a friend' and send you THEIR reply.")
                        else -> ShareSession.submitAnswer(d.sdp)
                    }
                }
            }
            is ShareSession.State.Connecting -> Loading("Connecting…")
            is ShareSession.State.Live -> {
                StatusPill("🟢  Connected — open your movie now. Your friend sees it with sound.")
                Spacer(Modifier.height(24.dp))
                MicToggle(micMuted) { micMuted = !micMuted; ShareSession.micMuted = micMuted }
                Caption(if (micMuted) "Your mic is muted — only the movie sound goes to your friend."
                        else "Mic on — your friend hears you + the movie.")
                Spacer(Modifier.height(24.dp))
                DangerButton("Stop sharing", leave)
            }
            is ShareSession.State.Failed -> {
                Text("Problem: ${s.reason}", color = Color(0xFFFF7A7A))
                Spacer(Modifier.height(16.dp))
                PrimaryButton("Try again") { ShareSession.setState(ShareSession.State.Idle) }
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
    var micTrack by remember { mutableStateOf<AudioTrack?>(null) }
    var connected by remember { mutableStateOf(false) }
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
    DisposableEffect(Unit) { onDispose { remoteTrack = null; manager?.close() } }

    val track = remoteTrack
    if (connected && track != null) {
        BackHandler { manager?.close(); manager = null; onBack() }
        FullscreenVideo(track, micTrack) { manager?.close(); manager = null; onBack() }
        return
    }

    BackHandler(onBack = onBack)
    Scaffold("Join a friend") {
        InfoText(status)
        Spacer(Modifier.height(12.dp))
        if (answerCode == null) {
            OutlinedTextField(offerInput, { offerInput = it },
                modifier = Modifier.fillMaxWidth(), maxLines = 4,
                label = { Text("Friend's code") })
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Connect") {
                val decoded = SignalBlob.decode(offerInput)
                if (decoded == null) {
                    toast(context, "Not a MineTube code. Paste the code your friend sent you."); return@PrimaryButton
                }
                if (decoded.kind == SignalBlob.Kind.ANSWER) {
                    toast(context, "That's a reply code. Paste the SHARE code from the person playing the movie."); return@PrimaryButton
                }
                status = "Creating your reply code…"
                RtcFactory.ensureInitialized(context)
                RtcFactory.audioInjector = null
                val m = WebRtcManager(
                    onRemoteVideoTrack = { remoteTrack = it },
                    onConnectionState = { st ->
                        when (st) {
                            PeerConnection.PeerConnectionState.CONNECTED -> connected = true
                            PeerConnection.PeerConnectionState.FAILED ->
                                status = "Connection failed. Ask for a fresh code and try again."
                            else -> Unit
                        }
                    }
                )
                m.create()
                if (hasMic) {
                    val src = RtcFactory.factory.createAudioSource(MediaConstraintsHolder.empty())
                    val t = RtcFactory.factory.createAudioTrack("voice", src)
                    m.addTrack(t); micTrack = t
                }
                manager = m
                m.acceptOfferAndAnswer(decoded.sdp) { answerSdp ->
                    answerCode = SignalBlob.encode(SignalBlob.Kind.ANSWER, answerSdp)
                    status = "Almost there 👇"
                }
            }
        } else {
            StepLabel("Send this reply code back to your friend")
            Spacer(Modifier.height(8.dp))
            CodeCard(answerCode!!)
            Spacer(Modifier.height(20.dp))
            Loading("Waiting for your friend to connect…")
        }
    }
}

/* ----------------------------- FULLSCREEN (VLC-style) ----------------------------- */

@Composable
private fun FullscreenVideo(track: VideoTrack, micTrack: AudioTrack?, onLeave: () -> Unit) {
    val context = LocalContext.current
    val renderer = remember {
        SurfaceViewRenderer(context).apply {
            init(RtcFactory.eglBase.eglBaseContext, null)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            setEnableHardwareScaler(true)
        }
    }
    var controls by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var unlockHint by remember { mutableStateOf(false) }
    var micMuted by remember { mutableStateOf(false) }

    BackHandler(onBack = onLeave)

    DisposableEffect(Unit) {
        val activity = context as? ComponentActivity
        val window = activity?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        // Let the viewer rotate to landscape so a landscape movie fills the screen.
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        track.addSink(renderer)
        onDispose {
            track.removeSink(renderer)
            renderer.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.setDecorFitsSystemWindows(window, true)
                WindowInsetsControllerCompat(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    LaunchedEffect(controls) { if (controls) { delay(3500); controls = false } }
    LaunchedEffect(unlockHint) { if (unlockHint) { delay(1800); unlockHint = false } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { renderer }, modifier = Modifier.fillMaxSize())
        // Transparent tap-catcher.
        Box(Modifier.fillMaxSize().pointerInput(locked) {
            detectTapGestures(onTap = { if (locked) unlockHint = true else controls = !controls })
        })
        if (controls && !locked) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(onClick = onLeave) { Text("Leave") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (micTrack != null) {
                        RoundIcon(if (micMuted) Icons.Filled.MicOff else Icons.Filled.Mic) {
                            micMuted = !micMuted; micTrack.setEnabled(!micMuted)
                        }
                        Spacer(Modifier.size(10.dp))
                    }
                    RoundIcon(Icons.Filled.Lock) { locked = true; controls = false }
                }
            }
        }
        if (locked && unlockHint) {
            FilledTonalButton(onClick = { locked = false }, modifier = Modifier.align(Alignment.Center)) {
                Icon(Icons.Filled.Lock, null); Text("  Unlock")
            }
        }
    }
}

/* ----------------------------- shared UI ----------------------------- */

@Composable
private fun KeepScreenOn() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? ComponentActivity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

@Composable
private fun Scaffold(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState())) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE6ECF5))
        Spacer(Modifier.height(20.dp))
        content()
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp)) {
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp)) {
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = BrandBlue)
    }
}

@Composable
private fun DangerButton(text: String, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB33A3A))) {
        Text(text, fontSize = 18.sp, color = Color.White)
    }
}

@Composable
private fun MicToggle(muted: Boolean, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (muted) Color(0xFF3A4252) else BrandBlue)) {
        Icon(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, null)
        Text(if (muted) "  Mic muted" else "  Mic on", fontSize = 18.sp)
    }
}

@Composable
private fun RoundIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    IconButton(onClick, Modifier.background(Color(0x66000000), RoundedCornerShape(50))) {
        Icon(icon, null, tint = Color.White)
    }
}

@Composable
private fun CodeCard(code: String) {
    val context = LocalContext.current
    Column {
        Surface(color = CardBg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            Text(code, fontSize = 11.sp, modifier = Modifier.padding(14.dp),
                color = Color(0xFFB7C2D4), maxLines = 3)
        }
        Spacer(Modifier.height(10.dp))
        Row {
            OutlinedButton(onClick = { copyToClipboard(context, code); toast(context, "Copied") },
                shape = RoundedCornerShape(12.dp)) { Text("Copy") }
            Spacer(Modifier.size(12.dp))
            Button(onClick = { shareText(context, code) }, shape = RoundedCornerShape(12.dp)) {
                Text("Send on WhatsApp")
            }
        }
    }
}

@Composable
private fun Loading(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(22.dp))
        Text("   $text", color = Color(0xFFE6ECF5))
    }
}

@Composable private fun InfoText(text: String) =
    Text(text, color = Color(0xFFCBD5E6), fontSize = 14.sp)

@Composable private fun Caption(text: String) {
    Spacer(Modifier.height(4.dp))
    Text(text, fontSize = 12.sp, color = Muted)
}

@Composable private fun StepLabel(text: String) =
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BrandBlue)

@Composable private fun StatusPill(text: String) {
    Surface(color = CardBg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(14.dp), color = Color(0xFFE6ECF5), fontSize = 15.sp)
    }
}

/* ----------------------------- helpers ----------------------------- */

@Composable
private fun stringRes(id: Int): String = androidx.compose.ui.res.stringResource(id)

private fun requiredSharePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    else arrayOf(Manifest.permission.RECORD_AUDIO)

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MineTube code", text))
}

private fun shareText(context: Context, text: String) {
    context.startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) },
        "Send code"))
}

private fun toast(context: Context, msg: String) {
    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
}
