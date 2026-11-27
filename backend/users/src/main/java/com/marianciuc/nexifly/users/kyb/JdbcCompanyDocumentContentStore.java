package com.marianciuc.nexifly.users.kyb;

import java.time.Clock;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** {@link CompanyDocumentContentStore} in PostgreSQL ({@code users.company_documents.content bytea}). */
@Component
public class JdbcCompanyDocumentContentStore implements CompanyDocumentContentStore {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public JdbcCompanyDocumentContentStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void put(UUID documentId, byte[] content) {
        int updated = jdbc.update("UPDATE users.company_documents SET content = ? WHERE id = ?", content, documentId);
        if (updated != 1) {
            throw new IllegalStateException("Document row " + documentId + " does not exist");
        }
    }

    @Override
    public Optional<byte[]> load(UUID documentId) {
        List<byte[]> rows = jdbc.query("SELECT content FROM users.company_documents WHERE id = ?",
                (rs, n) -> rs.getBytes(1), documentId);
        return rows.stream().filter(b -> b != null).findFirst();
    }

    @Override
    public void logAccess(UUID documentId, UUID userId) {
        jdbc.update("INSERT INTO users.document_access_log (document_id, user_id, at) VALUES (?, ?, ?)", documentId,
                userId, Timestamp.from(clock.instant()));
    }
}
