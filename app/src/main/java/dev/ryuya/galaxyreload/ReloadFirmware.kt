package dev.ryuya.galaxyreload

internal object ReloadFirmware {
    fun isCandidate(sdk: Int, manufacturer: String?): Boolean =
        sdk >= 37 && "samsung".equals(manufacturer, ignoreCase = true)
}
