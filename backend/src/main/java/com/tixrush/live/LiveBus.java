package com.tixrush.live;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.tixrush.waitingroom.WaitingRoomService.PassUsed;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Tells EVERY copy of the backend "the seats / tickets of this event just changed", through Redis pub/sub.
 *
 * Why Redis: with several copies behind a load balancer, a seat held on copy A must reach the browsers
 * connected to copy B and C too. Each copy subscribes to the channel (LiveConfig) and passes what it
 * hears to its own LiveHub. Even with one copy everything goes through Redis, so one copy behaves
 * exactly like many.
 *
 * The messages are only HINTS ("event 42, type 7 changed"), never the new state. Each copy reads the
 * current state from Redis itself when it pushes (LiveHub). So two hints arriving in the wrong order
 * can never paint a taken seat as free.
 *
 * Cheap on the buy path: changed() only adds to a set in memory. A background thread sends everything
 * collected in ONE Redis PUBLISH every 100 ms (1,000 holds a second = 10 Redis commands, not 1,000).
 * A failed publish is logged and forgotten: buying never fails because of the live view, and the
 * browsers' slow safety poll fixes anything missed.
 */
@Component
public class LiveBus {

    public static final String CHANNEL = "tixrush:live";

    private static final Logger log = LoggerFactory.getLogger(LiveBus.class);

    /** typeId null = an old single-pool event. seated = the type has numbered seats (a seat map). */
    public record Change(long eventId, Long typeId, boolean seated) {
    }

    /**
     * What travels over Redis.
     *   resets  "rebuilt from scratch, reload everything" (Live Rush restart, admin edit)
     *   passes  a real user bought with their waiting-room pass (the Live Rush run, on whichever copy
     *           runs it, counts them)
     */
    public record Wire(List<Change> changes, List<Long> resets, List<PassUsed> passes) {
        public Wire {
            changes = changes == null ? List.of() : changes;
            resets = resets == null ? List.of() : resets;
            passes = passes == null ? List.of() : passes;
        }
    }

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Set<Change> pending = ConcurrentHashMap.newKeySet();
    private final Set<Long> pendingResets = ConcurrentHashMap.newKeySet();
    private final Set<PassUsed> pendingPasses = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService publisher;

    public LiveBus(StringRedisTemplate redis, JsonMapper json, LiveProperties props) {
        this.redis = redis;
        this.json = json;
        this.publisher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "live-publish");
            t.setDaemon(true);
            return t;
        });
        long every = props.publishEvery().toMillis();
        publisher.scheduleWithFixedDelay(this::publishPending, every, every, TimeUnit.MILLISECONDS);
    }

    /** Stock and/or taken seats of this ticket type changed (typeId null = the event's single pool). */
    public void changed(Long eventId, Long typeId, boolean seated) {
        pending.add(new Change(eventId, typeId, seated));
    }

    /** Everything about this event was rebuilt: browsers should reload the whole picture. */
    public void reset(Long eventId) {
        pendingResets.add(eventId);
    }

    /** Tell every copy (this one too) that someone bought with their waiting-room pass. */
    public void passUsed(PassUsed pass) {
        pendingPasses.add(pass);
    }

    /** Sends what was collected since last time, as one message. Package-private for tests. */
    void publishPending() {
        if (pending.isEmpty() && pendingResets.isEmpty() && pendingPasses.isEmpty()) {
            return;
        }
        List<Change> changes = drain(pending);
        List<Long> resets = drain(pendingResets);
        List<PassUsed> passes = drain(pendingPasses);
        try {
            redis.convertAndSend(CHANNEL, json.writeValueAsString(new Wire(changes, resets, passes)));
        } catch (RuntimeException e) {
            log.warn("Live update not sent ({} changes): {}", changes.size(), e.getMessage());
        }
    }

    @PreDestroy
    void shutdown() {
        publisher.shutdownNow();
    }

    /** Takes everything out of the set. Items added meanwhile either come along or wait for the next round. */
    private static <T> List<T> drain(Set<T> set) {
        List<T> out = new ArrayList<>();
        for (T item : set) {
            if (set.remove(item)) {
                out.add(item);
            }
        }
        return out;
    }
}
