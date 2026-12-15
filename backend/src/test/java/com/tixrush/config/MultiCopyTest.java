package com.tixrush.config;

import com.tixrush.RequiresServices;
import com.tixrush.TestcontainersConfiguration;
import com.tixrush.live.LiveBus;
import com.tixrush.order.OrderResponse;
import com.tixrush.order.PaymentHoldPolicy;
import com.tixrush.payment.PaymentReconciler;
import com.tixrush.payment.PaymentService;
import com.tixrush.user.UserRepository;
import com.tixrush.waitingroom.WaitingRoomService;
import com.tixrush.waitingroom.WaitingRoomService.PassUsed;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * What breaks when the backend runs as several copies, and the fixes. A "second copy" is simulated with
 * a second instance of a service that shares the same Redis / database, exactly like a real second copy.
 */
@Import({TestcontainersConfiguration.class, MultiCopyTest.Capture.class})
@SpringBootTest
@RequiresServices
class MultiCopyTest {

    /** Records PassUsed events as the Live Rush run would receive them. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Capture {
        final List<PassUsed> passes = new CopyOnWriteArrayList<>();

        @EventListener
        void on(PassUsed pass) {
            passes.add(pass);
        }
    }

    @MockitoBean PaymentService paymentService; // the 30-second payment check, made slow and counted
    @Autowired PaymentReconciler reconciler;
    @Autowired WaitingRoomService waitingRoom;
    @Autowired PaymentHoldPolicy holdPolicy;
    @Autowired StringRedisTemplate redis;
    @Autowired LiveBus bus;
    @Autowired Capture capture;
    @Autowired UserRepository userRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;

    @Test
    void thePaymentCheck_runsOnOnlyOneCopy_whenTheirTimersFireTogether() throws Exception {
        jdbc.sql("delete from shedlock where name = 'payment-reconciler'").update(); // a lock left by an earlier run
        AtomicInteger runs = new AtomicInteger();
        when(paymentService.openSessionsToCheck()).thenAnswer(i -> {
            runs.incrementAndGet();
            Thread.sleep(500); // the round takes a while: the other copy's timer fires meanwhile
            return List.of();
        });

        ExecutorService copies = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> done = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 2; i++) {
            done.add(copies.submit(() -> {
                go.await();
                reconciler.checkOpenPayments();
                return null;
            }));
        }
        go.countDown();
        for (Future<?> f : done) {
            f.get(10, TimeUnit.SECONDS);
        }
        copies.shutdown();

        assertThat(runs.get()).as("two timers, one run").isEqualTo(1);
        reconciler.checkOpenPayments(); // a moment later: still within lockAtLeastFor (20 s), so skipped too
        assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    void theWaitingRoomGate_isSeenByEveryCopy() throws Exception {
        long eventId = 7_000_000L + (long) (Math.random() * 1_000_000);
        WaitingRoomService otherCopy = new WaitingRoomService(redis, bus);
        assertThat(otherCopy.isActive(eventId)).isFalse(); // ...and it remembers that for up to 2 s

        waitingRoom.activate(eventId); // the Live Rush starts on THIS copy

        awaitTrue(Duration.ofSeconds(4), () -> otherCopy.isActive(eventId));
        redis.opsForSet().remove("tixrush:wr:active", String.valueOf(eventId));
    }

    @Test
    void theLiveRushShortHold_isUsedByEveryCopy() throws Exception {
        long eventId = 7_000_000L + (long) (Math.random() * 1_000_000);
        PaymentHoldPolicy otherCopy = new PaymentHoldPolicy(new OrderProperties(Duration.ofMinutes(10)), redis);
        assertThat(otherCopy.holdFor(eventId)).isEqualTo(Duration.ofMinutes(10));

        holdPolicy.override(eventId, Duration.ofSeconds(45));

        awaitTrue(Duration.ofSeconds(4), () -> otherCopy.holdFor(eventId).equals(Duration.ofSeconds(45)));
        redis.delete("tixrush:hold:" + eventId);
    }

    @Test
    void aPurchaseWithAPass_reachesTheLiveRush_throughRedis() throws Exception {
        UUID reservation = UUID.randomUUID();
        OrderResponse order = new OrderResponse(null, reservation, 42L, "QUEUED", "queue", null, 3L, 2, null,
                List.of(), "TEST", false);

        bus.passUsed(new PassUsed(42L, "u:5", order)); // bought on some copy

        awaitTrue(Duration.ofSeconds(4), () -> capture.passes.stream()
                .anyMatch(p -> p.order().reservationId().equals(reservation)));
        PassUsed heard = capture.passes.stream().filter(p -> p.order().reservationId().equals(reservation)).findFirst().orElseThrow();
        assertThat(heard.member()).isEqualTo("u:5");
        assertThat(heard.order().quantity()).isEqualTo(2);
    }

    @Test
    void copiesStartingTogether_createTheAdminOnce_withoutCrashing() throws Exception {
        String email = "admin-" + UUID.randomUUID() + "@test.local";
        AdminProperties admin = new AdminProperties(email, "secret-password");
        ExecutorService copies = Executors.newFixedThreadPool(3);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> starts = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 3; i++) {
            AdminSeeder seeder = new AdminSeeder(userRepository, passwordEncoder, admin);
            starts.add(copies.submit(() -> {
                go.await();
                tx.executeWithoutResult(s -> seeder.run(null));
                return null;
            }));
        }
        go.countDown();
        for (Future<?> f : starts) {
            f.get(20, TimeUnit.SECONDS); // throws if any copy's startup failed
        }
        copies.shutdown();

        assertThat(userRepository.findByEmail(email)).isPresent();
        userRepository.findByEmail(email).ifPresent(userRepository::delete);
    }

    private static void awaitTrue(Duration timeout, java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Not true within " + timeout);
            }
            Thread.sleep(50);
        }
    }
}
