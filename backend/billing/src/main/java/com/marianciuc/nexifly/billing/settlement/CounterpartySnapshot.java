package com.marianciuc.nexifly.billing.settlement;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A counterparty's name and address as inventory last reported them (V7), for lists and PDFs. */
@Entity
@Table(name = "counterparty_snapshots")
@IdClass(CounterpartySnapshot.Key.class)
@Getter
@Setter
@NoArgsConstructor
public class CounterpartySnapshot extends AssignedIdEntity<CounterpartySnapshot.Key> {

    /** Composite primary key. */
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private UUID companyId;
        private UUID counterpartyId;
    }

    @Id
    @Column(name = "company_id")
    private UUID companyId;
    @Id
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    private String name;
    private String nip;
    private String street;
    @Column(name = "postal_code")
    private String postalCode;
    private String city;
    private String country;
    @Column(name = "is_customer")
    private boolean customer;
    @Column(name = "is_supplier")
    private boolean supplier;
    private String status;
    @Column(name = "payment_term_days")
    private Integer paymentTermDays;
    @Column(name = "refreshed_at")
    private Instant refreshedAt;

    @Override
    public Key getId() {
        return new Key(companyId, counterpartyId);
    }
}
