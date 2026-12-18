package com.tixrush.order;

import com.tixrush.config.OrderProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How long a queued order waits for payment. Normally tixrush.orders.payment-hold for every event,
 * but the Live Rush demo gives its event a short hold so you can watch unpaid tickets come back.
 *
 * The short hold is stored in Redis ("tixrush:hold:{eventId}" = seconds), so every copy of the backend
 * uses it: the buy can land on any copy. Each copy remembers the answer for 2 s, so the hot buy path
 * asks Redis at most once per 2 s per event. (It used to be memory only: with several copies, a buyer
 * on a copy that didn't start the Live Rush got the normal 10-minute hold.)
 */
@Component
public class PaymentHoldPolicy {

    static final Duration CACHE = Duration.ofSeconds(2);
    /** An override cleans itself up after a day (Live Rush sets it again on every run). */
    private static final Duration KEEP = Duration.ofDays(1);

    private final OrderProperties props;
    private final StringRedisTemplate redis;
    /** eventId -> (hold, until when we trust it). Empty hold = the normal one. */
    private final Map<Long, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(Duration hold, long until) {
    }

    public PaymentHoldPolicy(OrderProperties props, StringRedisTemplate redis) {
        this.props = props;
        this.redis = redis;
    }

    public Duration holdFor(Long eventId) {
        Cached c = cache.get(eventId);
        if (c == null || c.until() <= System.currentTimeMillis()) {
            String seconds = redis.opsForValue().get(key(eventId));
            c = new Cached(seconds == null ? null : Duration.ofSeconds(Long.parseLong(seconds)),
                    System.currentTimeMillis() + CACHE.toMillis());
            cache.put(eventId, c);
        }
        return c.hold() == null ? props.paymentHold() : c.hold();
    }

    public void override(Long eventId, Duration hold) {
        redis.opsForValue().set(key(eventId), String.valueOf(hold.toSeconds()), KEEP);
        cache.put(eventId, new Cached(hold, System.currentTimeMillis() + CACHE.toMillis()));
    }

    private static String key(Long eventId) {
        return "tixrush:hold:" + eventId;
    }
}
