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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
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
import com.minetube.bg.BackgroundSetup
import com.minetube.share.ShareSession
import com.minetube.signaling.SignalingConfig
import com.minetube.viewer.ViewSession
import com.minetube.viewer.ViewerService
import kotlinx.coroutines.delay
import org.webrtc.AudioTrack
import org.webrtc.PeerConnection
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/* ---------- design tokens ---------- */

private val Ink1 = Color(0xFF0D1426)
private val Ink2 = Color(0xFF070A12)
private val CardBg = Color(0xFF131B2E)
private val CardBorder = Color(0xFF263450)
private val TextHi = Color(0xFFEAF0FB)
private val TextMut = Color(0xFF8795AD)
private val AccentA = Color(0xFF5B8CFF)
private val AccentB = Color(0xFF8B5CF6)
private val Danger = Color(0xFFE2556B)

private val AppFont = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
    Font(R.font.poppins_bold, FontWeight.Bold),
    Font(R.font.poppins_black, FontWeight.Black),
)
private val accent = Brush.horizontalGradient(listOf(AccentA, AccentB))
private val bgBrush = Brush.verticalGradient(listOf(Ink1, Ink2))

private enum class Screen { HOME, SHARE, JOIN }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = AccentA, background = Ink2, surface = CardBg)) {
                CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = AppFont, color = TextHi)) {
                    Box(Modifier.fillMaxSize().background(bgBrush)) { AppRoot() }
                }
            }
        }
    }
}

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    var screen by remember { mutableStateOf(Screen.HOME) }
    // An active service-backed session takes over the UI, so returning from the background (e.g.
    // tapping the notification) resumes the live session instead of showing Home.
    val shareActive = ShareSession.state.collectAsState().value !is ShareSession.State.Idle
    val viewActive = ViewSession.state.collectAsState().value !is ViewSession.State.Idle
    var bgPrompted by remember {
        mutableStateOf(context.getSharedPreferences("minetube", Context.MODE_PRIVATE).getBoolean("bg_prompted", false))
    }
    when {
        shareActive || screen == Screen.SHARE -> ShareScreen { screen = Screen.HOME }
        viewActive || screen == Screen.JOIN -> JoinScreen { screen = Screen.HOME }
        else -> HomeScreen({ screen = Screen.SHARE }, { screen = Screen.JOIN })
    }
    // One-time "keep alive in background" prompt, shown once a session is active.
    if ((shareActive || viewActive) && !bgPrompted &&
        (!BackgroundSetup.isBatteryExempt(context) || BackgroundSetup.isXiaomi())
    ) {
        BackgroundSetupDialog {
            context.getSharedPreferences("minetube", Context.MODE_PRIVATE)
                .edit().putBoolean("bg_prompted", true).apply()
            bgPrompted = true
        }
    }
}

@Composable
private fun BackgroundSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(color = CardBg, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(22.dp)) {
                Text("Keep connection alive", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextHi)
                Spacer(Modifier.height(8.dp))
                Text("Let MineTube run in the background so your watch session doesn't drop when you " +
                    "switch apps or lock the screen.", fontSize = 14.sp, color = TextMut)
                Spacer(Modifier.height(18.dp))
                GradientButton("Allow background", null) { BackgroundSetup.requestBatteryExemption(context) }
                if (BackgroundSetup.isXiaomi()) {
                    Spacer(Modifier.height(10.dp))
                    GhostButton("Open Autostart (Xiaomi)", null) { BackgroundSetup.openAutostartSettings(context) }
                    Spacer(Modifier.height(4.dp))
                    Text("On Xiaomi, turn Autostart ON in the screen that opens.",
                        fontSize = 11.sp, color = TextMut)
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    TextButton(onClick = onDismiss) { Text("Done", color = TextMut) }
                }
            }
        }
    }
}

/* ----------------------------- HOME ----------------------------- */

@Composable
private fun HomeScreen(onShare: () -> Unit, onJoin: () -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        LogoMark()
        Spacer(Modifier.height(22.dp))
        Text("MineTube", fontSize = 40.sp, fontWeight = FontWeight.Black, color = TextHi)
        Spacer(Modifier.height(8.dp))
        Text("Watch anything together, in sync.", fontSize = 15.sp, color = TextMut)
        Spacer(Modifier.weight(1f))
        GradientButton("Share my screen", Icons.Filled.Share, onClick = onShare)
        Spacer(Modifier.height(14.dp))
        GhostButton("Join a friend", Icons.Filled.PlayArrow, onJoin)
        Spacer(Modifier.height(20.dp))
        Text("One shares, the other joins", fontSize = 12.sp, color = TextMut)
        Spacer(Modifier.weight(1.3f))
    }
}

@Composable
private fun LogoMark() {
    Box(
        Modifier.size(78.dp)
            .shadow(22.dp, RoundedCornerShape(24.dp), spotColor = AccentB, ambientColor = AccentA)
            .clip(RoundedCornerShape(24.dp)).background(accent),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(44.dp)) }
}

/* ----------------------------- SHARE ----------------------------- */

@Composable
private fun ShareScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by ShareSession.state.collectAsState()
    var answerInput by remember { mutableStateOf("") }
    var micMuted by remember { mutableStateOf(false) }

    val leave = { context.startService(ScreenShareService.stopIntent(context)); onBack() }
    val minimize = { (context as? ComponentActivity)?.moveTaskToBack(true); Unit }
    // While sharing, Back minimizes (keeps the share alive with its notification); only the
    // Stop button / notification actually stops it. Before sharing, Back just goes Home.
    BackHandler(onBack = when (state) {
        is ShareSession.State.Idle, is ShareSession.State.Failed -> leave
        else -> minimize
    })
    KeepScreenOn()

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            ContextCompat.startForegroundService(
                context, ScreenShareService.startIntent(context, result.resultCode, data))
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

    val transient = state
    if (transient is ShareSession.State.Starting || transient is ShareSession.State.Connecting) {
        CenterLoading(if (transient is ShareSession.State.Starting) "Starting…" else "Connecting…")
        return
    }
    Page("Share my screen") {
        when (val s = state) {
            is ShareSession.State.Idle -> {
                Body("Start, then send your friend the code. They tap Join and send one back.")
                Spacer(Modifier.height(22.dp))
                GradientButton("Start sharing", Icons.Filled.Share) { permLauncher.launch(sharePerms()) }
            }
            is ShareSession.State.WaitingForViewer -> {
                if (SignalingConfig.isConfigured()) {
                    Text("Share this code with your friend", color = TextHi,
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(16.dp))
                    BigCode(s.offerCode)
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GhostSmall("Copy") { copyToClipboard(context, s.offerCode); toast(context, "Copied") }
                        Spacer(Modifier.size(12.dp))
                        Box(Modifier.weight(1f)) {
                            GradientButton("Send on WhatsApp", null, 52.dp) {
                                shareText(context, "Watch with me on MineTube — tap \"Join a friend\" and enter code: ${s.offerCode}")
                            }
                        }
                    }
                    Spacer(Modifier.height(26.dp))
                    Loading("Waiting for your friend to join…")
                } else {
                    Step("1", "Send this code — they tap Join")
                    Spacer(Modifier.height(12.dp))
                    CodeCard(s.offerCode)
                    Spacer(Modifier.height(26.dp))
                    Step("2", "Paste their reply code")
                    Spacer(Modifier.height(12.dp))
                    CodeField(answerInput, "Friend's reply code") { answerInput = it }
                    Spacer(Modifier.height(14.dp))
                    GradientButton("Connect", null) {
                        val d = SignalBlob.decode(answerInput)
                        when {
                            d == null -> toast(context, "Not a MineTube code. Paste your friend's full reply code.")
                            d.kind == SignalBlob.Kind.OFFER ->
                                toast(context, "That's a Share code — your friend must tap 'Join a friend' and send you THEIR reply.")
                            else -> ShareSession.submitAnswer(d.sdp)
                        }
                    }
                }
            }
            is ShareSession.State.Live -> {
                Pill("Connected — open your movie. Your friend will see it with sound.")
                Spacer(Modifier.height(22.dp))
                MicButton(micMuted) { micMuted = !micMuted; ShareSession.micMuted = micMuted }
                Spacer(Modifier.height(6.dp))
                Text(if (micMuted) "Mic muted — only the movie sound is sent." else "Mic on — friend hears you + the movie.",
                    fontSize = 12.sp, color = TextMut)
                Spacer(Modifier.height(22.dp))
                SolidButton("Stop sharing", Danger, leave)
            }
            is ShareSession.State.Failed -> {
                Text("Problem: ${s.reason}", color = Danger)
                Spacer(Modifier.height(16.dp))
                GradientButton("Try again", null) { ShareSession.setState(ShareSession.State.Idle) }
            }
            else -> {}
        }
    }
}

/* ----------------------------- JOIN ----------------------------- */

@Composable
private fun JoinScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var offerInput by remember { mutableStateOf("") }
    var hasMic by remember { mutableStateOf(false) }
    val state by ViewSession.state.collectAsState()
    val remoteTrack by ViewSession.remoteVideo.collectAsState()

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { hasMic = it }
    LaunchedEffect(Unit) {
        hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) permLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    // The connection lives in ViewerService, so the Activity never closes it. Back = minimize
    // (keep watching in the background, notification stays); Leave/Disconnect = actually stop.
    val disconnect = { context.startService(ViewerService.stopIntent(context)); onBack() }
    val minimize = { (context as? ComponentActivity)?.moveTaskToBack(true); Unit }

    val track = remoteTrack
    if (state is ViewSession.State.Live && track != null) {
        FullscreenVideo(track, onMinimize = minimize, onLeave = disconnect)
        return
    }

    when (val s = state) {
        is ViewSession.State.Connecting -> { BackHandler(onBack = disconnect); CenterLoading("Connecting…") }
        is ViewSession.State.Live -> { BackHandler(onBack = minimize); CenterLoading("Starting video…") }
        is ViewSession.State.ReplyReady -> {
            BackHandler(onBack = disconnect)
            Page("Join a friend") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(50)).background(accent),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.size(10.dp))
                    Text("Send this reply code back to your friend",
                        color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(12.dp))
                CodeCard(s.answerCode)
                Spacer(Modifier.height(22.dp))
                Loading("Waiting for your friend to connect…")
            }
        }
        is ViewSession.State.Failed -> {
            BackHandler(onBack = disconnect)
            Page("Join a friend") {
                Text("Problem: ${s.reason}", color = Danger)
                Spacer(Modifier.height(16.dp))
                GradientButton("Try again", null) { context.startService(ViewerService.stopIntent(context)) }
            }
        }
        is ViewSession.State.Idle -> {
            BackHandler(onBack = onBack)
            Page("Join a friend") {
                if (SignalingConfig.isConfigured()) {
                    Body("Enter the code your friend shared.")
                    Spacer(Modifier.height(14.dp))
                    CodeField(offerInput, "6-digit code") { input ->
                        offerInput = input.filter { it.isDigit() }.take(6)
                    }
                    Spacer(Modifier.height(14.dp))
                    GradientButton("Connect", Icons.Filled.PlayArrow) {
                        if (offerInput.length != 6) { toast(context, "Enter the 6-digit code"); return@GradientButton }
                        ContextCompat.startForegroundService(context, ViewerService.startIntentCode(context, offerInput))
                    }
                } else {
                    Body("Paste the code your friend sent you.")
                    Spacer(Modifier.height(14.dp))
                    CodeField(offerInput, "Friend's code") { offerInput = it }
                    Spacer(Modifier.height(14.dp))
                    GradientButton("Connect", Icons.Filled.PlayArrow) {
                        val decoded = SignalBlob.decode(offerInput)
                        if (decoded == null) {
                            toast(context, "Not a MineTube code. Paste the code your friend sent you."); return@GradientButton
                        }
                        if (decoded.kind == SignalBlob.Kind.ANSWER) {
                            toast(context, "That's a reply code. Paste the SHARE code from the person playing the movie."); return@GradientButton
                        }
                        ContextCompat.startForegroundService(context, ViewerService.startIntent(context, decoded.sdp))
                    }
                }
            }
        }
    }
}

/* ----------------------------- FULLSCREEN (VLC-style) ----------------------------- */

@Composable
private fun FullscreenVideo(track: VideoTrack, onMinimize: () -> Unit, onLeave: () -> Unit) {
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
    var micMuted by remember { mutableStateOf(ViewSession.micMuted) }

    BackHandler(onBack = onMinimize)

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
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        track.addSink(renderer)
        onDispose {
            track.removeSink(renderer)
            renderer.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.setDecorFitsSystemWindows(window, true)
                WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    LaunchedEffect(controls) { if (controls) { delay(3500); controls = false } }
    LaunchedEffect(unlockHint) { if (unlockHint) { delay(1800); unlockHint = false } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { renderer }, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().pointerInput(locked) {
            detectTapGestures(onTap = { if (locked) unlockHint = true else controls = !controls })
        })
        if (controls && !locked) {
            Row(
                Modifier.align(Alignment.TopCenter).systemBarsPadding().fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                Pillet("Leave", onLeave)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (ViewSession.micTrack != null) {
                        RoundIcon(if (micMuted) Icons.Filled.MicOff else Icons.Filled.Mic) {
                            micMuted = !micMuted; ViewSession.micMuted = micMuted
                        }
                        Spacer(Modifier.size(10.dp))
                    }
                    RoundIcon(Icons.Filled.Lock) { locked = true; controls = false }
                }
            }
        }
        if (locked && unlockHint) {
            Box(Modifier.align(Alignment.TopCenter).systemBarsPadding().padding(top = 14.dp)) {
                RoundIcon(Icons.Filled.Lock) { locked = false }
            }
        }
    }
}

/* ----------------------------- premium building blocks ----------------------------- */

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
private fun Page(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(22.dp).verticalScroll(rememberScrollState())) {
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextHi)
        Spacer(Modifier.height(22.dp))
        content()
    }
}

@Composable
private fun GradientButton(text: String, icon: ImageVector?, height: Dp = 58.dp, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(height)
            .shadow(16.dp, RoundedCornerShape(18.dp), spotColor = AccentB, ambientColor = AccentA)
            .clip(RoundedCornerShape(18.dp)).background(accent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp)); Spacer(Modifier.size(10.dp)) }
            Text(text, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun GhostButton(text: String, icon: ImageVector?, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(18.dp))
            .border(1.5.dp, CardBorder, RoundedCornerShape(18.dp))
            .background(Color(0x14FFFFFF)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = AccentA, modifier = Modifier.size(20.dp)); Spacer(Modifier.size(10.dp)) }
            Text(text, color = TextHi, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SolidButton(text: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(18.dp))
            .background(color.copy(alpha = 0.16f)).border(1.5.dp, color.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun MicButton(muted: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(18.dp))
            .then(if (muted) Modifier.background(Color(0x14FFFFFF)).border(1.5.dp, CardBorder, RoundedCornerShape(18.dp))
                  else Modifier.background(accent))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, null,
                tint = if (muted) TextHi else Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.size(10.dp))
            Text(if (muted) "Mic muted" else "Mic on", color = if (muted) TextHi else Color.White,
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, onClick: () -> Unit) {
    Box(
        Modifier.size(46.dp).clip(RoundedCornerShape(50)).background(Color(0x80000000)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
}

@Composable
private fun Pillet(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC000000)).clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) { Text(text, color = Color.White, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun CodeCard(code: String) {
    val context = LocalContext.current
    Column {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp)).padding(16.dp),
        ) { Text(code, fontSize = 11.sp, color = Color(0xFFAEBAD0), maxLines = 3) }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GhostSmall("Copy") { copyToClipboard(context, code); toast(context, "Copied") }
            Spacer(Modifier.size(12.dp))
            Box(Modifier.weight(1f)) {
                GradientButton("Send on WhatsApp", null, 52.dp) { shareText(context, code) }
            }
        }
    }
}

@Composable
private fun GhostSmall(text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(52.dp).clip(RoundedCornerShape(16.dp)).border(1.5.dp, CardBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = TextHi, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun CodeField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = Modifier.fillMaxWidth(), maxLines = 4,
        label = { Text(label) }, shape = RoundedCornerShape(16.dp),
        textStyle = TextStyle(fontFamily = AppFont, color = TextHi),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AccentA, unfocusedBorderColor = CardBorder,
            focusedLabelColor = AccentA, unfocusedLabelColor = TextMut,
            cursorColor = AccentA,
        ),
    )
}

@Composable private fun BigCode(code: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp)).padding(vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(code, fontSize = 40.sp, fontWeight = FontWeight.Black, color = TextHi,
            letterSpacing = 8.sp)
    }
}

@Composable private fun Loading(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), color = AccentA, strokeWidth = 2.dp)
        Text("   $text", color = TextHi)
    }
}

/** Full-screen, vertically + horizontally centered loader for transient states. */
@Composable private fun CenterLoading(text: String) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(Modifier.size(44.dp), color = AccentA, strokeWidth = 3.dp)
        Spacer(Modifier.height(18.dp))
        Text(text, color = TextHi, fontSize = 16.sp)
    }
}

@Composable private fun Body(text: String) = Text(text, color = Color(0xFFBFC9DA), fontSize = 14.sp)

@Composable private fun Step(num: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(RoundedCornerShape(50)).background(accent), contentAlignment = Alignment.Center) {
            Text(num, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.size(10.dp))
        Text(text, color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable private fun Pill(text: String) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg)
        .border(1.dp, CardBorder, RoundedCornerShape(16.dp)).padding(16.dp)) {
        Text(text, color = TextHi, fontSize = 15.sp)
    }
}

/* ----------------------------- helpers ----------------------------- */

private fun sharePerms(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    else arrayOf(Manifest.permission.RECORD_AUDIO)

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MineTube code", text))
}

private fun shareText(context: Context, text: String) {
    context.startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, "Send code"))
}

private fun toast(context: Context, msg: String) {
    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
}
