package com.movieshelf.tv

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

// Input: None. Output: Retry delays in milliseconds. Goal: Space out transient failures.
// Description: Exponential backoff doubles each delay to give transient IO failures time to clear across five total attempts.
internal val retryDelaysMillis = listOf(500L, 1000L, 2000L, 4000L)

// Input: Operation and retry policy. Output: Operation result or final error. Goal: Recover from transient reads.
// Description: Only IO failures receive another attempt. Cancellation propagates immediately.
// Input (delaysMillis): Backoff schedule. Output: Millisecond gaps. Goal: Bound the attempts. Description: Each entry permits one retry.
// Input (wait): Millisecond gap. Output: Suspension. Goal: Space attempts. Description: Tests can replace the real delay.
// Input (onFailure): Attempt number and exception. Output: Diagnostic. Goal: Report failures. Description: Also receives terminal failures.
// Input (operation): None. Output: Request result. Goal: Repeat a safe operation. Description: A successful return ends the loop.
internal suspend fun <T> retryHostRequest(
    delaysMillis: List<Long> = retryDelaysMillis,
    wait: suspend (Long) -> Unit = { delay(it) },
    onFailure: (Int, Exception) -> Unit,
    operation: suspend () -> T
): T {
    // Input: Backoff schedule. Output: Attempt index. Goal: Cap retries. Description: The last attempt has no follow-up delay.
    for (attemptIndex in 0..delaysMillis.size) {
        try {
            return operation()
        // Input: Failed operation. Output: Error class and message. Goal: Diagnose each failure. Description: Cancellation skips logging.
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            onFailure(attemptIndex + 1, failure)
            if (failure !is IOException) throw failure
            wait(delaysMillis.getOrNull(attemptIndex) ?: throw failure)
        }
    }
    error("Retry loop ended without a result.")
}
