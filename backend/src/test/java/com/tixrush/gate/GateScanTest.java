package com.tixrush.gate;

import com.tixrush.TestcontainersConfiguration;
import com.tixrush.auth.JwtService;
import com.tixrush.event.Event;
import com.tixrush.event.EventRepository;
import com.tixrush.order.OrderRepository;
import com.tixrush.order.OrderService;
import com.tixrush.ticket.TicketResponse;
import com.tixrush.ticket.TicketService;
import com.tixrush.ticket.TicketSigner;
import com.tixrush.user.Role;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The door, against the REAL database. The headline test: two gates, 100 scans of ONE ticket fired
 * at the same instant -> exactly one person gets in. (The "last seat" problem again, at the gate.)
 *
 * No @Transactional: the scans run on other threads and must really commit, like real phones.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class GateScanTest {

    @Autowired GateService gate;
    @Autowired StaffService staff;
    @Autowired TicketService ticketService;
    @Autowired TicketSigner signer;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orderRepository;
    @Autowired EventRepository eventRepository;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mockMvc;

    private final List<Long> events = new ArrayList<>();
    private final List<Long> users = new ArrayList<>();
    private Long eventId;
    private Long fanId;
    private Long staffId;

    @BeforeEach
    void setUp() {
        eventId = event();
        fanId = user(Role.USER);
        staffId = user(Role.STAFF);
    }

    @AfterEach
    void cleanUp() {
        events.forEach(eventRepository::deleteById); // orders, tickets and scans go too (ON DELETE CASCADE)
        userRepository.deleteAllById(users);
    }

    @Test
    void twoGates_scanTheSameTicketAtTheSameInstant_exactlyOnePersonGetsIn() throws Exception {
        String qr = paidTickets(eventId, 1).getFirst().qr();
        int scans = 100;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch ready = new CountDownLatch(scans);
        CountDownLatch go = new CountDownLatch(1);
        Map<GateService.Result, AtomicInteger> results = new ConcurrentHashMap<>();
        AtomicInteger errors = new AtomicInteger();

        for (int i = 0; i < scans; i++) {
            String gateName = i % 2 == 0 ? "Gate A" : "Gate B";
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await(); // everyone starts at the same moment
                    GateService.Result r = gate.scan(qr, eventId, gateName, staffId).result();
                    results.computeIfAbsent(r, k -> new AtomicInteger()).incrementAndGet();
                } catch (Exception e) {
                    errors.incrementAndGet();
                }
            });
        }
        ready.await(10, TimeUnit.SECONDS);
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();

        assertThat(errors.get()).isZero();
        assertThat(results.get(GateService.Result.ADMITTED)).hasValue(1);
        assertThat(results.get(GateService.Result.ALREADY_USED)).hasValue(scans - 1);
        assertThat(scanLog("ADMITTED")).isEqualTo(1);
        assertThat(scanLog(null)).isEqualTo(scans);
        assertThat(gate.stats(eventId)).isEqualTo(new GateService.GateStats(1, 1));
    }

    @Test
    void secondScan_saysWhenAndWhereItWasUsed() {
        String qr = paidTickets(eventId, 1).getFirst().qr();

        GateService.ScanResponse first = gate.scan(qr, eventId, "Gate A", staffId);
        GateService.ScanResponse again = gate.scan(qr, eventId, "Gate B", staffId);

        assertThat(first.result()).isEqualTo(GateService.Result.ADMITTED);
        assertThat(again.result()).isEqualTo(GateService.Result.ALREADY_USED);
        assertThat(again.gate()).isEqualTo("Gate A");
        assertThat(again.usedAt()).isNotNull();
        assertThat(again.usedBy()).startsWith("staff-");
    }

    @Test
    void eachTicketOfAnOrder_letsOnePersonIn() {
        List<TicketResponse> tickets = paidTickets(eventId, 3);

        assertThat(tickets).allSatisfy(t ->
                assertThat(gate.scan(t.qr(), eventId, "Gate A", staffId).result()).isEqualTo(GateService.Result.ADMITTED));
        assertThat(gate.stats(eventId).admitted()).isEqualTo(3);
    }

    @Test
    void fakesWrongShowsAndVoidTickets_areRefused() {
        TicketResponse ticket = paidTickets(eventId, 1).getFirst();
        Long otherShow = event();

        assertThat(gate.scan("TIXRUSH:" + UUID.randomUUID(), eventId, "Gate A", staffId).result())
                .isEqualTo(GateService.Result.INVALID);
        assertThat(gate.scan(ticket.qr().replace("TIX1." + eventId + ".", "TIX1." + otherShow + "."), otherShow, "Gate A", staffId).result())
                .as("the event id is signed: changing it breaks the signature").isEqualTo(GateService.Result.INVALID);
        assertThat(gate.scan(ticket.qr(), otherShow, "Gate A", staffId).result()).isEqualTo(GateService.Result.WRONG_EVENT);

        jdbc.sql("update tickets set status = 'VOID' where code = :c").param("c", ticket.code()).update();
        assertThat(gate.scan(ticket.qr(), eventId, "Gate A", staffId).result()).isEqualTo(GateService.Result.VOID);
        assertThat(gate.stats(eventId).admitted()).isZero();
    }

    @Test
    void onlyGateStaffAndAdmins_canUseTheGate() throws Exception {
        String scan = """
                {"payload":"TIX1.1.xxxxxxxxxxxxxxxxxxxxxx.x","eventId":%d,"gate":"Gate A"}""".formatted(eventId);

        mockMvc.perform(post("/api/gate/scan").contentType(MediaType.APPLICATION_JSON).content(scan))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/gate/scan").header("Authorization", bearer(fanId)).contentType(MediaType.APPLICATION_JSON).content(scan))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/gate/scan").header("Authorization", bearer(staffId)).contentType(MediaType.APPLICATION_JSON).content(scan))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value("INVALID"));
        mockMvc.perform(get("/api/gate/events").header("Authorization", bearer(staffId)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/staff").header("Authorization", bearer(staffId)))
                .andExpect(status().isForbidden()); // staff can't make more staff
    }

    @Test
    void admins_makeAndRemoveGateStaff() {
        User fan = userRepository.findById(fanId).orElseThrow();

        staff.add(fan.getEmail().toUpperCase()); // emails are case-insensitive
        assertThat(userRepository.findById(fanId).orElseThrow().getRole()).isEqualTo(Role.STAFF);
        assertThat(staff.list()).extracting(StaffService.StaffMember::id).contains(fanId);
        assertThatThrownBy(() -> staff.add(fan.getEmail())).hasMessageContaining("Already");

        staff.remove(fanId);
        assertThat(userRepository.findById(fanId).orElseThrow().getRole()).isEqualTo(Role.USER);
        assertThatThrownBy(() -> staff.add("nobody-" + UUID.randomUUID() + "@test.local")).hasMessageContaining("sign up");
    }

    // ---------------------------------------------------------------- helpers

    private Long event() {
        Instant now = Instant.now();
        Long id = eventRepository.saveAndFlush(new Event("Gate Test " + UUID.randomUUID(), "Test Hall",
                now.plus(1, ChronoUnit.HOURS), now.minus(1, ChronoUnit.DAYS), 100)).getId();
        events.add(id);
        return id;
    }

    private Long user(Role role) {
        String prefix = role == Role.STAFF ? "staff-" : "fan-";
        Long id = userRepository.save(new User(prefix + UUID.randomUUID() + "@test.local", "x", role)).getId();
        users.add(id);
        return id;
    }

    /** A paid order of `quantity` tickets for the fan, and its e-tickets. */
    private List<TicketResponse> paidTickets(Long event, int quantity) {
        UUID rid = UUID.randomUUID();
        tx.executeWithoutResult(t -> {
            long typeId = jdbc.sql("""
                            insert into ticket_types (event_id, name, price, total_tickets, available_tickets, sort_order)
                            values (:e, :n, 50.00, 50, 50, 0) returning id
                            """)
                    .param("e", event).param("n", "GA " + rid.toString().substring(0, 8)).query(Long.class).single();
            orderRepository.insertPendingTicketsIfAbsent(rid, event, fanId, "queue",
                    Instant.now().plus(10, ChronoUnit.MINUTES), Instant.now(), typeId, quantity);
        });
        orderService.pay(rid, fanId);
        return ticketService.myTickets(rid, fanId);
    }

    private int scanLog(String result) {
        String sql = "select count(*) from ticket_scans where event_id = :e" + (result == null ? "" : " and result = :r");
        var query = jdbc.sql(sql).param("e", eventId);
        if (result != null) {
            query = query.param("r", result);
        }
        return query.query(Integer.class).single();
    }

    private String bearer(Long userId) {
        return "Bearer " + jwtService.issueToken(userRepository.findById(userId).orElseThrow()).token();
    }
}
