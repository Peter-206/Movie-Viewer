package com.movieshelf.tv

import java.io.IOException
import javax.net.ssl.SSLProtocolException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class RetryTest {
    // Input: TLS and IO failures followed by success. Output: Assertions. Goal: Verify transient recovery. Description: Backoff is captured without sleeping.
    @Test fun retriesIoFailures() = runBlocking {
        // Input: Simulated connection failures. Output: Remaining failures. Goal: Control the outcome of each call. Description: An empty queue permits success.
        val failures = ArrayDeque(listOf(SSLProtocolException("TLS read"), IOException("Connection dropped")))
        // Input: Injected delays. Output: Observed gaps. Goal: Check backoff. Description: The fake wait appends each delay.
        val waits = mutableListOf<Long>()
        // Input: Simulated request. Output: Successful value. Goal: Confirm the caller receives the result. Description: Earlier attempts throw from the queue.
        val result = retryHostRequest(wait = { waits.add(it) }, onFailure = { _, _ -> }) {
            failures.removeFirstOrNull()?.let { throw it }
            "loaded"
        }
        assertEquals("loaded", result)
        assertEquals(listOf(500L, 1000L), waits)
    }

    // Input: Permanent failure. Output: Assertions. Goal: Verify immediate termination. Description: Even the first retry delay would fail the test.
    @Test fun stopsOnNonRetryableFailure() = runBlocking {
        // Input: Test error message. Output: Expected exception. Goal: Verify the original error propagates. Description: This exception is outside the IO retry policy.
        val failure = IllegalArgumentException("Invalid response")
        // Input: Failure callback. Output: Logged attempt numbers. Goal: Count terminal attempts. Description: The first attempt is one.
        val attempts = mutableListOf<Int>()
        assertSame(failure, runCatching {
            retryHostRequest(wait = { error("Unexpected retry") }, onFailure = { attempt, _ -> attempts.add(attempt) }) {
                throw failure
            }
        }.exceptionOrNull())
        assertEquals(listOf(1), attempts)
    }

    // Input: Persistent IO failure. Output: Assertions. Goal: Verify the attempt limit. Description: The fifth failure is logged and returned without another wait.
    @Test fun stopsAfterFiveAttempts() = runBlocking {
        // Input: Test error message. Output: Expected exception. Goal: Verify the final error propagates. Description: Every call throws the same IO error.
        val failure = IOException("Read failed")
        // Input: Failure callback. Output: Logged attempt numbers. Goal: Check the exact limit. Description: Includes the last attempt.
        val attempts = mutableListOf<Int>()
        // Input: Injected delays. Output: Observed gaps. Goal: Check the full backoff. Description: The fake wait appends each delay.
        val waits = mutableListOf<Long>()
        assertSame(failure, runCatching {
            retryHostRequest(wait = { waits.add(it) }, onFailure = { attempt, _ -> attempts.add(attempt) }) {
                throw failure
            }
        }.exceptionOrNull())
        assertEquals(listOf(1, 2, 3, 4, 5), attempts)
        assertEquals(listOf(500L, 1000L, 2000L, 4000L), waits)
    }
}
