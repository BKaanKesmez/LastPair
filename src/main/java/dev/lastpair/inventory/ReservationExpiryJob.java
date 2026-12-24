package dev.lastpair.inventory;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReservationExpiryJob {
    private final JdbcClient db;
    private final Clock clock;
    private final InventoryService inventory;

    public ReservationExpiryJob(JdbcClient db, Clock clock, InventoryService inventory) {
        this.db = db;
        this.clock = clock;
        this.inventory = inventory;
    }

    @Scheduled(cron = "${lastpair.expiration-cron:*/5 * * * * *}")
    public void run() {
        // Each drop is processed in its own transaction, with the deadline checked again under lock.
        var due = db.sql("""
                SELECT DISTINCT drop_id FROM reservations WHERE status = 'HELD' AND expires_at <= ?
                """).param(OffsetDateTime.now(clock)).query(UUID.class).list();
        due.forEach(inventory::expireReservations);
    }
}
