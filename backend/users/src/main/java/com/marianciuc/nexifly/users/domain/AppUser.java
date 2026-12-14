package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.users.support.CsvSetConverter;
import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** Employee of a company (company employees and platform staff alike). Roles are canonical names (vault 03). */
@Entity
@Table(name = "users")
@Getter
@Setter
public class AppUser {

    public static final String ACTIVE = "ACTIVE";
    public static final String INVITED = "INVITED";
    public static final String DEACTIVATED = "DEACTIVATED";

    @Id
    private UUID id;

    @Column(name = "company_id")
    private UUID companyId;

    @Column(nullable = false, unique = true)
    private String email;

    private String firstName;
    private String lastName;

    @Column(name = "phone_number")
    private String phone;

    private String keycloakId;
    private String passwordHash;

    @Convert(converter = CsvSetConverter.class)
    @Column(nullable = false)
    private Set<String> roles = new LinkedHashSet<>();

    /** "Właściciel" flag shown as OWNER on the employee screen. */
    private boolean owner;

    @Column(name = "account_status", nullable = false)
    private String status = ACTIVE;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 1)
    private String gender;
    private String warehouseId;
    private String inviteToken;
    private Instant inviteExpiresAt;
    private String invitedBy;
    private Instant lastLoginAt;

    @Column(name = "is_email_verified", nullable = false)
    private boolean emailVerified;

    @Column(name = "data_processing_consent", nullable = false)
    private boolean dataProcessingConsent;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted;

    @Column(nullable = false)
    private Instant createdAt;
    private Instant updatedAt;

    @Version
    private long version;

    public String fullName() {
        String f = firstName == null ? "" : firstName.trim();
        String l = lastName == null ? "" : lastName.trim();
        return (f + " " + l).trim();
    }

    /** Splits "Anna Kowalska" into first/last name. */
    public void setFullName(String name) {
        String n = name == null ? "" : name.trim();
        int i = n.indexOf(' ');
        this.firstName = i < 0 ? n : n.substring(0, i);
        this.lastName = i < 0 ? "" : n.substring(i + 1).trim();
    }
}
