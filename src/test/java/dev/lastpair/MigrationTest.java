package dev.lastpair;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;
import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MigrationTest {
    @Autowired DataSource dataSource;
    @Autowired JdbcClient db;

    private final String schema = "fixture_" + UUID.randomUUID().toString().replace("-", "");
    private final String drops = schema + ".drops";
    private final String reservations = schema + ".reservations";

    @BeforeEach
    void createFixture() {
        db.sql("CREATE SCHEMA " + schema).update();
    }

    @AfterEach
    void removeFixture() {
        db.sql("DROP SCHEMA " + schema + " CASCADE").update();
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).schemas(schema).target(version).load().migrate();
    }

    @Test
    void connectsToExpectedDatabase(@Value("${spring.datasource.url}") String jdbcUrl) throws SQLException {
        // CI specifies its target independently so a missing JDBC_URL cannot silently fall back to H2.
        String expected = System.getenv().getOrDefault("LASTPAIR_TEST_DATABASE", jdbcUrl.split(":", 3)[1]);
        try (var connection = dataSource.getConnection()) {
            String actual = connection.getMetaData().getDatabaseProductName();
            assertEquals(expected, actual.toLowerCase(Locale.ROOT));
        }
    }

    @Test
    void emptySchemaSupportsMultiplePairsAndEnforcesLimits() {
        migrateTo("2");
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO " + drops + " (id, sku, initial_stock, available) VALUES (?, 'LP-01-42', 3, 3)")
                .param(id).update();
        for (int invalid : new int[] {-1, 4}) {
            assertThrows(DataIntegrityViolationException.class, () ->
                    db.sql("UPDATE " + drops + " SET available = ? WHERE id = ?").params(invalid, id).update());
        }

        UUID buyer = UUID.randomUUID();
        String insert = "INSERT INTO " + reservations + " (id, drop_id, buyer_id) VALUES (?, ?, ?)";
        db.sql(insert).params(UUID.randomUUID(), id, buyer).update();
        db.sql(insert).params(UUID.randomUUID(), id, UUID.randomUUID()).update();
        assertThrows(DataIntegrityViolationException.class, () ->
                db.sql(insert).params(UUID.randomUUID(), id, buyer).update());
    }

    @Test
    void v3KeepsTheOriginalReservationAndAddsAFiveMinuteDeadline() {
        migrateTo("2");
        UUID drop = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        var time = OffsetDateTime.parse("2026-01-02T10:00:00+03:00");
        db.sql("INSERT INTO " + drops + " (id, sku, available) VALUES (?, 'LP-01-42', 0)")
                .param(drop).update();
        db.sql("INSERT INTO " + reservations + " (id, drop_id, buyer_id, reserved_at) VALUES (?, ?, ?, ?)")
                .params(reservation, drop, UUID.randomUUID(), time).update();

        migrateTo("3");

        var expiry = db.sql("SELECT expires_at FROM " + reservations
                + " WHERE id = ? AND drop_id = ? AND status = 'HELD'")
                .params(reservation, drop).query(OffsetDateTime.class).single();
        assertEquals(time.plusMinutes(5).toInstant(), expiry.toInstant());
        assertEquals(0, db.sql("SELECT available FROM " + drops + " WHERE id = ?")
                .param(drop).query(Integer.class).single());
        assertThrows(DataIntegrityViolationException.class, () ->
                db.sql("UPDATE " + reservations + " SET status = 'INVALID'").update());
        assertThrows(DataIntegrityViolationException.class, () ->
                db.sql("UPDATE " + reservations + " SET expires_at = reserved_at").update());
    }

    @Test
    void v4PreservesExistingStatesAndRequiresACancellationTime() {
        migrateTo("3");
        var drop = UUID.randomUUID();
        var start = OffsetDateTime.parse("2026-12-01T12:00:00Z");
        db.sql("INSERT INTO " + drops + " (id, sku, available) VALUES (?, 'LP-01-42', 0)")
                .param(drop).update();
        for (String status : new String[]{"HELD", "EXPIRED"}) {
            db.sql("INSERT INTO " + reservations
                    + " (id, drop_id, buyer_id, status, reserved_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)")
                    .params(UUID.randomUUID(), drop, UUID.randomUUID(), status, start, start.plusMinutes(5)).update();
        }
        migrateTo("4");
        assertEquals(2, db.sql("SELECT count(*) FROM " + reservations + " WHERE cancelled_at IS NULL")
                .query(Integer.class).single());
        String update = "UPDATE " + reservations + " SET status = 'CANCELLED', cancelled_at = ? WHERE status = 'HELD'";
        assertThrows(DataIntegrityViolationException.class, () -> db.sql(update).param(start.plusMinutes(5)).update());
        assertThrows(DataIntegrityViolationException.class, () -> db.sql("UPDATE " + reservations
                + " SET status = 'CANCELLED' WHERE status = 'HELD'").update());
        assertEquals(1, db.sql(update).param(start.plusMinutes(1)).update());
        assertEquals(1, db.sql("SELECT count(*) FROM " + reservations + " WHERE status = 'EXPIRED'")
                .query(Integer.class).single());
    }

    @Test
    void migrationPreservesOpenAndReservedV1Drops() {
        migrateTo("1");
        UUID open = UUID.randomUUID();
        UUID sold = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        db.sql("INSERT INTO " + drops + " (id, sku, available) VALUES (?, ?, 1), (?, ?, 0)")
                .params(open, "LP-01-42", sold, "LP-01-42").update();
        db.sql("INSERT INTO " + reservations + " (drop_id, buyer_id) VALUES (?, ?)")
                .params(sold, buyer).update();

        migrateTo("2");

        assertEquals(2, db.sql("SELECT count(*) FROM " + drops + " WHERE initial_stock = 1")
                .query(Integer.class).single());
        String available = "SELECT available FROM " + drops + " WHERE id = ?";
        assertEquals(1, db.sql(available).param(open).query(Integer.class).single());
        assertEquals(0, db.sql(available).param(sold).query(Integer.class).single());
        assertEquals(buyer, db.sql("SELECT buyer_id FROM " + reservations
                + " WHERE drop_id = ? AND id IS NOT NULL")
                .param(sold).query(UUID.class).single());
    }
}
