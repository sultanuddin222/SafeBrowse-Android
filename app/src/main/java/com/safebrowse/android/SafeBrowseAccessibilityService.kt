package com.safebrowse.android

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Does not inspect windows or UI content. It only exposes the user-authorized
 * global Home and Lock actions used by higher protection levels.
 */
class SafeBrowseAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile private var activeService: SafeBrowseAccessibilityService? = null

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = ComponentName(context, SafeBrowseAccessibilityService::class.java)
            return enabled.split(':')
                .mapNotNull { ComponentName.unflattenFromString(it) }
                .any { it == expected }
        }

        fun goHome(): Boolean =
            activeService?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true

        fun lockDevice(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            return activeService?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally do not read other apps' windows, text, or UI hierarchy.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }
}
