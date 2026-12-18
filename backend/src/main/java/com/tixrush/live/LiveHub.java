package com.tixrush.live;

import com.tixrush.common.InstanceName;
import com.tixrush.common.StockKeys;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * This copy's open live streams (Server-Sent Events), grouped by event, and the "scoreboard" that
 * pushes to them.
 *
 * Flow: LiveBus hint arrives from Redis -> the event is marked "dirty" -> every 250 ms the dirty events
 * are flushed: read the CURRENT numbers from Redis once per event (not once per browser), work out
 * which seats changed since the last push, and send that to every browser watching the event.
 *
 * Coalescing is what keeps a rush cheap: 1,000 seat holds in a second become 4 small messages a second
 * per browser, and 4 Redis reads a second per copy, however many people are watching.
 *
 * Its timer runs on EVERY copy, on purpose: each copy serves its own browsers. (The payment checker is
 * the opposite: it must run on exactly one copy.)
 *
 * Messages a browser receives:
 *   hello  {"copy":"app-2"}                                   once, on connect
 *   stock  {"left":{"7":118,"9":0}}  ("event" = single pool)   tickets left per ticket type
 *   seats  {"typeId":7,"taken":[..],"freed":[..],"full":false} full=true: "taken" is the whole list
 *   reset  {}                                                  reload everything (Live Rush restart, admin edit)
 */
@Component
public class LiveHub {

    private static final Logger log = LoggerFactory.getLogger(LiveHub.class);
    /** Stands for "the event's single pool" (no ticket type) inside maps that can't hold null. */
    private static final long POOL = 0L;

    public record Hello(String copy) {
    }

    public record Stock(Map<String, Integer> left) {
    }

    public record Seats(long typeId, List<Long> taken, List<Long> freed, boolean full) {
    }

    private record SeatKey(long eventId, long typeId) {
    }

    private static final class Client {
        final long eventId;
        final SseEmitter emitter;
        final AtomicBoolean closed = new AtomicBoolean();

        Client(long eventId, SseEmitter emitter) {
            this.eventId = eventId;
            this.emitter = emitter;
        }
    }

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final LiveProperties props;
    private final String copy;

    private final Map<Long, Set<Client>> clients = new ConcurrentHashMap<>();
    private final AtomicInteger openStreams = new AtomicInteger();
    /** eventId -> { typeId (or POOL) -> seated } changed since the last flush. */
    private final Map<Long, Map<Long, Boolean>> dirty = new ConcurrentHashMap<>();
    private final Set<Long> resets = ConcurrentHashMap.newKeySet();
    /** The taken seats as last pushed by this copy, to send only what changed. */
    private final Map<SeatKey, Set<Long>> lastTaken = new ConcurrentHashMap<>();
    private final ScheduledExecutorService pusher;
    /** Live messages sent to browsers by this copy (tixrush_live_messages_total). */
    private final Counter messages;
    private volatile long nextHeartbeat;

    public LiveHub(StringRedisTemplate redis, JsonMapper json, LiveProperties props, InstanceName instance,
                   MeterRegistry registry) {
        this.messages = Counter.builder("tixrush.live.messages")
                .description("Live messages sent to browsers").register(registry);
        this.redis = redis;
        this.json = json;
        this.props = props;
        this.copy = instance.get();
        this.nextHeartbeat = System.currentTimeMillis() + props.heartbeatEvery().toMillis();
        this.pusher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "live-push");
            t.setDaemon(true);
            return t;
        });
        long every = props.flushEvery().toMillis();
        pusher.scheduleWithFixedDelay(this::flushSafely, every, every, TimeUnit.MILLISECONDS);
    }

    /** A new browser wants live updates for this event. Empty = this copy already has too many streams. */
    public Optional<SseEmitter> open(long eventId) {
        if (openStreams.incrementAndGet() > props.maxConnections()) {
            openStreams.decrementAndGet();
            return Optional.empty();
        }
        SseEmitter emitter = new SseEmitter(props.streamTimeout().toMillis());
        Client client = new Client(eventId, emitter);
        emitter.onCompletion(() -> drop(client));
        emitter.onError(e -> drop(client));
        emitter.onTimeout(() -> { // the browser reconnects by itself, and gets a fresh picture
            drop(client);
            emitter.complete();
        });
        send(client, event("hello", new Hello(copy)));
        clients.compute(eventId, (id, set) -> {
            Set<Client> s = set == null ? ConcurrentHashMap.newKeySet() : set;
            s.add(client);
            return s;
        });
        return Optional.of(emitter);
    }

    /** A hint from LiveBus (any copy). Ignored for events nobody watches on this copy. */
    void onWire(LiveBus.Wire wire) {
        for (LiveBus.Change c : wire.changes()) {
            if (clients.containsKey(c.eventId())) {
                long type = c.typeId() == null ? POOL : c.typeId();
                dirty.computeIfAbsent(c.eventId(), id -> new ConcurrentHashMap<>()).merge(type, c.seated(), Boolean::logicalOr);
            }
        }
        for (Long eventId : wire.resets()) {
            if (clients.containsKey(eventId)) {
                resets.add(eventId);
            }
        }
    }

    /** Open streams on this copy (shown on the monitoring dashboard). */
    public int openStreams() {
        return openStreams.get();
    }

    /** One round of pushing. Package-private so tests can run it without waiting. */
    void flush() {
        for (Long eventId : List.copyOf(resets)) {
            resets.remove(eventId);
            forgetSeats(eventId);
            dirty.remove(eventId);
            broadcast(eventId, event("reset", Map.of()));
        }
        for (Long eventId : List.copyOf(dirty.keySet())) {
            Map<Long, Boolean> types = dirty.remove(eventId);
            if (types != null && clients.containsKey(eventId)) {
                push(eventId, types);
            }
        }
        long now = System.currentTimeMillis();
        if (now >= nextHeartbeat) {
            nextHeartbeat = now + props.heartbeatEvery().toMillis();
            Set<DataWithMediaType> beat = SseEmitter.event().comment("").build();
            clients.values().forEach(set -> set.forEach(c -> send(c, beat)));
        }
    }

    private void flushSafely() {
        try {
            flush();
        } catch (RuntimeException e) {
            log.warn("Live push round failed: {}", e.getMessage()); // next round tries again
        }
    }

    private void push(long eventId, Map<Long, Boolean> types) {
        List<Long> ids = new ArrayList<>(types.keySet());
        List<String> keys = ids.stream().map(t -> t == POOL ? StockKeys.pool(eventId) : StockKeys.stock(eventId, t)).toList();
        List<String> values = redis.opsForValue().multiGet(keys);
        Map<String, Integer> left = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            String v = values == null ? null : values.get(i);
            if (v != null) { // not loaded into Redis (yet): the browser keeps what it has
                left.put(ids.get(i) == POOL ? "event" : String.valueOf(ids.get(i)), Math.max(0, Integer.parseInt(v)));
            }
        }
        if (!left.isEmpty()) {
            broadcast(eventId, event("stock", new Stock(left)));
        }
        types.forEach((typeId, seated) -> {
            if (seated && typeId != POOL) {
                Seats change = seatChange(eventId, typeId);
                if (change != null) {
                    broadcast(eventId, event("seats", change));
                }
            }
        });
    }

    /** What changed since this copy's last push. The first time: the whole list. Null = nothing changed. */
    private Seats seatChange(long eventId, long typeId) {
        Set<Long> now = new HashSet<>();
        redis.<String, String>opsForHash().keys(StockKeys.seats(eventId, typeId)).forEach(id -> now.add(Long.valueOf(id)));
        Set<Long> before = lastTaken.put(new SeatKey(eventId, typeId), now);
        if (before == null) {
            return new Seats(typeId, sorted(now), List.of(), true);
        }
        List<Long> taken = sorted(now.stream().filter(id -> !before.contains(id)).toList());
        List<Long> freed = sorted(before.stream().filter(id -> !now.contains(id)).toList());
        return taken.isEmpty() && freed.isEmpty() ? null : new Seats(typeId, taken, freed, false);
    }

    private Set<DataWithMediaType> event(String name, Object payload) {
        return SseEmitter.event().name(name).data(json.writeValueAsString(payload)).build();
    }

    private void broadcast(long eventId, Set<DataWithMediaType> message) {
        Set<Client> watching = clients.get(eventId);
        if (watching != null) {
            watching.forEach(c -> send(c, message));
            messages.increment(watching.size());
        }
    }

    private void send(Client client, Set<DataWithMediaType> message) {
        if (client.closed.get()) {
            return;
        }
        try {
            synchronized (client) { // the push thread and a request thread may both write
                client.emitter.send(message);
            }
        } catch (IOException | IllegalStateException e) { // the browser left
            drop(client);
        }
    }

    private void drop(Client client) {
        if (!client.closed.compareAndSet(false, true)) {
            return;
        }
        openStreams.decrementAndGet();
        Set<Client> left = clients.computeIfPresent(client.eventId, (id, set) -> {
            set.remove(client);
            return set.isEmpty() ? null : set;
        });
        if (left == null) { // nobody watches this event here any more
            forgetSeats(client.eventId);
            dirty.remove(client.eventId);
        }
    }

    private void forgetSeats(long eventId) {
        lastTaken.keySet().removeIf(k -> k.eventId() == eventId);
    }

    private static List<Long> sorted(java.util.Collection<Long> ids) {
        return ids.stream().sorted().toList();
    }

    /**
     * On shutdown (e.g. a redeploy), close every stream FIRST, so browsers reconnect to a running copy.
     * This runs as soon as shutdown starts: the web server's graceful shutdown waits for open requests to
     * finish, and a live stream never finishes by itself (it would wait the full 30 s every time).
     */
    @EventListener(ContextClosedEvent.class)
    void closeStreams() {
        clients.values().forEach(set -> set.forEach(c -> {
            try {
                c.emitter.complete();
            } catch (RuntimeException ignored) {
                // already gone
            }
        }));
    }

    @PreDestroy
    void shutdown() {
        pusher.shutdownNow();
    }
}
