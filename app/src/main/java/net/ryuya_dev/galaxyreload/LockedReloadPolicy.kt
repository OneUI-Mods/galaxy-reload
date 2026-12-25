package net.ryuya_dev.galaxyreload

/** 明示的に選択した場合のみロック画面を維持したまま再読み込みし、解除状態を引き継がない。 */
internal object LockedReloadPolicy {
    fun rejection(
        user: Int,
        credentialReady: Boolean,
        interactive: Boolean,
        locked: Boolean,
    ): String? =
        when {
            user != 0 -> "UNSUPPORTED_USER"
            !credentialReady -> "USER_LOCKED"
            !interactive -> "SCREEN_OFF"
            !locked -> "NOT_LOCKED"
            else -> null
        }
}
