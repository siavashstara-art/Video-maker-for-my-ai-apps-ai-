package com.afrina.server.security

import com.afrina.server.errors.RateLimitExceededException
import java.util.concurrent.ConcurrentHashMap

class MultiDimensionRateLimiter(
    private val ipLimitPerMinute: Int,
    private val userLimitPerMinute: Int,
    private val defaultAppLimitPerMinute: Int,
    private val endpointLimitPerMinute: Int,
    private val windowMillis: Long = 60_000L,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val buckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

    fun checkIp(ip: String) {
        consumeOrThrow("ip:$ip", ipLimitPerMinute, "IP rate limit exceeded ($ipLimitPerMinute req/min).")
    }

    fun checkUser(userId: String) {
        consumeOrThrow("usr:$userId", userLimitPerMinute, "User rate limit exceeded ($userLimitPerMinute req/min).")
    }

    fun checkApp(appId: String, appCustomLimit: Int?) {
        val limit = (appCustomLimit ?: defaultAppLimitPerMinute).coerceAtLeast(1)
        consumeOrThrow("app:$appId", limit, "Application rate limit exceeded ($limit req/min).")
    }

    fun checkEndpoint(scopeKey: String, customLimit: Int = endpointLimitPerMinute) {
        consumeOrThrow("ep:$scopeKey", customLimit, "Endpoint rate limit exceeded ($customLimit req/min).")
    }

    private fun consumeOrThrow(bucketKey: String, limit: Int, message: String) {
        val now = nowProvider()
        val cutoff = now - windowMillis
        val queue = buckets.computeIfAbsent(bucketKey) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && queue.first() <= cutoff) {
                queue.removeFirst()
            }
            if (queue.size >= limit) {
                val oldest = queue.firstOrNull() ?: now
                val retryAfterSec = ((oldest + windowMillis - now) / 1000L + 1L).coerceAtLeast(1L)
                throw RateLimitExceededException(message, retryAfterSec)
            }
            queue.addLast(now)
        }
    }
}
