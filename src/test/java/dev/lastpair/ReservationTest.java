package dev.lastpair;

import dev.lastpair.inventory.InventoryService;
import dev.lastpair.inventory.InventoryService.Receipt;
import dev.lastpair.simulation.SimulationService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static dev.lastpair.inventory.InventoryService.Outcome.RESERVED;
import static dev.lastpair.inventory.InventoryService.Outcome.SOLD_OUT;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Timeout(60)
class ReservationTest {
    @Autowired InventoryService inventory;
    @Autowired SimulationService simulations;
    @Autowired JdbcClient db;
    @Autowired TransactionTemplate transaction;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;

    private int reservations(UUID id) {
        return db.sql("SELECT count(*) FROM reservations WHERE drop_id = ?")
                .param(id).query(Integer.class).single();
    }

    @Test
    void oneWinnerWithFiveHundredBuyers() throws Exception {
        var result = simulations.run(500);
        assertEquals(1, result.reserved());
        assertEquals(499, result.soldOut());
        assertEquals(0, result.drop().available());
        assertEquals(1, reservations(result.drop().id()));
        assertTrue(result.verified());
        System.out.println("500 contenders: " + result);
    }

    @Test
    void threeWinnersWithFiveHundredBuyers() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var response = call(client, "POST", "/api/simulations?buyers=500&stock=3");
            assertEquals(200, response.statusCode());
            var result = json.readValue(response.body(), SimulationService.Report.class);
            assertEquals(500, result.buyers());
            assertEquals(3, result.reserved());
            assertEquals(497, result.soldOut());
            assertEquals(3, result.drop().initialStock());
            assertEquals(0, result.drop().available());
            assertNull(result.drop().winningBuyerId());
            assertNull(result.winnerNumber());
            assertEquals(3, result.winnerNumbers().size());
            assertEquals(3, Set.copyOf(result.winnerNumbers()).size());
            assertTrue(result.winnerNumbers().stream().allMatch(n -> n >= 1 && n <= 500));
            assertTrue(result.verified());

            UUID dropId = result.drop().id();
            List<UUID> buyers = db.sql("SELECT buyer_id FROM reservations WHERE drop_id = ?")
                    .param(dropId).query(UUID.class).list();
            assertEquals(3, buyers.size());
            assertEquals(3, buyers.stream().distinct().count());
            assertEquals(Set.copyOf(buyers), Set.copyOf(result.drop().winningBuyerIds()));
            assertEquals(0, db.sql("SELECT available FROM drops WHERE id = ?")
                    .param(dropId).query(Integer.class).single());
            System.out.println("500 contenders for 3 pairs: " + result);
        }
    }

    @Test
    void simulationWinnersKeepTheirReservationIdsOnHttpRetry() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var response = call(client, "POST", "/api/simulations?buyers=5&stock=3");
            assertEquals(200, response.statusCode());
            var report = json.readTree(response.body());
            var winners = report.path("winners");
            assertEquals(3, winners.size());
            String path = "/api/drops/" + report.get("drop").get("id").asString();
            for (int i = 0; i < winners.size(); i++) {
                var winner = winners.get(i);
                assertEquals(report.get("winnerNumbers").get(i), winner.get("buyerNumber"));
                assertEquals(report.get("drop").get("winningBuyerIds").get(i), winner.get("buyerId"));
                var retry = call(client, "PUT", path + "/reservations/" + winner.get("buyerId").asString());
                assertEquals(200, retry.statusCode());
                var receipt = json.readTree(retry.body());
                assertEquals(winner.get("reservationId"), receipt.get("reservationId"));
                assertTrue(winner.hasNonNull("expiresAt"));
                assertEquals(winner.get("expiresAt"), receipt.get("expiresAt"));
            }
            assertEquals(report.get("drop"), json.readTree(call(client, "GET", path).body()));
        }
    }

    @Test
    void concurrentRetriesShareOneReservationWhileStockRemains() throws Exception {
        UUID dropId = inventory.openDrop(3).id();
        UUID buyerId = UUID.randomUUID();
        var start = new CyclicBarrier(10);
        var attempts = new ArrayList<Future<Receipt>>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 10; i++) {
                attempts.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return inventory.reserve(dropId, buyerId);
                }));
            }
            Receipt first = attempts.getFirst().get();
            assertEquals(RESERVED, first.outcome());
            assertNotNull(first.reservationId());
            for (var attempt : attempts) {
                assertEquals(first, attempt.get());
            }
            assertEquals(first.reservationId(), db.sql("SELECT id FROM reservations WHERE drop_id = ?")
                    .param(dropId).query(UUID.class).single());
        }
        assertEquals(2, inventory.find(dropId).available());
        assertEquals(List.of(buyerId), inventory.find(dropId).winningBuyerIds());
    }

    @Test
    void twoBuyersLeaveOneOfThreePairsAvailable() throws Exception {
        var result = simulations.run(2, 3);
        assertEquals(2, result.reserved());
        assertEquals(0, result.soldOut());
        assertEquals(1, result.drop().available());
        assertEquals(2, reservations(result.drop().id()));
        assertTrue(result.verified());
    }

    @Test
    void everyWinnerCanRetryAfterAllThreePairsAreReserved() {
        UUID dropId = inventory.openDrop(3).id();
        var receipts = new ArrayList<Receipt>();
        for (int i = 0; i < 3; i++) {
            receipts.add(inventory.reserve(dropId, UUID.randomUUID()));
        }
        for (Receipt receipt : receipts) {
            assertEquals(RESERVED, receipt.outcome());
            assertEquals(receipt, inventory.reserve(dropId, receipt.buyerId()));
        }
        assertEquals(SOLD_OUT, inventory.reserve(dropId, UUID.randomUUID()).outcome());
        assertEquals(3, reservations(dropId));
        assertEquals(0, inventory.find(dropId).available());
    }

    @Test
    void failedInsertRestoresAllThreePairs() {
        UUID dropId = inventory.openDrop(3).id();
        // A null buyer violates reservations.buyer_id NOT NULL after the stock update.
        assertThrows(DataIntegrityViolationException.class, () -> inventory.reserve(dropId, null));
        assertEquals(0, reservations(dropId));
        assertEquals(3, inventory.find(dropId).available());
    }

    @Test
    void retriesOfTheWinningRequestShareOneReservation() throws Exception {
        var drop = inventory.openDrop();
        var buyer = UUID.randomUUID();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Receipt> retry = () -> {
                start.await();
                return inventory.reserve(drop.id(), buyer);
            };
            var first = pool.submit(retry);
            var second = pool.submit(retry);
            start.countDown();
            assertEquals(RESERVED, first.get().outcome());
            assertEquals(first.get(), second.get());
        }
        assertEquals(1, reservations(drop.id()));
        assertEquals(SOLD_OUT, inventory.reserve(drop.id(), UUID.randomUUID()).outcome());
    }

    @Test
    void dropsDoNotShareStock() {
        var a = inventory.openDrop();
        var b = inventory.openDrop();
        inventory.reserve(a.id(), UUID.randomUUID());
        assertEquals(1, inventory.find(b.id()).available());
        assertNull(inventory.find(b.id()).winningBuyerId());
    }

    @Test
    void rollbackRestoresStockAndRemovesReservation() {
        var drop = inventory.openDrop();
        transaction.executeWithoutResult(tx -> {
            inventory.reserve(drop.id(), UUID.randomUUID());
            assertEquals(1, reservations(drop.id()));
            tx.setRollbackOnly();
        });
        assertEquals(0, reservations(drop.id()));
        assertEquals(drop, inventory.find(drop.id()));
    }

    @Test
    void httpContractIncludesRetryConflictAndMissingDrop() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var opened = call(client, "POST", "/api/drops");
            assertEquals(201, opened.statusCode());
            assertEquals(1, json.readTree(opened.body()).get("initialStock").intValue());
            String path = opened.headers().firstValue("Location").orElseThrow();
            String attempt = path + "/reservations/" + UUID.randomUUID();
            var response = call(client, "PUT", attempt);
            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("RESERVED"));
            assertEquals(response.body(), call(client, "PUT", attempt).body());
            var lost = call(client, "PUT", path + "/reservations/" + UUID.randomUUID());
            assertEquals(409, lost.statusCode());
            assertTrue(lost.body().contains("SOLD_OUT"));
            var stored = json.readValue(call(client, "GET", path).body(), InventoryService.Drop.class);
            assertNotNull(stored.winningBuyerId());
            assertEquals(List.of(stored.winningBuyerId()), stored.winningBuyerIds());
            assertEquals(404, call(client, "PUT", "/api/drops/" + UUID.randomUUID()
                    + "/reservations/" + UUID.randomUUID()).statusCode());
            assertEquals(404, call(client, "GET", "/api/drops/" + UUID.randomUUID()).statusCode());
            assertEquals(400, call(client, "GET", "/api/drops/invalid").statusCode());
        }
    }

    @Test
    void httpRetryReturnsSameReservationWhileTwoPairsRemain() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var opened = call(client, "POST", "/api/drops?stock=3");
            assertEquals(201, opened.statusCode());
            String path = opened.headers().firstValue("Location").orElseThrow();
            UUID buyerId = UUID.randomUUID();
            String attempt = path + "/reservations/" + buyerId;
            var first = call(client, "PUT", attempt);
            var retry = call(client, "PUT", attempt);
            assertEquals(200, first.statusCode());
            assertEquals(200, retry.statusCode());
            assertEquals(first.body(), retry.body());
            assertNotNull(json.readValue(first.body(), Receipt.class).reservationId());
            var stored = json.readValue(call(client, "GET", path).body(), InventoryService.Drop.class);
            assertEquals(3, stored.initialStock());
            assertEquals(2, stored.available());
            assertEquals(List.of(buyerId), stored.winningBuyerIds());
            assertNull(stored.winningBuyerId());
        }
    }

    @Test
    void duplicateCancellationReturnsOnePairAndPreservesTheOriginalReceipt() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var drop = inventory.openDrop(3);
            UUID buyer = UUID.randomUUID();
            UUID other = UUID.randomUUID();
            var original = inventory.reserve(drop.id(), buyer);
            inventory.reserve(drop.id(), other);
            String path = "/api/drops/" + drop.id() + "/reservations/" + buyer;

            var cancelled = call(client, "DELETE", path);
            assertEquals(200, cancelled.statusCode());
            var body = json.readTree(cancelled.body());
            assertEquals("CANCELLED", body.get("outcome").asString());
            assertEquals(original.reservationId().toString(), body.get("reservationId").asString());
            var repeated = call(client, "DELETE", path);
            assertEquals(200, repeated.statusCode());
            assertEquals(cancelled.body(), repeated.body());
            var retry = call(client, "PUT", path);
            assertEquals(410, retry.statusCode());
            assertEquals(cancelled.body(), retry.body());
            assertEquals(2, inventory.find(drop.id()).available());
            assertEquals(List.of(other), inventory.find(drop.id()).winningBuyerIds());
            assertEquals(2, reservations(drop.id()));
            assertEquals(RESERVED, inventory.reserve(drop.id(), UUID.randomUUID()).outcome());
        }
    }

    @Test
    void unknownReservationOrDropCannotChangeStock() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var drop = inventory.openDrop();
            var buyer = UUID.randomUUID();
            inventory.reserve(drop.id(), buyer);
            assertEquals(404, call(client, "DELETE", "/api/drops/" + drop.id()
                    + "/reservations/" + UUID.randomUUID()).statusCode());
            assertEquals(404, call(client, "DELETE", "/api/drops/" + UUID.randomUUID()
                    + "/reservations/" + buyer).statusCode());
            assertEquals(0, inventory.find(drop.id()).available());
            assertEquals(buyer, inventory.find(drop.id()).winningBuyerId());
        }
    }

    @Test
    void httpValidatesStockForDropsAndSimulations() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            for (String stock : List.of("0", "-1", "101", "1.5", "oops")) {
                assertEquals(400, call(client, "POST", "/api/drops?stock=" + stock).statusCode());
                assertEquals(400, call(client, "POST", "/api/simulations?buyers=2&stock=" + stock).statusCode());
            }
            var opened = call(client, "POST", "/api/drops?stock=100");
            assertEquals(201, opened.statusCode());
            assertEquals(100, json.readTree(opened.body()).get("available").intValue());
        }
    }

    @Test
    void httpRejectsUnboundedSimulationSizes() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            for (String n : List.of("-5", "0", "1", "501", "oops")) {
                assertEquals(400, call(client, "POST", "/api/simulations?buyers=" + n).statusCode());
            }
            var ok = call(client, "POST", "/api/simulations?buyers=2");
            assertEquals(200, ok.statusCode());
            assertTrue(ok.body().contains("\"verified\":true"));
            var result = json.readValue(ok.body(), SimulationService.Report.class);
            assertNotNull(result.winnerNumber());
            assertEquals(List.of(result.winnerNumber()), result.winnerNumbers());
        }
    }

    private HttpResponse<String> call(HttpClient client, String method, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
