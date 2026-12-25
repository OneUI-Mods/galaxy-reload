package net.ryuya_dev.galaxyreload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** ReloadContract の APK 永続キャッシュとキー無効化・フォールバックを検証するテスト。 */
class ReloadContractCacheTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun cacheKeyInvalidatesOnAnyMetadataChange() {
        val base = ReloadContract.buildApkCacheKey(
            systemUiApk = "/system/priv-app/SystemUI/SystemUI.apk",
            length = 50_000_000L,
            lastModified = 1_700_000_000L,
            moduleVersion = 21,
            fingerprint = "vendor/device/fp1",
            schemaVersion = 1,
        )

        assertNotEquals(base, ReloadContract.buildApkCacheKey("/system/priv-app/SystemUI/Other.apk", 50_000_000L, 1_700_000_000L, 21, "vendor/device/fp1", 1))
        assertNotEquals(base, ReloadContract.buildApkCacheKey("/system/priv-app/SystemUI/SystemUI.apk", 50_000_001L, 1_700_000_000L, 21, "vendor/device/fp1", 1))
        assertNotEquals(base, ReloadContract.buildApkCacheKey("/system/priv-app/SystemUI/SystemUI.apk", 50_000_000L, 1_700_000_001L, 21, "vendor/device/fp1", 1))
        assertNotEquals(base, ReloadContract.buildApkCacheKey("/system/priv-app/SystemUI/SystemUI.apk", 50_000_000L, 1_700_000_000L, 22, "vendor/device/fp1", 1))
        assertNotEquals(base, ReloadContract.buildApkCacheKey("/system/priv-app/SystemUI/SystemUI.apk", 50_000_000L, 1_700_000_000L, 21, "vendor/device/fp2", 1))
        assertNotEquals(base, ReloadContract.buildApkCacheKey("/system/priv-app/SystemUI/SystemUI.apk", 50_000_000L, 1_700_000_000L, 21, "vendor/device/fp1", 2))
    }

    @Test
    fun matchesApkCachedReusesPersistedResultAndRescansOnKeyChange() {
        val cacheFile = File(tempFolder.root, "cache/contract-cache.properties")
        var scanCount = 0

        val key1 = ReloadContract.buildApkCacheKey("/system/SystemUI.apk", 100L, 200L, 21, "fp-1")
        assertTrue(ReloadContract.matchesApkCached(cacheFile, key1) { scanCount++; true })
        assertTrue(ReloadContract.matchesApkCached(cacheFile, key1) { scanCount++; false })
        assertEquals(1, scanCount)

        // キーが変わると再スキャンし、false の結果もキャッシュされる
        val key2 = ReloadContract.buildApkCacheKey("/system/SystemUI.apk", 101L, 200L, 21, "fp-1")
        assertFalse(ReloadContract.matchesApkCached(cacheFile, key2) { scanCount++; false })
        assertFalse(ReloadContract.matchesApkCached(cacheFile, key2) { scanCount++; true })
        assertEquals(2, scanCount)
    }

    @Test
    fun simultaneousCacheMissesRunOneScanAndLeaveOtherTemporaryFilesAlone() {
        val cacheFile = File(tempFolder.root, "contract-cache.properties")
        val foreignTemp = tempFolder.newFile("contract-cache.properties.tmp")
        foreignTemp.writeText("他の処理の一時ファイル")
        val scans = AtomicInteger()
        val start = CyclicBarrier(6)
        val pool = Executors.newFixedThreadPool(6)
        try {
            val workers = List(6) {
                pool.submit<Boolean> {
                    start.await(5, TimeUnit.SECONDS)
                    ReloadContract.matchesApkCached(cacheFile, "shared") {
                        scans.incrementAndGet()
                        false
                    }
                }
            }
            workers.forEach { assertFalse(it.get(10, TimeUnit.SECONDS)) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, scans.get())
        assertEquals("他の処理の一時ファイル", foreignTemp.readText())
        assertTrue(File(tempFolder.root, "contract-cache.properties.lock").isFile)
        assertEquals(listOf(foreignTemp), tempFolder.root.listFiles()!!.filter { it.extension == "tmp" })
    }

    @Test
    fun failedReplacementCleansOnlyOwnTemporaryFileAndDoesNotRepeatScan() {
        val destination = tempFolder.newFolder("contract-cache.properties")
        val foreignTemp = tempFolder.newFile("contract-cache.properties.other.tmp")
        var scans = 0
        assertTrue(ReloadContract.matchesApkCached(destination, "key") { scans++; true })
        assertEquals(1, scans)
        assertTrue(destination.isDirectory)
        assertEquals(listOf(foreignTemp), tempFolder.root.listFiles()!!.filter { it.extension == "tmp" })
    }

    @Test
    fun scannerExceptionIsPropagatedOnceAndReleasesTheLock() {
        val cacheFile = File(tempFolder.root, "contract-cache.properties")
        var scans = 0
        val failure = IOException()
        val thrown = assertThrows(IOException::class.java) {
            ReloadContract.matchesApkCached(cacheFile, "key") { scans++; throw failure }
        }
        assertSame(failure, thrown)
        assertEquals(1, scans)
        assertFalse(cacheFile.exists())
        assertTrue(ReloadContract.matchesApkCached(cacheFile, "key") { true })
        assertTrue(cacheFile.isFile)
    }

    @Test
    fun matchesApkCachedFallsBackCleanlyWhenCacheIsCorruptOrUnwritable() {
        // 破損ファイルからの回復
        val corruptFile = File(tempFolder.root, "corrupt.properties")
        corruptFile.writeText("key=abc\nmatched=not_a_bool\n")
        var scans = 0
        assertTrue(ReloadContract.matchesApkCached(corruptFile, "abc") { scans++; true })
        assertEquals(1, scans)
        assertTrue(ReloadContract.matchesApkCached(corruptFile, "abc") { scans++; false })
        assertEquals(1, scans)

        // 書込不能パス（親が通常ファイル）でも例外を投げず無キャッシュで実行できる
        val blockerFile = tempFolder.newFile("not-a-directory")
        val unwritable = File(blockerFile, "contract-cache.properties")
        assertTrue(ReloadContract.matchesApkCached(unwritable, "k1") { scans++; true })
        assertEquals(2, scans)
    }
}
