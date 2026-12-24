package dev.lastpair;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import dev.lastpair.inventory.InventoryService;
import dev.lastpair.inventory.ReservationExpiryJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static dev.lastpair.inventory.InventoryService.Outcome.CANCELLED;
import static dev.lastpair.inventory.InventoryService.Outcome.EXPIRED;
import static dev.lastpair.inventory.InventoryService.Outcome.RESERVED;
import static dev.lastpair.inventory.InventoryService.Outcome.SOLD_OUT;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"lastpair.expiration-cron=-", "lastpair.reservation-ttl=5m"})
@Timeout(30)
class ReservationExpiryTest {
    private static final Instant START = Instant.parse("2035-01-01T12:00:00Z");
    private static final Instant DEADLINE = START.plusSeconds(300);

    @TestConfiguration
    static class TimeConfig {
        @Bean @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    static class TestClock extends Clock {
        volatile Instant now = START;

        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }

    @Autowired TestClock clock;
    @Autowired InventoryService inventory;
    @Autowired ReservationExpiryJob expiryJob;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;

    @BeforeEach
    void resetClock() {
        clock.now = START;
    }

    @Test
    void retryDoesNotExtendTheDeadlineOrReopenAnExpiredReservation() throws Exception {
        var drop = inventory.openDrop();
        UUID buyer = UUID.randomUUID();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/drops/"
                + drop.id() + "/reservations/" + buyer)).PUT(HttpRequest.BodyPublishers.noBody()).build();
        try (var client = HttpClient.newHttpClient()) {
            var first = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, first.statusCode());
            var receipt = json.readTree(first.body());
            assertEquals(DEADLINE.toString(), receipt.path("expiresAt").asString());
            clock.now = DEADLINE.minusMillis(1);
            assertEquals(first.body(), client.send(request, HttpResponse.BodyHandlers.ofString()).body());
            assertEquals(SOLD_OUT, inventory.reserve(drop.id(), UUID.randomUUID()).outcome());

            clock.now = DEADLINE;
            var expired = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(410, expired.statusCode());
            var body = json.readTree(expired.body());
            assertEquals("EXPIRED", body.get("outcome").asString());
            assertEquals(receipt.get("reservationId"), body.get("reservationId"));
            assertEquals(receipt.get("expiresAt"), body.get("expiresAt"));
            assertEquals(expired.body(), client.send(request, HttpResponse.BodyHandlers.ofString()).body());
            assertEquals(drop, inventory.find(drop.id()));
        }
    }

    @Test
    void aNewBuyerCanClaimThePairAtTheDeadlineWithoutWaitingForTheScheduler() {
        var drop = inventory.openDrop();
        UUID first = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        inventory.reserve(drop.id(), first);
        clock.now = DEADLINE;
        assertEquals(RESERVED, inventory.reserve(drop.id(), next).outcome());
        assertEquals(0, inventory.find(drop.id()).available());
        assertEquals(List.of(next), inventory.find(drop.id()).winningBuyerIds());
        assertEquals("EXPIRED", db.sql("SELECT status FROM reservations WHERE drop_id = ? AND buyer_id = ?")
                .params(drop.id(), first).query(String.class).single());
    }

    @Test
    @Transactional
    void backgroundJobReleasesOnlyDuePairsWithoutAnyApiRequest() {
        var drop = inventory.openDrop(3);
        inventory.reserve(drop.id(), UUID.randomUUID());
        inventory.reserve(drop.id(), UUID.randomUUID());
        clock.now = START.plusSeconds(30);
        var last = inventory.reserve(drop.id(), UUID.randomUUID());

        clock.now = DEADLINE;
        expiryJob.run();
        expiryJob.run();
        // Read directly so that find() cannot perform the job's work for it.
        assertEquals(2, db.sql("SELECT available FROM drops WHERE id = ?")
                .param(drop.id()).query(Integer.class).single());
        assertEquals(List.of(last.buyerId()), inventory.find(drop.id()).winningBuyerIds());
        clock.now = last.expiresAt();
        assertEquals(drop, inventory.find(drop.id()));
    }

    @Test
    void concurrentExpiryAndNewBuyersCanReallocateTheLastPairOnlyOnce() throws Exception {
        var drop = inventory.openDrop();
        inventory.reserve(drop.id(), UUID.randomUUID());
        clock.now = DEADLINE;
        var start = new CyclicBarrier(10);
        var attempts = new ArrayList<Future<InventoryService.Outcome>>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 10; i++) {
                boolean expireOnly = i < 2;
                attempts.add(workers.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    if (expireOnly) {
                        inventory.expireReservations(drop.id());
                        return null;
                    }
                    return inventory.reserve(drop.id(), UUID.randomUUID()).outcome();
                }));
            }
            int reserved = 0;
            int soldOut = 0;
            for (var attempt : attempts) {
                var outcome = attempt.get();
                if (outcome == RESERVED) reserved++;
                if (outcome == SOLD_OUT) soldOut++;
            }
            assertEquals(1, reserved);
            assertEquals(7, soldOut);
        }
        assertEquals(0, inventory.find(drop.id()).available());
        assertEquals(List.of("EXPIRED", "HELD"), db.sql("""
                SELECT status FROM reservations WHERE drop_id = ? ORDER BY reserved_at
                """).param(drop.id()).query(String.class).list());
    }

    @Test
    void tenCancellationsReleaseOnePairAndLaterRetriesKeepTheOriginalDecision() throws Exception {
        var drop = inventory.openDrop();
        var original = inventory.reserve(drop.id(), UUID.randomUUID());
        clock.now = DEADLINE.minusMillis(1);
        var firstCancellation = clock.now;
        var start = new CyclicBarrier(10);
        var attempts = new ArrayList<Future<InventoryService.Receipt>>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 10; i++) {
                attempts.add(workers.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return inventory.cancel(drop.id(), original.buyerId());
                }));
            }
            for (var attempt : attempts) {
                var receipt = attempt.get();
                assertEquals(CANCELLED, receipt.outcome());
                assertEquals(original.reservationId(), receipt.reservationId());
            }
        }
        assertEquals(drop, inventory.find(drop.id()));
        var next = inventory.reserve(drop.id(), UUID.randomUUID());
        clock.now = DEADLINE;
        inventory.expireReservations(drop.id());
        assertEquals(CANCELLED, inventory.cancel(drop.id(), original.buyerId()).outcome());
        assertEquals(firstCancellation, db.sql("SELECT cancelled_at FROM reservations WHERE id = ?")
                .param(original.reservationId()).query(OffsetDateTime.class).single().toInstant());
        assertEquals(0, inventory.find(drop.id()).available());
        assertEquals(next.buyerId(), inventory.find(drop.id()).winningBuyerId());
    }

    @Test
    void expiryWinsWhenCancellationAndTheJobMeetAtTheDeadline() throws Exception {
        var drop = inventory.openDrop();
        var original = inventory.reserve(drop.id(), UUID.randomUUID());
        clock.now = DEADLINE;
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var expiry = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                inventory.expireReservations(drop.id());
                return null;
            });
            var cancellation = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return inventory.cancel(drop.id(), original.buyerId());
            });
            expiry.get();
            assertEquals(EXPIRED, cancellation.get().outcome());
        }
        assertEquals(drop, inventory.find(drop.id()));
        assertEquals(EXPIRED, inventory.cancel(drop.id(), original.buyerId()).outcome());
        assertEquals(1, db.sql("SELECT count(*) FROM reservations WHERE id = ? AND status = 'EXPIRED' AND cancelled_at IS NULL")
                .param(original.reservationId()).query(Integer.class).single());
    }

    @Test
    void failedReplacementRollsBackBothExpiryAndStockChanges() {
        var drop = inventory.openDrop();
        inventory.reserve(drop.id(), UUID.randomUUID());
        clock.now = DEADLINE;
        assertThrows(DataIntegrityViolationException.class, () -> inventory.reserve(drop.id(), null));
        assertEquals("HELD", db.sql("SELECT status FROM reservations WHERE drop_id = ?")
                .param(drop.id()).query(String.class).single());
        assertEquals(0, db.sql("SELECT available FROM drops WHERE id = ?")
                .param(drop.id()).query(Integer.class).single());
        assertEquals(drop, inventory.find(drop.id()));
    }
}
