package dev.ryuya.galaxyreload

internal object ReloadFirmware {
    fun isCandidate(sdk: Int, manufacturer: String?, model: String?, device: String?): Boolean =
        sdk >= 37 && "samsung".equals(manufacturer, ignoreCase = true) &&
            model == "SM-S948Q" && device == "m3q"
}
