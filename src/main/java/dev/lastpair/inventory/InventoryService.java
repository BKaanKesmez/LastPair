package dev.lastpair.inventory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {
    public static final String SKU = "LP-01-42";
    public static final int MAX_STOCK = 100;

    private final JdbcClient db;
    private final Clock clock;
    private final Duration reservationTtl;

    public InventoryService(JdbcClient db, Clock clock, @Value("${lastpair.reservation-ttl}") Duration reservationTtl) {
        this.db = db;
        this.clock = clock;
        this.reservationTtl = reservationTtl.truncatedTo(ChronoUnit.MICROS);
        if (!this.reservationTtl.isPositive()) {
            throw new IllegalArgumentException("Reservation duration must be at least one microsecond");
        }
    }

    public record Drop(UUID id, String sku, int initialStock, int available,
                       UUID winningBuyerId, List<UUID> winningBuyerIds) {}
    public enum Outcome { RESERVED, SOLD_OUT, EXPIRED, CANCELLED }
    public record Receipt(UUID dropId, UUID buyerId, Outcome outcome, UUID reservationId, Instant expiresAt) {}
    public static class UnknownDrop extends RuntimeException {}
    public static class UnknownReservation extends RuntimeException {}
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

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Drop find(UUID id) {
        lockAndExpire(id);
        return db.sql("""
                SELECT d.sku, d.initial_stock, d.available, r.buyer_id
                FROM drops d LEFT JOIN reservations r ON r.drop_id = d.id AND r.status = 'HELD'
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
        OffsetDateTime now = lockAndExpire(dropId);
        var existing = findReceipt(dropId, buyerId);
        if (existing.isPresent()) {
            return existing.get();
        }

        int changed = db.sql("""
                UPDATE drops
                SET available = available - 1
                WHERE id = ? AND available > 0
                """).param(dropId).update();

        if (changed == 0) {
            return new Receipt(dropId, buyerId, Outcome.SOLD_OUT, null, null);
        }

        UUID reservationId = UUID.randomUUID();
        OffsetDateTime expiresAt = now.plus(reservationTtl);
        db.sql("""
                INSERT INTO reservations (id, drop_id, buyer_id, reserved_at, expires_at)
                VALUES (?, ?, ?, ?, ?)
                """).params(reservationId, dropId, buyerId, now, expiresAt).update();
        return new Receipt(dropId, buyerId, Outcome.RESERVED, reservationId, expiresAt.toInstant());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt cancel(UUID dropId, UUID buyerId) {
        OffsetDateTime now = lockAndExpire(dropId);
        int cancelled = db.sql("""
                UPDATE reservations SET status = 'CANCELLED', cancelled_at = ?
                WHERE drop_id = ? AND buyer_id = ? AND status = 'HELD'
                """).params(now, dropId, buyerId).update();
        restoreStock(dropId, cancelled);
        return findReceipt(dropId, buyerId).orElseThrow(UnknownReservation::new);
    }

    private Optional<Receipt> findReceipt(UUID dropId, UUID buyerId) {
        return db.sql("""
                SELECT id, status, expires_at FROM reservations WHERE drop_id = ? AND buyer_id = ?
                """).params(dropId, buyerId).query((row, index) -> {
                    Outcome outcome = switch (row.getString("status")) {
                        case "HELD" -> Outcome.RESERVED;
                        case "EXPIRED" -> Outcome.EXPIRED;
                        case "CANCELLED" -> Outcome.CANCELLED;
                        default -> throw new IllegalStateException("Unexpected reservation status");
                    };
                    return new Receipt(dropId, buyerId, outcome, row.getObject("id", UUID.class),
                            row.getObject("expires_at", OffsetDateTime.class).toInstant());
                }).optional();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void expireReservations(UUID dropId) {
        lockAndExpire(dropId);
    }

    private OffsetDateTime lockAndExpire(UUID dropId) {
        db.sql("SELECT id FROM drops WHERE id = ? FOR UPDATE")
                .param(dropId).query(UUID.class).optional().orElseThrow(UnknownDrop::new);
        // Decide after acquiring the lock, at the precision shared by H2 and PostgreSQL.
        OffsetDateTime now = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        int expired = db.sql("""
                UPDATE reservations SET status = 'EXPIRED'
                WHERE drop_id = ? AND status = 'HELD' AND expires_at <= ?
                """).params(dropId, now).update();
        restoreStock(dropId, expired);
        return now;
    }

    private void restoreStock(UUID dropId, int released) {
        if (released > 0) {
            db.sql("UPDATE drops SET available = available + ? WHERE id = ?")
                    .params(released, dropId).update();
        }
    }
}
