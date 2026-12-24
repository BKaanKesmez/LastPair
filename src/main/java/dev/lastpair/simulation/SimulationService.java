package dev.lastpair.simulation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.lastpair.inventory.InventoryService;
import dev.lastpair.inventory.InventoryService.Drop;
import dev.lastpair.inventory.InventoryService.Receipt;
import org.springframework.stereotype.Service;

import static dev.lastpair.inventory.InventoryService.Outcome.RESERVED;

@Service
public class SimulationService {
    public static final int MAX_BUYERS = 500;
    private final InventoryService inventory;
    private final AtomicBoolean running = new AtomicBoolean();

    public SimulationService(InventoryService inventory) {
        this.inventory = inventory;
    }

    public record Winner(int buyerNumber, UUID buyerId, UUID reservationId, Instant expiresAt) {}
    public record Report(Drop drop, int buyers, int reserved, int soldOut,
                         Integer winnerNumber, List<Integer> winnerNumbers,
                         long elapsedMs, boolean verified, List<Winner> winners) {}
    public static class Busy extends RuntimeException {}
    public static class InvalidSize extends RuntimeException {}

    public Report run(int buyers) throws InterruptedException, ExecutionException {
        return run(buyers, 1);
    }

    public Report run(int buyers, int stock) throws InterruptedException, ExecutionException {
        if (buyers < 2 || buyers > MAX_BUYERS) {
            throw new InvalidSize();
        }
        // Limit the local simulator only. The reservation path has no application lock.
        if (!running.compareAndSet(false, true)) {
            throw new Busy();
        }
        try {
            return compete(inventory.openDrop(stock).id(), buyers, stock);
        } finally {
            running.set(false);
        }
    }

    private Report compete(UUID id, int buyers, int stock) throws InterruptedException, ExecutionException {
        var ready = new CountDownLatch(buyers);
        var start = new CountDownLatch(1);
        var attempts = new ArrayList<Future<Receipt>>(buyers);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (int i = 0; i < buyers; i++) {
                    UUID buyerId = UUID.randomUUID();
                    attempts.add(workers.submit(() -> {
                        ready.countDown();
                        start.await();
                        return inventory.reserve(id, buyerId);
                    }));
                }
                ready.await();
            } catch (InterruptedException | RuntimeException e) {
                workers.shutdownNow();
                throw e;
            }
            long started = System.nanoTime();
            start.countDown();
            int reserved = 0;
            var winnersByBuyer = new HashMap<UUID, Winner>();
            for (int i = 0; i < buyers; i++) {
                Receipt receipt = attempts.get(i).get();
                if (receipt.outcome() == RESERVED) {
                    reserved++;
                    winnersByBuyer.put(receipt.buyerId(),
                            new Winner(i + 1, receipt.buyerId(), receipt.reservationId(), receipt.expiresAt()));
                }
            }
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            Drop stored = inventory.find(id);
            int expected = Math.min(buyers, stock);
            boolean verified = stored.initialStock() == stock && reserved == expected
                    && stored.available() == stock - expected
                    && winnersByBuyer.size() == reserved && stored.winningBuyerIds().size() == reserved
                    && winnersByBuyer.keySet().equals(Set.copyOf(stored.winningBuyerIds()));
            List<Winner> winners = stored.winningBuyerIds().stream()
                    .map(winnersByBuyer::get).filter(Objects::nonNull).toList();
            List<Integer> numbers = winners.stream().map(Winner::buyerNumber).toList();
            Integer winner = stored.initialStock() == 1 && !numbers.isEmpty() ? numbers.getFirst() : null;
            return new Report(stored, buyers, reserved, buyers - reserved, winner, numbers, elapsed, verified, winners);
        }
    }
}
