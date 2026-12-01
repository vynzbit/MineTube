package com.minetube.bg

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/**
 * Helpers to make the connection survive in the background like a standard app.
 *
 * - Battery optimization: there IS a standard system popup (ACTION_REQUEST_IGNORE_BATTERY_
 *   OPTIMIZATIONS) — the same one WhatsApp/Meet use.
 * - Xiaomi "Autostart": there is NO Android/Xiaomi API to toggle it or show a popup, so the best
 *   possible (what other apps do) is to deep-link to the MIUI Autostart settings screen.
 */
object BackgroundSetup {

    private const val TAG = "MineTube/BgSetup"

    fun isBatteryExempt(ctx: Context): Boolean {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    @SuppressLint("BatteryLife")
    fun requestBatteryExemption(ctx: Context) {
        if (isBatteryExempt(ctx)) return
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${ctx.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(direct)
        } catch (t: Throwable) {
            Log.w(TAG, "battery exemption dialog failed, opening settings list", t)
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {}
        }
    }

    fun isXiaomi(): Boolean {
        val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")
    }

    /** Opens the MIUI/HyperOS Autostart screen; falls back to this app's App Info page. */
    fun openAutostartSettings(ctx: Context): Boolean {
        val autostart = Intent().setComponent(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ctx.packageManager.resolveActivity(autostart, 0) != null) {
            try { ctx.startActivity(autostart); return true } catch (t: Throwable) {
                Log.w(TAG, "autostart intent failed", t)
            }
        }
        // Fallback: App Info page (always available), where Autostart is also reachable on MIUI.
        return try {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${ctx.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (_: Throwable) {
            false
        }
    }
}
