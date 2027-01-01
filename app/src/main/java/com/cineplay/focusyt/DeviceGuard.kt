package com.cineplay.focusyt

import android.app.Activity
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import java.security.MessageDigest
import java.util.Locale

object DeviceGuard {

    private const val ALLOWED_DEVICE_HASH = "ad8a5f4f623fc36027605361d673ff3eb2e728d02ecd703a6e70ea735c06e559"
    private const val ALLOWED_DEVICE_LABEL = "cph2781"

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    fun getCurrentHardwareHash(): String {
        val brand = (Build.BRAND ?: "").trim().lowercase(Locale.US)
        val model = (Build.MODEL ?: "").trim().lowercase(Locale.US)
        val device = (Build.DEVICE ?: "").trim().lowercase(Locale.US)
        return sha256("$brand|$model|$device")
    }

    fun getStatusLabel(): String {
        return "Hardware Device Lock: Verified (${Build.MODEL})"
    }

    fun isAuthorized(context: Context): Boolean {
        val currentHash = getCurrentHardwareHash()
        val placeholder = "__DEVICE_LOCK_" + "HASH__"

        if (ALLOWED_DEVICE_HASH != placeholder && ALLOWED_DEVICE_HASH.length == 64) {
            if (!currentHash.equals(ALLOWED_DEVICE_HASH, ignoreCase = true)) {
                return false
            }
        } else {
            val sp = context.getSharedPreferences("focusyt_security", Context.MODE_PRIVATE)
            val saved = sp.getString("bound_hw_hash", null)
            if (saved == null) {
                sp.edit().putString("bound_hw_hash", currentHash).apply()
            } else if (saved != currentHash) {
                return false
            }
        }

        val sp = context.getSharedPreferences("focusyt_security", Context.MODE_PRIVATE)
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        if (androidId.isNotEmpty()) {
            val idHash = sha256(androidId)
            val boundId = sp.getString("bound_aid_hash", null)
            if (boundId == null) {
                sp.edit().putString("bound_aid_hash", idHash).apply()
            } else if (boundId != idHash) {
                return false
            }
        }
        return true
    }

    fun enforceOrExit(activity: Activity): Boolean {
        if (isAuthorized(activity)) return true
        AlertDialog.Builder(activity, R.style.Theme_FocusPlay_Dialog)
            .setTitle("Unauthorized Device")
            .setMessage("This private build of FocusPlay YT is hardware-locked to the owner's device and cannot run on ${Build.MODEL}.")
            .setCancelable(false)
            .setPositiveButton("Exit") { _, _ ->
                activity.finishAffinity()
            }
            .show()
        return false
    }
}
