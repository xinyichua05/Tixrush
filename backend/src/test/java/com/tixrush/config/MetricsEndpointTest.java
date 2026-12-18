package com.tixrush.config;

import com.tixrush.RequiresServices;
import com.tixrush.TestcontainersConfiguration;
import com.tixrush.user.Role;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import com.tixrush.event.CreateEventRequest;
import com.tixrush.event.EventRepository;
import com.tixrush.event.EventResponse;
import com.tixrush.event.EventService;
import com.tixrush.event.TicketTypeInput;
import com.tixrush.order.OrderRepository;
import com.tixrush.order.RedisStockService;
import com.tixrush.order.TicketStockService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * /actuator/prometheus: only Prometheus / Grafana Cloud with METRICS_TOKEN may read it
 * (the tests use "test-metrics-token", see config/application.properties), and buying is counted.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureMetrics // tests normally switch metric export off; this one needs the real Prometheus page
@RequiresServices(rabbit = true)
class MetricsEndpointTest {

    private static final String TOKEN = "test-metrics-token";

    @Autowired MockMvc mockMvc;
    @Autowired MeterRegistry registry;
    @Autowired EventService eventService;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired TicketStockService ticketStock;
    @Autowired RedisStockService redisStock;
    @Autowired UserRepository userRepository;

    private Long eventId;
    private Long typeId;
    private final List<Long> users = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        if (eventId != null) {
            ticketStock.clear(eventId, List.of(typeId));
            users.forEach(u -> ticketStock.clearBought(eventId, u));
            redisStock.clear(eventId);
            eventRepository.deleteById(eventId); // ticket types + orders go too
        }
        userRepository.deleteAllById(users);
    }

    @Test
    void withoutTheRightToken_nobodyCanRead() throws Exception {
        mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer wrong-token"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus").header("Authorization", basic("grafana", "wrong-token")))
                .andExpect(status().isUnauthorized());
        // Being logged in doesn't help either (403): the token is the only way in.
        mockMvc.perform(get("/actuator/prometheus").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isForbidden());
        // The rest of /actuator is still for admins only.
        mockMvc.perform(get("/actuator/metrics").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void withTheToken_prometheusGetsTheNumbers_bearerOrBasic() throws Exception {
        String bearer = mockMvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(bearer)
                .contains("tixrush_orders_total")
                .contains("tixrush_queue_depth")
                .contains("tixrush_live_connections")
                .contains("http_server_requests_seconds_bucket")
                .contains("copy=\"local\"");

        mockMvc.perform(get("/actuator/prometheus").header("Authorization", basic("123456", TOKEN)))
                .andExpect(status().isOk());
    }

    @Test
    void buying_isCountedByOutcome() throws Exception {
        Instant now = Instant.now();
        EventResponse event = eventService.createEvent(new CreateEventRequest("Metrics Test", "Test Hall",
                now.plus(30, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS), null, null,
                List.of(new TicketTypeInput(null, "Only one", new BigDecimal("50.00"), 1))));
        eventId = event.id();
        typeId = event.ticketTypes().getFirst().id();
        double heldBefore = count("held");
        double soldOutBefore = count("sold_out");

        buy(newUser()).andExpect(status().isAccepted());
        buy(newUser()).andExpect(status().isConflict()); // the only ticket is gone

        assertThat(count("held")).isEqualTo(heldBefore + 1);
        assertThat(count("sold_out")).isEqualTo(soldOutBefore + 1);
        mockMvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer " + TOKEN))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("outcome=\"sold_out\"")));

        // Let the queued order land before the event (and its orders) are deleted.
        long deadline = System.currentTimeMillis() + 10_000;
        while (orderRepository.findByEventId(eventId).isEmpty()) {
            assertThat(System.currentTimeMillis()).as("order created").isLessThan(deadline);
            Thread.sleep(100);
        }
    }

    private org.springframework.test.web.servlet.ResultActions buy(Long userId) throws Exception {
        return mockMvc.perform(post("/api/events/" + eventId + "/purchases")
                .with(jwt().jwt(j -> j.subject(userId.toString())).authorities(new SimpleGrantedAuthority("ROLE_USER")))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ticketTypeId\":" + typeId + ",\"quantity\":1}"));
    }

    private double count(String outcome) {
        Counter counter = registry.find("tixrush.orders").tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    private Long newUser() {
        Long id = userRepository.save(new User("metrics-" + UUID.randomUUID() + "@test.local", "x", Role.USER)).getId();
        users.add(id);
        return id;
    }

    private static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }
}
