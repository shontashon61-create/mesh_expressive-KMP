package ru.mesh.expressive.util

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class AppLogDesktopTest {
    @BeforeTest
    fun setUp() = AppLog.clear()

    @AfterTest
    fun tearDown() = AppLog.clear()

    @Test
    fun timeoutIsNotSwallowedOrLogged() {
        val timeout = assertFailsWith<TimeoutCancellationException> {
            runBlocking { withTimeout(0L) { error("must not run") } }
        }
        assertSame(timeout, assertFailsWith<TimeoutCancellationException> {
            AppLog.w("TimedOperation", timeout)
        })
        assertTrue(AppLog.entries.isEmpty())
    }

    @Test
    fun concurrentWritersKeepEveryEntryUnderCapacity() = runBlocking {
        coroutineScope {
            repeat(100) { index ->
                launch(Dispatchers.Default) { AppLog.record("Writer", index.toString(), "12:00:00") }
            }
        }
        assertEquals((0 until 100).toSet(), AppLog.entries.map { it.substringAfterLast(' ').toInt() }.toSet())
    }
}
