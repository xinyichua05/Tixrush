package com.tixrush.config;

import com.tixrush.email.EmailQueues;
import com.tixrush.live.LiveHub;
import com.tixrush.order.messaging.OrderQueues;
import com.tixrush.waitingroom.WaitingRoomService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * "How full is everything right now?" gauges for the monitoring dashboard:
 *
 *   tixrush_queue_depth{queue="tixrush.orders.create"}  messages waiting in each RabbitMQ queue (a growing
 *                                                        dead letter queue = something keeps failing)
 *   tixrush_waitingroom_line                            fans waiting in line, over all waiting-room sales
 *   tixrush_live_connections                            open live streams on THIS copy
 *
 * Asking RabbitMQ and Redis is a network trip, so it happens every 15 s in the background and Prometheus
 * reads the last answer. (Every copy reports the same queue lengths: the dashboard shows the max.)
 */
@Component
public class MonitoringGauges {

    private static final Logger log = LoggerFactory.getLogger(MonitoringGauges.class);
    static final List<String> QUEUES = List.of(OrderQueues.CREATE, OrderQueues.CREATE_DLQ, OrderQueues.EXPIRED,
            OrderQueues.EXPIRED_DLQ, OrderQueues.REMINDER, OrderQueues.REMINDER_DLQ, EmailQueues.SEND, EmailQueues.SEND_DLQ);

    private final AmqpAdmin amqp;
    private final StringRedisTemplate redis;
    private final WaitingRoomService waitingRoom;
    private final Map<String, AtomicLong> depth = new LinkedHashMap<>();
    private final AtomicLong line = new AtomicLong();
    private final ScheduledExecutorService refresher;

    public MonitoringGauges(MeterRegistry registry, AmqpAdmin amqp, StringRedisTemplate redis,
                            WaitingRoomService waitingRoom, LiveHub hub) {
        this.amqp = amqp;
        this.redis = redis;
        this.waitingRoom = waitingRoom;
        for (String queue : QUEUES) {
            AtomicLong value = new AtomicLong();
            depth.put(queue, value);
            Gauge.builder("tixrush.queue.depth", value, AtomicLong::get).tag("queue", queue)
                    .description("Messages waiting in the queue").register(registry);
        }
        Gauge.builder("tixrush.waitingroom.line", line, AtomicLong::get)
                .description("Fans waiting in a waiting-room line").register(registry);
        Gauge.builder("tixrush.live.connections", hub, LiveHub::openStreams)
                .description("Open live streams on this copy").register(registry);
        this.refresher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "monitoring-gauges");
            t.setDaemon(true);
            return t;
        });
        refresher.scheduleWithFixedDelay(this::refresh, 5, 15, TimeUnit.SECONDS);
    }

    /** Asks RabbitMQ and Redis for the current numbers. Package-private so tests can call it. */
    void refresh() {
        for (Map.Entry<String, AtomicLong> q : depth.entrySet()) {
            try {
                Properties p = amqp.getQueueProperties(q.getKey());
                Object count = p == null ? null : p.get(RabbitAdmin.QUEUE_MESSAGE_COUNT);
                q.getValue().set(count instanceof Number n ? n.longValue() : 0);
            } catch (RuntimeException e) {
                log.debug("Queue length of {} unknown: {}", q.getKey(), e.getMessage());
            }
        }
        try {
            Set<String> active = redis.opsForSet().members(WaitingRoomService.ACTIVE_KEY);
            long total = 0;
            for (String id : active == null ? Set.<String>of() : active) {
                total += waitingRoom.size(Long.valueOf(id));
            }
            line.set(total);
        } catch (RuntimeException e) {
            log.debug("Waiting-room line unknown: {}", e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        refresher.shutdownNow();
    }
}
