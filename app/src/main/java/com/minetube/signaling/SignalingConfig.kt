package com.minetube.signaling

/**
 * Firebase project config, taken from the project's google-services.json.
 *
 * These values are NOT secrets (they ship in every Firebase app); access is controlled by the
 * Realtime Database rules. If left blank, Firebase signaling is disabled and the app falls back to
 * the manual copy/paste code, so the app always builds with no setup.
 */
object SignalingConfig {
    const val API_KEY = "AIzaSyAA5HoTsTv7v_vWQv3k1bnH0E6B_MKjEHI"
    const val APP_ID = "1:798346524233:android:bdc7fbc0f2f281a2a1b198"
    const val PROJECT_ID = "minetube-f6e8e"
    const val DATABASE_URL = "https://minetube-f6e8e-default-rtdb.asia-southeast1.firebasedatabase.app"

    fun isConfigured(): Boolean =
        API_KEY.isNotBlank() && APP_ID.isNotBlank() && PROJECT_ID.isNotBlank() && DATABASE_URL.isNotBlank()
}
