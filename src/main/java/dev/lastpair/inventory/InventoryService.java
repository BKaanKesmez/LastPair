package dev.lastpair.inventory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {
    public static final String SKU = "LP-01-42";
    public static final int MAX_STOCK = 100;

    private final JdbcClient db;

    public InventoryService(JdbcClient db) {
        this.db = db;
    }

    public record Drop(UUID id, String sku, int initialStock, int available,
                       UUID winningBuyerId, List<UUID> winningBuyerIds) {}
    public enum Outcome { RESERVED, SOLD_OUT }
    public record Receipt(UUID dropId, UUID buyerId, Outcome outcome, UUID reservationId) {}
    public static class UnknownDrop extends RuntimeException {}
    public static class InvalidStock extends RuntimeException {}

    public Drop openDrop() {
        return openDrop(1);
    }

    public Drop openDrop(int stock) {
        if (stock < 1 || stock > MAX_STOCK) {
            throw new InvalidStock();
        }
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO drops (id, sku, initial_stock, available) VALUES (?, ?, ?, ?)")
                .params(id, SKU, stock, stock).update();
        return new Drop(id, SKU, stock, stock, null, List.of());
    }

    public Drop find(UUID id) {
        return db.sql("""
                SELECT d.sku, d.initial_stock, d.available, r.buyer_id
                FROM drops d LEFT JOIN reservations r ON r.drop_id = d.id
                WHERE d.id = ?
                ORDER BY r.reserved_at, r.id
                """)
                .param(id)
                .query(rows -> {
                    if (!rows.next()) {
                        throw new UnknownDrop();
                    }
                    String sku = rows.getString("sku");
                    int initialStock = rows.getInt("initial_stock");
                    int available = rows.getInt("available");
                    var winners = new ArrayList<UUID>();
                    do {
                        UUID buyerId = rows.getObject("buyer_id", UUID.class);
                        if (buyerId != null) {
                            winners.add(buyerId);
                        }
                    } while (rows.next());
                    UUID winner = initialStock == 1 && !winners.isEmpty() ? winners.getFirst() : null;
                    return new Drop(id, sku, initialStock, available, winner, List.copyOf(winners));
                });
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt reserve(UUID dropId, UUID buyerId) {
        // Serialize retries for this drop before checking whether the buyer already won.
        db.sql("SELECT id FROM drops WHERE id = ? FOR UPDATE")
                .param(dropId).query(UUID.class).optional().orElseThrow(UnknownDrop::new);
        var existing = db.sql("SELECT id FROM reservations WHERE drop_id = ? AND buyer_id = ?")
                .params(dropId, buyerId).query(UUID.class).optional();
        if (existing.isPresent()) {
            return new Receipt(dropId, buyerId, Outcome.RESERVED, existing.get());
        }

        int changed = db.sql("""
                UPDATE drops
                SET available = available - 1
                WHERE id = ? AND available > 0
                """).param(dropId).update();

        if (changed == 0) {
            return new Receipt(dropId, buyerId, Outcome.SOLD_OUT, null);
        }

        UUID reservationId = UUID.randomUUID();
        db.sql("INSERT INTO reservations (id, drop_id, buyer_id) VALUES (?, ?, ?)")
                .params(reservationId, dropId, buyerId).update();
        return new Receipt(dropId, buyerId, Outcome.RESERVED, reservationId);
    }
}
