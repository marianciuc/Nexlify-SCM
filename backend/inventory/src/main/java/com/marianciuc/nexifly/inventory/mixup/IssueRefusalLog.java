package com.marianciuc.nexifly.inventory.mixup;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.documents.IssueRefusals;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes the refusal in a transaction of its own: the posting that was refused rolls back, the record stays. */
@Component
public class IssueRefusalLog implements IssueRefusals {

    private final JdbcTemplate jdbc;

    public IssueRefusalLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID companyId, UUID warehouseId, UUID productId, String documentType, int requested,
                       int available) {
        jdbc.update("""
                INSERT INTO issue_refusals (id, company_id, warehouse_id, product_id, document_type, requested, available)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), companyId, warehouseId, productId, documentType,
                requested, available);
    }
}
