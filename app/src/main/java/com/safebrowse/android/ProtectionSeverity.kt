package com.safebrowse.android

internal enum class ProtectionSeverity(val title: String, val summary: String) {
    LOW("Low", "Notification only. Scanning continues."),
    MEDIUM("Medium", "Warning popup with a 5-second wait."),
    HIGH("High", "Go to Home when Accessibility is enabled, then show a warning."),
    VERY_HIGH("Very High", "30-second reflection, 2-minute cooldown, 2-second hold."),
    EXTREME("Extreme", "60-second reflection, 5-minute cooldown, 5-second hold.");

    companion object {
        fun fromPreference(value: String?): ProtectionSeverity =
            values().firstOrNull { it.name == value } ?: LOW
    }

    val movesToHome: Boolean get() = ordinal >= HIGH.ordinal

    val reflectionMillis: Long
        get() = when (this) {
            MEDIUM -> 5_000L
            VERY_HIGH -> 30_000L
            EXTREME -> 60_000L
            else -> 0L
        }

    val cooldownMillis: Long
        get() = when (this) {
            VERY_HIGH -> 120_000L
            EXTREME -> 300_000L
            else -> 0L
        }

    val holdMillis: Long
        get() = when (this) {
            VERY_HIGH -> 2_000L
            EXTREME -> 5_000L
            else -> 0L
        }

    val warningMessage: String
        get() = when (this) {
            LOW -> "Potentially explicit content was detected."
            MEDIUM -> "Potentially explicit content detected. Take a moment. Is this really what you want to be looking at?"
            HIGH -> "Try to protect your eyes and soul. Remember that how you use your eyes and time matters."
            VERY_HIGH -> "STOP AND REFLECT. You installed SafeBrowse for a reason. Protect your attention, your eyes, and your values."
            EXTREME -> "Try to protect your eyes and soul. You will be questioned about how you used your eyes and time in the afterlife. Step away and make a deliberate choice."
        }
}
