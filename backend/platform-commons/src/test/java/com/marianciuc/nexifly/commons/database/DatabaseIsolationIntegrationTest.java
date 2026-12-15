package com.marianciuc.nexifly.commons.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Database-per-service on one PostgreSQL instance (ADR-051): runs the real bootstrap scripts of Compose and Kubernetes and
 * checks the whole role x database matrix. A service role works in its own database and is refused by every other one.
 */
@Tag("integration")
class DatabaseIsolationIntegrationTest {

    private static final List<String> SERVICES = List.of("users", "orders", "inventory", "logistic", "billing",
            "notification", "analytics", "rfq", "integration");
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @ParameterizedTest
    @ValueSource(strings = {"Configuration/postgres/init/01-nexlify.sh", "k8s/base/infra/postgres/01-nexlify.sh"})
    void everyRoleReachesOnlyItsOwnDatabase(String script) throws SQLException {
        Path file = Path.of("..", "..").resolve(script);
        assertThat(Files.exists(file)).as("bootstrap script %s", file.toAbsolutePath()).isTrue();

        try (PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine")) {
            postgres.withUsername("postgres").withDatabaseName("postgres")
                    .withCopyFileToContainer(MountableFile.forHostPath(file, 0555),
                            "/docker-entrypoint-initdb.d/01-nexlify.sh")
                    .withEnv("KEYCLOAK_DB_PASSWORD", "keycloak");
            for (String service : SERVICES) {
                postgres.withEnv("SVC_" + service.toUpperCase(Locale.ROOT) + "_PASSWORD", "svc_" + service);
            }
            postgres.start();

            List<String> databases = new ArrayList<>(SERVICES.stream().map(s -> "nexlify_" + s).toList());
            databases.add("keycloak");
            for (String service : SERVICES) {
                String own = "nexlify_" + service;
                ownDatabaseIsUsable(postgres, service, own);
                for (String foreign : databases) {
                    if (!foreign.equals(own)) {
                        assertThatThrownBy(() -> connect(postgres, foreign, "svc_" + service).close())
                                .as("svc_%s -> %s", service, foreign)
                                .isInstanceOfSatisfying(SQLException.class,
                                        e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
                    }
                }
            }
        }
    }

    /** What the V1 migrations do as the runtime role, plus a table that must land in the service schema. */
    private static void ownDatabaseIsUsable(PostgreSQLContainer postgres, String service, String database)
            throws SQLException {
        try (Connection c = connect(postgres, database, "svc_" + service); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS " + service);
            st.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto");
            st.execute("CREATE TABLE isolation_probe (id INT)");
            try (ResultSet rs = st.executeQuery("SELECT to_regclass('" + service + ".isolation_probe') IS NOT NULL, "
                    + "pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean(1)).as("search_path of svc_%s", service).isTrue();
                assertThat(rs.getString(2)).as("a runtime role must not be able to drop %s", database)
                        .isEqualTo("postgres");
            }
        }
    }

    private static Connection connect(PostgreSQLContainer postgres, String database, String role) throws SQLException {
        String url = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + database;
        return DriverManager.getConnection(url, role, role);
    }
}
