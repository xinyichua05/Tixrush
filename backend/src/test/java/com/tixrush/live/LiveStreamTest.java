package com.tixrush.live;

import com.tixrush.RequiresServices;
import com.tixrush.TestcontainersConfiguration;
import com.tixrush.event.CreateEventRequest;
import com.tixrush.event.EventResponse;
import com.tixrush.event.EventService;
import com.tixrush.event.TicketTypeInput;
import com.tixrush.order.TicketStockService;
import com.tixrush.seat.SeatLayout;
import com.tixrush.seat.SeatService;
import com.tixrush.venue.VenueRequest;
import com.tixrush.venue.VenueResponse;
import com.tixrush.venue.VenueService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The live stream end to end, over a REAL HTTP connection: hold seats -> Redis pub/sub -> LiveHub ->
 * the browser's stream. Like a browser, the test only reads the stream; it never polls.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@RequiresServices
class LiveStreamTest {

    @LocalServerPort int port;
    @Autowired VenueService venueService;
    @Autowired EventService eventService;
    @Autowired SeatService seatService;
    @Autowired TicketStockService ticketStock;
    @Autowired LiveHub hub;
    @Autowired JsonMapper json;

    private final HttpClient http = HttpClient.newHttpClient();
    private Long venueId;
    private Long eventId;
    private Long cat1;        // 5 rows x 10 seats
    private SeatLayout layout;
    private final List<Long> fans = new ArrayList<>();

    /** One Server-Sent Event as the browser sees it. */
    record Sse(String name, String data) {
    }

    @BeforeEach
    void setUp() {
        VenueResponse venue = venueService.create(new VenueRequest("Live Test Hall " + UUID.randomUUID(), List.of(
                new VenueRequest.Zone("CAT 1", "SEATED", null, "#2563eb", 5, 10))));
        venueId = venue.id();
        Instant now = Instant.now();
        EventResponse event = eventService.createEvent(new CreateEventRequest("Live Test", "x",
                now.plus(30, ChronoUnit.DAYS), now.minus(1, ChronoUnit.DAYS), null, venueId,
                List.of(new TicketTypeInput(venue.zones().getFirst().id(), null, new BigDecimal("100.00"), 1))));
        eventId = event.id();
        cat1 = event.ticketTypes().getFirst().id();
        layout = seatService.layout(eventId, cat1);
    }

    @AfterEach
    void cleanUp() {
        eventService.deleteEvent(eventId);
        fans.forEach(f -> ticketStock.clearBought(eventId, f));
        venueService.delete(venueId);
    }

    @Test
    void holdingSeats_reachesTheStream_thenReleasingFreesThem() throws Exception {
        List<Sse> got = listen(eventId);
        assertThat(waitFor(got, "hello", 1).getFirst().data()).contains("\"copy\"");

        UUID reservation = UUID.randomUUID();
        List<Long> seats = List.of(seat("B", 3), seat("B", 4));
        seatService.reserve(layout, fan(), reservation, seats, 2);

        JsonNode taken = data(waitFor(got, "seats", 1).getFirst());
        assertThat(taken.get("typeId").asLong()).isEqualTo(cat1);
        assertThat(ids(taken.get("taken"))).containsExactlyInAnyOrderElementsOf(seats); // first push: the whole list
        JsonNode stock = data(waitFor(got, "stock", 1).getFirst());
        assertThat(stock.get("left").get(String.valueOf(cat1)).asInt()).isEqualTo(48);

        seatService.release(eventId, cat1, fans.getFirst(), reservation, seats);

        JsonNode freed = data(waitFor(got, "seats", 2).get(1));
        assertThat(freed.get("full").asBoolean()).isFalse();
        assertThat(ids(freed.get("freed"))).containsExactlyInAnyOrderElementsOf(seats);
        assertThat(ids(freed.get("taken"))).isEmpty();
        assertThat(data(waitFor(got, "stock", 2).get(1)).get("left").get(String.valueOf(cat1)).asInt()).isEqualTo(50);
    }

    @Test
    void aBurstOfHolds_arrivesAsAFewCombinedMessages() throws Exception {
        List<Sse> got = listen(eventId);
        waitFor(got, "hello", 1);

        List<Long> held = new ArrayList<>();
        for (SeatLayout.Row row : layout.rows().subList(0, 4)) { // 40 holds, one seat each, as fast as possible
            for (SeatLayout.Seat s : row.seats()) {
                seatService.reserve(layout, fan(), UUID.randomUUID(), List.of(s.id()), 1);
                held.add(s.id());
            }
        }

        Set<Long> seen = new HashSet<>();
        long deadline = System.currentTimeMillis() + 5000;
        while (seen.size() < held.size() && System.currentTimeMillis() < deadline) {
            seen.clear();
            got.stream().filter(e -> e.name().equals("seats")).forEach(e -> seen.addAll(ids(data(e).get("taken"))));
            Thread.sleep(50);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(held);
        long messages = got.stream().filter(e -> e.name().equals("seats")).count();
        assertThat(messages).as("40 holds, combined every 250 ms").isLessThan(20);
    }

    @Test
    void anUnknownEvent_is404() throws Exception {
        HttpResponse<Void> r = http.send(request(9_999_999L), HttpResponse.BodyHandlers.discarding());
        assertThat(r.statusCode()).isEqualTo(404);
    }

    @Test
    void closingTheBrowser_freesTheStream() throws Exception {
        int before = hub.openStreams();
        CompletableFuture<HttpResponse<Stream<String>>> call = http.sendAsync(request(eventId), HttpResponse.BodyHandlers.ofLines());
        HttpResponse<Stream<String>> response = call.get();
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        awaitTrue(() -> hub.openStreams() == before + 1);

        response.body().close(); // the browser tab closes
        // The server only notices when it next writes: keep changing seats until it does.
        long deadline = System.currentTimeMillis() + 8000;
        for (int n = 1; hub.openStreams() != before && n <= 10; n++) {
            seatService.reserve(layout, fan(), UUID.randomUUID(), List.of(seat("E", n)), 1);
            Thread.sleep(400);
            assertThat(System.currentTimeMillis()).isLessThan(deadline);
        }
        assertThat(hub.openStreams()).isEqualTo(before);
    }

    // ------------------------------------------------------------------ helpers

    private HttpRequest request(Long event) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/events/" + event + "/live"))
                .header("Accept", "text/event-stream").build();
    }

    /** Opens the stream in the background, collecting every event (like EventSource does). */
    private List<Sse> listen(Long event) {
        List<Sse> events = new CopyOnWriteArrayList<>();
        http.sendAsync(request(event), HttpResponse.BodyHandlers.ofLines()).thenAccept(r -> {
            String[] name = {"message"};
            StringBuilder data = new StringBuilder();
            r.body().forEach(line -> {
                if (line.startsWith("event:")) {
                    name[0] = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5).trim());
                } else if (line.isEmpty()) {
                    if (!data.isEmpty()) {
                        events.add(new Sse(name[0], data.toString()));
                    }
                    name[0] = "message";
                    data.setLength(0);
                }
            });
        });
        return events;
    }

    private static List<Sse> waitFor(List<Sse> events, String name, int count) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            List<Sse> matching = events.stream().filter(e -> e.name().equals(name)).toList();
            if (matching.size() >= count) {
                return matching;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Expected " + count + " '" + name + "' events within 5 s, got: " + events);
    }

    private static void awaitTrue(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Condition not met within 5 s");
            }
            Thread.sleep(25);
        }
    }

    private JsonNode data(Sse e) {
        return json.readTree(e.data());
    }

    private static List<Long> ids(JsonNode array) {
        List<Long> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asLong()));
        return out;
    }

    /** A buyer id: only Redis's per-person counter sees it, so no user row is needed. */
    private Long fan() {
        Long id = 8_000_000_000L + fans.size() + (long) (Math.random() * 1_000_000) * 100;
        fans.add(id);
        return id;
    }

    private long seat(String row, int number) {
        return layout.rows().stream().filter(r -> r.label().equals(row)).findFirst().orElseThrow()
                .seats().stream().filter(s -> s.number() == number).findFirst().orElseThrow().id();
    }
}
