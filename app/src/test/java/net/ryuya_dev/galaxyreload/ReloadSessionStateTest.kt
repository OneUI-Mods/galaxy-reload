package net.ryuya_dev.galaxyreload

import io.github.libxposed.api.XposedInterface.HookHandle
import java.io.IOException
import java.lang.reflect.Proxy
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

    private fun hook(onUnhook: () -> Unit): HookHandle =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HookHandle::class.java)) { _, method, _ ->
            check(method.name == "unhook")
            onUnhook()
            null
        } as HookHandle

    @Test
    fun concurrentStopsReleaseEveryHookAndNotifyOnlyOnce() {
        val state = ReloadSessionState()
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
                val state = ReloadSessionState()
                assertTrue(state.activate(mediator, ticket, 5000L))
                val writes = AtomicInteger()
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
                        writeResult = { writes.incrementAndGet() },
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
        val state = ReloadSessionState()
        assertTrue(state.activate(mediator, ticket, 5000L))
        val failure = IOException()
        val thrown = assertThrows(IOException::class.java) {
            state.completeResumed(
                expectedTicket = ticket,
                writeResult = { throw failure },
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
        val state = ReloadSessionState()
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
        val state = ReloadSessionState()
        assertTrue(state.activate(mediator, ticket, 5000L))
        val stale = ticket.copy(created = 0L)
        assertFalse(state.runWhileActive(stale) { error("古い要求で処理を予約した") })
        assertFalse(
            state.completeResumed(
                expectedTicket = stale,
                writeResult = { error("古い要求の完了を書き込んだ") },
                clearCallbacks = { error("古い要求でコールバックを消去した") },
            ),
        )
        assertSame(mediator, state.finish(true) {})
        state.stop(clearCallbacks = { error("予約済みの復元を消去した") }) { owner, _ ->
            assertNull(owner)
        }
    }
}
