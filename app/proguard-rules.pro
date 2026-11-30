# Keep WebRTC classes (JNI-bound; must not be stripped/renamed).
-keep class org.webrtc.** { *; }
-keep class io.getstream.webrtc.** { *; }
-dontwarn org.webrtc.**
