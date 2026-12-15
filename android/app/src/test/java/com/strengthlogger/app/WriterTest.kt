package com.strengthlogger.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class WriterTest {
    @Test fun oneFailureDoesNotStopTheRest() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val problems = mutableListOf<String?>()
        val write = Writer(scope) { problems += it.message }
        val after = CompletableDeferred<Unit>()
        write { error("disk full") }
        write { after.complete(Unit) }
        withTimeout(5000) { after.await() }
        assertEquals(listOf<String?>("disk full"), problems)
        scope.cancel()
    }
}
