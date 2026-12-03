package net.ryuya_dev.galaxyreload

internal object ReloadFirmware {
    fun isCandidate(sdk: Int, manufacturer: String?): Boolean =
        sdk >= 36 && "samsung".equals(manufacturer, ignoreCase = true)
}
