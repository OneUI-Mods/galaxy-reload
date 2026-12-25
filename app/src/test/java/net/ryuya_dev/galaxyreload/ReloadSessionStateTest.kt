package net.ryuya_dev.galaxyreload

import io.github.libxposed.api.XposedInterface.HookHandle
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.Properties
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReloadSessionStateTest {
    private val mediator = Any()
    private val ticket = ReloadTicket(1, 0, 100L, "12345678-1234-1234-1234-123456789abc")

    private fun assertSessionCleared(state: ReloadSessionState) {
        // 非稼働時はスナップショットが常に空になるため、実際に参照を解放したことも確認する。
        fun field(name: String) = state.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(state)
        assertNull(state.activeSnapshot())
        assertNull(field("mediator"))
        assertNull(field("ticket"))
        assertEquals(0L, field("deadline"))
    }

    @Test
    fun onlyCompletionPublishesAResultAndReleasesReferences() {
        val results = mutableListOf<Properties>()
        val state = ReloadSessionState { results.add(it) }
        assertTrue(state.activate(mediator, ticket, 5000L))
        assertTrue(results.isEmpty())
        assertTrue(state.completeResumed(ticket, 123) {})
        assertFalse(state.completeResumed(ticket, 123) {})
        val result = results.single()
        assertEquals("resumed", result.getProperty("phase"))
        assertEquals("123", result.getProperty("pid"))
        assertEquals(ticket, ReloadTicket.parse(result))
        assertSessionCleared(state)
    }

    @Test
    fun cancellationReturnsMediatorOnceWithoutPublishingAResult() {
        val state = ReloadSessionState { error("中断した要求の結果を書き込んだ") }
        assertTrue(state.activate(mediator, ticket, 5000L))
        assertSame(mediator, state.finish(true) {})
        assertNull(state.finish(true) {})
        assertSessionCleared(state)
    }

    private fun hook(onUnhook: () -> Unit): HookHandle =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HookHandle::class.java)) { _, method, _ ->
            check(method.name == "unhook")
            onUnhook()
            null
        } as HookHandle

    @Test
    fun concurrentStopsReleaseEveryHookAndNotifyOnlyOnce() {
        val state = ReloadSessionState { error("停止時に結果を書き込んだ") }
        val unhooks = List(32) { AtomicInteger() }
        for (count in unhooks) {
            assertTrue(state.registerHook(hook { count.incrementAndGet() }))
        }
        state.commitHooks()
        assertTrue(state.activate(mediator, ticket, 5000L))
        val clears = AtomicInteger()
        val notifications = AtomicInteger()
        val start = CyclicBarrier(8)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val workers = List(8) {
                pool.submit {
                    start.await(5, TimeUnit.SECONDS)
                    repeat(100) {
                        state.stop(clearCallbacks = { clears.incrementAndGet() }) { owner, releaseHooks ->
                            assertSame(mediator, owner)
                            notifications.incrementAndGet()
                            releaseHooks()
                        }
                    }
                }
            }
            // 各スレッドの例外やタイムアウトもテスト失敗として扱う。
            workers.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, notifications.get())
        assertEquals(1, clears.get())
        unhooks.forEach { assertEquals(1, it.get()) }
    }

    @Test
    fun sleepCancellationAndResumedWriteAreMutuallyExclusive() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(200) {
                val writes = AtomicInteger()
                val state = ReloadSessionState { writes.incrementAndGet() }
                assertTrue(state.activate(mediator, ticket, 5000L))
                val clears = AtomicInteger()
                val start = CyclicBarrier(2)
                val cancel = pool.submit<Any?> {
                    start.await(5, TimeUnit.SECONDS)
                    state.finish(true) { clears.incrementAndGet() }
                }
                val resume = pool.submit<Boolean> {
                    start.await(5, TimeUnit.SECONDS)
                    state.completeResumed(
                        expectedTicket = ticket,
                        pid = 123,
                        clearCallbacks = { clears.incrementAndGet() },
                    )
                }
                val restoreOwner = cancel.get(10, TimeUnit.SECONDS)
                if (resume.get(10, TimeUnit.SECONDS)) {
                    assertEquals(1, writes.get())
                    assertNull(restoreOwner)
                } else {
                    assertEquals(0, writes.get())
                    assertSame(mediator, restoreOwner)
                }
                assertEquals(1, clears.get())
                assertNull(state.activeSnapshot())
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun failedResumedWriteKeepsSessionActiveForNativeLockRestoration() {
        val failure = IOException()
        val state = ReloadSessionState { throw failure }
        assertTrue(state.activate(mediator, ticket, 5000L))
        val thrown = assertThrows(IOException::class.java) {
            state.completeResumed(
                expectedTicket = ticket,
                pid = 123,
                clearCallbacks = { error("書き込み失敗時にコールバックを消去した") },
            )
        }
        assertSame(failure, thrown)
        assertTrue(state.isActive())
        assertEquals(SessionSnapshot(mediator, ticket, 5000L), state.activeSnapshot())
        var restoreOwner: Any? = null
        assertTrue(state.stop(clearCallbacks = {}) { owner, _ -> restoreOwner = owner })
        assertSame(mediator, restoreOwner)
        assertFalse(state.isActive())
    }

    @Test
    fun stoppedSessionReleasesLateHooksAndRejectsFurtherWork() {
        val state = ReloadSessionState { error("停止後に結果を書き込んだ") }
        assertTrue(state.stop(clearCallbacks = {}) { _, _ -> })
        var unhooks = 0
        assertFalse(state.registerHook(hook { unhooks++ }))
        assertEquals(1, unhooks)
        assertFalse(state.activate(mediator, ticket, 5000L))
        assertFalse(state.runWhileNotStopped { error("停止後にサポート情報を書き込んだ") })
        assertFalse(state.runWhileActive { error("停止後に処理を予約した") })
    }

    @Test
    fun staleTicketCannotCompleteAndStopPreservesPendingRestoration() {
        val state = ReloadSessionState { error("古い要求の完了を書き込んだ") }
        assertTrue(state.activate(mediator, ticket, 5000L))
        val stale = ticket.copy(created = 0L)
        assertFalse(state.runWhileActive(stale) { error("古い要求で処理を予約した") })
        assertFalse(
            state.completeResumed(
                expectedTicket = stale,
                pid = 123,
                clearCallbacks = { error("古い要求でコールバックを消去した") },
            ),
        )
        assertSame(mediator, state.finish(true) {})
        state.stop(clearCallbacks = { error("予約済みの復元を消去した") }) { owner, _ ->
            assertNull(owner)
        }
    }
}
