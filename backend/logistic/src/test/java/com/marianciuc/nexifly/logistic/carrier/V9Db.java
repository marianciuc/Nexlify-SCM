package com.marianciuc.nexifly.logistic.carrier;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** A fresh Postgres 16 database per call with the logistic Flyway migrations applied (no Spring context, no Kafka). */
public final class V9Db {

    private static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_DB", "postgres")
            .withEnv("POSTGRES_USER", "it")
            .withEnv("POSTGRES_PASSWORD", "it")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2)
                    .withStartupTimeout(Duration.ofMinutes(2)));
    private static final AtomicInteger DBS = new AtomicInteger();

    static {
        POSTGRES.start();
    }

    private V9Db() {
    }

    /** @param target last version to apply ({@code "8"}), {@code null} for all migrations */
    public static JdbcTemplate migrated(String target) {
        String db = "ws6_" + DBS.incrementAndGet();
        new JdbcTemplate(ds("postgres")).execute("CREATE DATABASE " + db);
        DataSource ds = ds(db);
        var config = Flyway.configure().dataSource(ds).schemas("logistic").defaultSchema("logistic")
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        config.load().migrate();
        return new JdbcTemplate(ds);
    }

    /** All migrations plus the demo seed ({@code db/seed}, as under profile {@code local}); the Flyway handle allows a re-run. */
    public static Flyway seeded() {
        String db = "ws6_" + DBS.incrementAndGet();
        new JdbcTemplate(ds("postgres")).execute("CREATE DATABASE " + db);
        Flyway flyway = Flyway.configure().dataSource(ds(db)).schemas("logistic").defaultSchema("logistic")
                .locations("classpath:db/migration", "classpath:db/seed").load();
        flyway.migrate();
        return flyway;
    }

    private static DataSource ds(String db) {
        return new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432)
                + "/" + db + "?currentSchema=logistic", "it", "it");
    }
}
