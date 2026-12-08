package net.ryuya_dev.galaxyreload

/** 対象ファームウェアの最低 SDK 条件を判定する。端末メーカー名ではなく実際の SystemUI 契約一致で動作可否を決める。 */
internal object ReloadFirmware {
    const val MIN_SDK = 36

    /** SDK バージョンが対応範囲内かを返す。 */
    fun isCandidate(sdk: Int): Boolean = sdk >= MIN_SDK

    /** 既存呼び出し互換用のオーバーロード。メーカー名による制限は行わず SDK 条件のみで判定する。 */
    fun isCandidate(sdk: Int, @Suppress("UNUSED_PARAMETER") manufacturer: String?): Boolean =
        isCandidate(sdk)
}
