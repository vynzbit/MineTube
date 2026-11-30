# MineTube

**Watch movies with one friend — your screen, full-screen, _with the movie sound_.**

MineTube is a tiny, open-source Android app for 1‑to‑1 "watch together". One person shares their
screen; the friend sees it full-screen and hears the movie. It's peer‑to‑peer (WebRTC) — there's
no server to run and nothing to pay for. You just send the friend the APK on WhatsApp.

It was built to fix the two things that make Meet/Discord painful for this:

1. **Movie sound actually comes through**, and **muting your mic does _not_ mute the movie.**
   System (movie) audio is captured separately and always travels; your mic is mixed on top only
   when it's on.
2. **No junk popups, no accounts, no ads.** Two buttons: *Share* and *Join*.

---

## ⚠️ One hard limit (true for every app, not just this one)

**Netflix / JioHotstar / Prime Video / Disney+ will show a BLACK screen.** Those apps use DRM
(copy protection) that blocks all screen capture at the hardware level — Meet and Discord fail the
same way, and no app can get around it.

**What works great:** your own video files (MP4/MKV), YouTube, and anything in a web browser.

---

## Requirements

- **Android 11 (API 30) or newer** on both phones (system‑audio capture needs this).
- The sharer and viewer both install the same APK.

## How to use

**Sharer (shows the movie):**
1. Open MineTube → **Share my screen** → **Start sharing** → allow the screen‑capture prompt.
2. **Send the code** it shows you to your friend on WhatsApp.
3. Paste the **reply code** your friend sends back → **Connect**.
4. Open your movie. Use **Mic on/off** any time — the movie sound keeps going either way.

**Viewer (watches):**
1. Open MineTube → **Join a friend** → paste the code your friend sent → **Connect**.
2. **Send the reply code** back to your friend on WhatsApp.
3. When they connect, the movie opens **full‑screen**. Tap **Leave** to exit.

> The codes are how the two phones find each other. There's no server — the code _is_ the
> connection. You already share the APK on WhatsApp, so sharing one code there is no extra step.

## Privacy

Fully peer‑to‑peer. Video/audio go **directly** between the two phones (encrypted by WebRTC).
When a direct path isn't possible (strict mobile networks), traffic may relay through a free public
TURN server for connectivity only. No MineTube server exists; nothing is recorded or uploaded.

---

## Build it yourself

### Option A — GitHub Actions (no tools needed)
Push to GitHub; the workflow in `.github/workflows/build.yml` builds a debug APK and uploads it as
an artifact you can download. (Already wired up.)

### Option B — Local build
Requires **JDK 17** and the **Android SDK** (platform 35, build‑tools 35). Then:

```bash
# Windows
gradlew.bat :app:assembleDebug
# macOS/Linux
./gradlew :app:assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. Send that file to your friend; they
enable "install from unknown sources" and install it.

## Tech

Native Kotlin + Jetpack Compose · WebRTC (`io.getstream:stream-webrtc-android`) ·
`MediaProjection` (screen) · `AudioPlaybackCapture` (system audio) · manual copy/paste signaling
(STUN + free TURN for NAT traversal). minSdk 30, targetSdk 35.

The one clever bit: system audio is injected into the outgoing WebRTC stream via the audio device
module's `AudioRecordDataCallback` — mixed with the mic when it's on, or used alone when the mic is
muted — so the movie sound is independent of the mic. See
[`SystemAudioCapturer.kt`](app/src/main/java/com/minetube/capture/SystemAudioCapturer.kt).

## License

MIT — see [LICENSE](LICENSE).
