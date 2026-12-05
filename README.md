# MineTube

**Watch movies together with one friend — your screen, full‑screen, _with the movie sound_.**

MineTube is a small, open‑source Android app for 1‑to‑1 "watch together". One person shares their
screen; the friend sees it full‑screen and hears the movie. The video and audio go **peer‑to‑peer
(WebRTC)** directly between the two phones — there is no media server to run and nothing to pay for.

It was built to fix what makes Meet/Discord painful for this:

1. **Movie sound actually comes through** — captured as a loud media stream (not the quiet
   "phone‑call" audio) — and **muting your mic does _not_ mute the movie.**
2. **Low‑latency, full‑quality audio** (stereo, Opus music mode) that is independent of the
   sharer's own volume/brightness — the viewer controls their own volume.
3. **No junk popups, no ads, no account for the friend.** Share a **6‑digit code**, or reconnect
   to a saved friend.
4. **Keeps running in the background** (foreground service + notification) like Meet/Discord — the
   connection only ends from the notification / Disconnect.

---

## ⚠️ One hard limit (true for every app, not just this one)

**Netflix / JioHotstar / Prime Video / Disney+ show a BLACK screen.** Those apps use DRM
(copy‑protection) that blocks all screen capture at the hardware level — Meet and Discord fail the
same way, and no app can get around it.

**What works great:** your own video files (MP4/MKV), YouTube, and anything in a web browser.

---

## Requirements

- **Android 11 (API 30)+** on both phones (system‑audio capture + the foreground‑service types need it).
- Both people install the same APK.

## How to use

**Sharer (plays the movie):** Open MineTube → **Share my screen** → **Start** → allow the capture
prompt → a **6‑digit code** appears → send it to your friend. Open your movie. **Mic on/off** any
time — the movie sound keeps going either way.

**Viewer (watches):** Open MineTube → **Join a friend** → enter the **6‑digit code** → it connects
automatically and the movie opens **full‑screen**. Tap to show controls (mute / lock / leave).

> No big code to copy any more — the two phones rendezvous through a tiny room code. (If Firebase
> isn't configured, the app falls back to a manual copy/paste connection code, no backend needed.)

---

## How it works

```
 Sharer phone                                   Viewer phone
 ┌──────────────────────────┐                   ┌──────────────────────────┐
 │ MediaProjection (screen) │                   │                          │
 │ AudioPlaybackCapture     │   WebRTC (P2P)     │  SurfaceViewRenderer     │
 │   → mixed into WebRTC ────┼────── video ──────┼→ full-screen video       │
 │   audio via ADM callback │────── audio ──────┼→ media-stream playback   │
 │ Mic (optional, mutable)  │                   │  Mic (optional, mutable) │
 └──────────┬───────────────┘                   └──────────┬───────────────┘
            │           Firebase RTDB: rooms/{6-digit code}  │
            └────────── offer ───────────────► answer ───────┘
                       (STUN + free TURN for NAT traversal)
```

- **1‑to‑1 peer‑to‑peer** — media never touches a server; only the tiny signaling (offer/answer)
  passes through Firebase.
- **Roles:** the sharer captures + sends; the viewer receives + renders. Each runs in a foreground
  service so the connection survives backgrounding.

---

## Tech stack

### Platform & language
| | |
|---|---|
| Type | Native Android app (1‑to‑1 screen + system‑audio share) |
| Language | **Kotlin** |
| UI | **Jetpack Compose** (Material 3), single Activity |
| minSdk / targetSdk / compileSdk | **30 / 35 / 35** |
| Architecture | Peer‑to‑peer **WebRTC**, no media server |

### Real‑time media
| Concern | Technology |
|---|---|
| WebRTC engine | `io.getstream:stream-webrtc-android` **1.2.1** (libwebrtc fork) — pinned to 1.2.1 because 1.3.x stopped invoking the audio data callback |
| Screen capture | `MediaProjection` → `ScreenCapturerAndroid` → `VideoTrack` |
| System/movie audio | `AudioPlaybackCapture` (`AudioRecord`) injected into WebRTC via `JavaAudioDeviceModule.AudioRecordDataCallback` (mixed with mic, or mic‑independent) |
| Audio codec/path | **Opus** music mode (stereo, 128–160 kbps), output on `USAGE_MEDIA` (loud; auto‑routes to Bluetooth A2DP / wired / speaker) |
| Video | Hardware H.264 / VP8, ~5 Mbps, native resolution |
| Latency tuning | `audioJitterBufferFastAccelerate`, audio bitrate floor + priority, 60 ms capture buffer |
| NAT traversal | Google **STUN** + Metered free **TURN** fallback |

### Signaling
| | |
|---|---|
| Primary | **Firebase Realtime Database** (free Spark tier) — 6‑digit room code at `rooms/{code}`; initialized programmatically (named `FirebaseApp`, **no google‑services plugin**, so the project builds with no setup) |
| Libraries | `firebase-bom 33.7.0`, `firebase-database-ktx` |
| Fallback | Manual copy/paste SDP code (gzip + Base64), zero backend |

### Android components
- **Foreground services:** `ScreenShareService` (`mediaProjection|microphone`), `ViewerService`
  (`microphone|mediaPlayback`) — background persistence, `stopWithTask=false`, ongoing notification
  with Disconnect + tap‑to‑return.
- **State bridges:** `ShareSession` / `ViewSession` singletons using **Coroutines + StateFlow**.
- **Background permission:** standard `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` system popup.

### UI / design
- Compose BOM **2024.12.01**, Material 3, `material-icons-extended`
- **Poppins** font (bundled static weights), gradient brand + buttons, adaptive launcher icon,
  VLC‑style lock in the full‑screen viewer.

### Build & tooling
| | |
|---|---|
| Build | **Gradle 8.11.1** (Kotlin DSL) + **AGP 8.7.3** |
| Kotlin / Compose compiler | **2.1.0** |
| JDK | **17** (Temurin) |
| ABIs | arm64‑v8a, armeabi‑v7a (ARM only) |
| Release | Signed (local keystore), minify off (protects WebRTC JNI) |
| CI | GitHub Actions (`.github/workflows/build.yml`) |
| Tests | JUnit (signaling codec) + on‑device `adb`/logcat verification |

---

## Project structure

```
app/src/main/java/com/minetube/
├── MainActivity.kt            # Compose UI: Home / Share / Join / full-screen viewer
├── capture/
│   ├── ScreenShareService.kt  # foreground service: screen + system-audio capture (sharer)
│   └── SystemAudioCapturer.kt # AudioPlaybackCapture → WebRTC audio injection + mic mix
├── viewer/
│   ├── ViewerService.kt       # foreground service: viewer connection (survives background)
│   └── ViewSession.kt         # viewer state bridge (StateFlow)
├── share/ShareSession.kt      # sharer state bridge (StateFlow)
├── rtc/
│   ├── RtcFactory.kt          # PeerConnectionFactory + ADM (USAGE_MEDIA, stereo)
│   ├── WebRtcManager.kt       # PeerConnection, offer/answer, SDP tuning, bitrate
│   ├── IceServers.kt          # STUN + TURN
│   └── SignalBlob.kt          # manual copy/paste code (gzip+Base64)
├── signaling/
│   ├── FirebaseSignaling.kt   # Firebase RTDB room create/join
│   ├── SignalingConfig.kt     # Firebase client config (fill from google-services.json)
│   └── RoomCode.kt            # 6-digit code
└── bg/BackgroundSetup.kt      # battery-optimization popup helper
```

---

## Build it yourself

### Debug (easiest)
```bash
# Windows:  gradlew.bat :app:assembleDebug
./gradlew :app:assembleDebug   # → app/build/outputs/apk/debug/app-debug.apk
```
Requires **JDK 17** + Android SDK (platform 35, build‑tools 35). Or push to GitHub and let the
Actions workflow build it.

### Release (signed)
Create `keystore.properties` in the repo root (git‑ignored):
```properties
storeFile=minetube-release.jks
storePassword=…
keyAlias=…
keyPassword=…
```
Then `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.

### Use your own Firebase (optional — enables the 6‑digit code)
1. Create a free Firebase project → add **Realtime Database**.
2. Add an Android app, download `google-services.json`.
3. Copy its values into [`SignalingConfig.kt`](app/src/main/java/com/minetube/signaling/SignalingConfig.kt)
   (`API_KEY`, `APP_ID`, `PROJECT_ID`, `DATABASE_URL`).
4. Set the Realtime Database rules to allow the `rooms` node:
   ```json
   { "rules": { "rooms": { "$code": { ".read": true, ".write": true } } } }
   ```
Leave `SignalingConfig` blank to disable Firebase and use the manual copy/paste code instead.

---

## Privacy

Fully peer‑to‑peer. Video/audio go **directly** between the two phones (encrypted by WebRTC). Only
the small signaling (offer/answer SDP) passes through Firebase, and on strict networks media may
relay through a free public TURN server for connectivity. No MineTube server exists; nothing is
recorded or uploaded.

## License

MIT — see [LICENSE](LICENSE).
