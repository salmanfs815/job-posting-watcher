package ca.salmanfs.watcher.adapters.sources.support;

import java.time.Duration;

/**
 * Politeness and resilience settings shared by all board clients.
 *
 * @param userAgent identifies this client to the job boards (name, version, repository URL)
 * @param maxAttempts total tries per request, including the first
 * @param retryBaseDelay first retry delay; doubles per attempt, with jitter
 * @param retryMaxDelay ceiling for a single retry delay
 * @param maxRetryAfter longest server-requested {@code Retry-After} the watcher will sit out; a
 *     longer one fails the target for this run instead of blocking it
 * @param minRequestInterval minimum spacing between two requests to the same host
 * @param breakerFailureRatePercent share of failed calls (in the sliding window) that opens the
 *     circuit breaker of a host
 * @param breakerWindowSize number of recent calls the breaker looks at
 * @param breakerMinimumCalls calls needed before the failure rate is evaluated
 * @param breakerOpenDuration how long an open breaker rejects calls before probing again
 */
public record HttpSettings(
    String userAgent,
    Duration connectTimeout,
    Duration readTimeout,
    int maxAttempts,
    Duration retryBaseDelay,
    Duration retryMaxDelay,
    Duration maxRetryAfter,
    Duration minRequestInterval,
    float breakerFailureRatePercent,
    int breakerWindowSize,
    int breakerMinimumCalls,
    Duration breakerOpenDuration) {}
