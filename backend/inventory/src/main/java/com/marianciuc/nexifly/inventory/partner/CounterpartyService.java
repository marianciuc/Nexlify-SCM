package com.marianciuc.nexifly.inventory.partner;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.partner.CounterpartyDtos.CounterpartyInput;
import com.marianciuc.nexifly.inventory.partner.CounterpartyDtos.CounterpartyView;

/**
 * The counterparty directory of the caller's company. A leaf package: the platform-company hint is read from the
 * {@code seller_profiles} projection through SQL, nothing else is imported from other packages.
 */
@Service
public class CounterpartyService {

    public enum Kind { CUSTOMER, SUPPLIER }

    private static final int MAX_SIZE = 200;

    private final CounterpartyRepository repository;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public CounterpartyService(CounterpartyRepository repository, NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.repository = repository;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public CounterpartyView create(CounterpartyInput in) {
        Counterparty c = new Counterparty();
        c.setId(UUID.randomUUID());
        c.setCompanyId(Caller.companyId());
        c.setCreatedAt(clock.instant());
        c.setCreatedBy(Caller.actor());
        apply(c, in);
        return view(save(c));
    }

    @Transactional
    public CounterpartyView update(UUID id, CounterpartyInput in) {
        Counterparty c = require(Caller.companyId(), id);
        apply(c, in);
        return view(save(c));
    }

    @Transactional
    public CounterpartyView archive(UUID id) {
        return setStatus(id, Counterparty.ARCHIVED);
    }

    @Transactional
    public CounterpartyView restore(UUID id) {
        return setStatus(id, Counterparty.ACTIVE);
    }

    private CounterpartyView setStatus(UUID id, String status) {
        Counterparty c = require(Caller.companyId(), id);
        if (!status.equals(c.getStatus())) {
            c.setStatus(status);
            stamp(c);
            repository.saveAndFlush(c);
        }
        return view(c);
    }

    @Transactional(readOnly = true)
    public CounterpartyView get(UUID id) {
        return view(require(Caller.companyId(), id));
    }

    /** The company's counterparty with this id (any status); another company's id is 404 as well. */
    @Transactional(readOnly = true)
    public Counterparty require(UUID companyId, UUID id) {
        return repository.findByIdAndCompanyId(id, companyId).orElseThrow(CounterpartyService::notFound);
    }

    /** As {@link #require}, taking the row {@code FOR UPDATE} so that writers of its dependent rows queue up. */
    @Transactional
    public Counterparty requireLocked(UUID companyId, UUID id) {
        List<UUID> locked = jdbc.queryForList(
                "SELECT id FROM counterparties WHERE id = :id AND company_id = :company FOR UPDATE",
                new MapSqlParameterSource("id", id).addValue("company", companyId), UUID.class);
        if (locked.isEmpty()) {
            throw notFound();
        }
        return require(companyId, id);
    }

    /** As {@link #require}, but the counterparty must be ACTIVE and play the role {@code kind}. */
    @Transactional(readOnly = true)
    public Counterparty requireActive(UUID companyId, UUID id, Kind kind) {
        Counterparty c = require(companyId, id);
        if (Counterparty.ARCHIVED.equals(c.getStatus())) {
            throw new ConflictException("COUNTERPARTY_ARCHIVED", "Counterparty is archived: " + c.getName());
        }
        boolean fits = kind == Kind.CUSTOMER ? c.isCustomer() : c.isSupplier();
        if (!fits) {
            throw new ValidationException("COUNTERPARTY_ROLE_REQUIRED",
                    "Counterparty " + c.getName() + " is not marked as " + kind.name().toLowerCase(Locale.ROOT));
        }
        return c;
    }

    /** {@code status}: ACTIVE (default), ARCHIVED or ALL; {@code kind}: CUSTOMER, SUPPLIER or empty. */
    @Transactional(readOnly = true)
    public Page<CounterpartyView> search(String q, String kind, String status, Pageable pageable) {
        String wantedStatus = status == null || status.isBlank() ? Counterparty.ACTIVE
                : status.trim().toUpperCase(Locale.ROOT);
        if ("ALL".equals(wantedStatus)) {
            wantedStatus = "";
        } else if (!Counterparty.ACTIVE.equals(wantedStatus) && !Counterparty.ARCHIVED.equals(wantedStatus)) {
            throw new BadRequestException("status must be ACTIVE, ARCHIVED or ALL");
        }
        String wantedKind = kind == null ? "" : kind.trim().toUpperCase(Locale.ROOT);
        if (!wantedKind.isEmpty() && !"CUSTOMER".equals(wantedKind) && !"SUPPLIER".equals(wantedKind)) {
            throw new BadRequestException("kind must be CUSTOMER or SUPPLIER");
        }
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        Pageable bounded = org.springframework.data.domain.PageRequest.of(Math.max(0, pageable.getPageNumber()),
                Math.min(MAX_SIZE, Math.max(1, pageable.getPageSize())), pageable.getSort());
        Page<Counterparty> found = repository.search(Caller.companyId(), "%" + needle + "%", wantedStatus,
                wantedKind, bounded);
        List<CounterpartyView> views = views(found.getContent());
        return new org.springframework.data.domain.PageImpl<>(views, bounded, found.getTotalElements());
    }

    // ------------------------------------------------------------------------------------------ internals

    private static NotFoundException notFound() {
        return new NotFoundException("COUNTERPARTY_NOT_FOUND", "Counterparty not found");
    }

    private Counterparty save(Counterparty c) {
        stamp(c);
        try {
            return repository.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            if (isNipDuplicate(e)) {
                throw nipExists(c.getNip());
            }
            throw e;
        }
    }

    /** A unique violation of the NIP index: by the constraint name Hibernate reports, or SQLState 23505 below it. */
    static boolean isNipDuplicate(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && "uq_counterparties_company_nip".equalsIgnoreCase(cve.getConstraintName())) {
                return true;
            }
            if (t instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private void stamp(Counterparty c) {
        c.setUpdatedAt(clock.instant());
        c.setUpdatedBy(Caller.actor());
    }

    private static ConflictException nipExists(String nip) {
        return new ConflictException("COUNTERPARTY_NIP_EXISTS", "A counterparty with NIP " + nip + " already exists");
    }

    private void apply(Counterparty c, CounterpartyInput in) {
        String name = text(in.name(), 255, "name", true);
        boolean customer = Boolean.TRUE.equals(in.isCustomer());
        boolean supplier = Boolean.TRUE.equals(in.isSupplier());
        if (!customer && !supplier) {
            throw new ValidationException("COUNTERPARTY_KIND_REQUIRED",
                    "A counterparty is a customer, a supplier or both",
                    List.of(new FieldViolation("isCustomer", "COUNTERPARTY_KIND_REQUIRED",
                            "Mark the counterparty as customer or supplier")));
        }
        String nip = Nip.normalize(in.nip());
        if (nip != null && !Nip.isValid(nip)) {
            String shown = nip.length() > 32 ? nip.substring(0, 32) + "..." : nip;
            throw new ValidationException("COUNTERPARTY_NIP_INVALID", "NIP check digit or length is invalid: " + shown,
                    List.of(new FieldViolation("nip", "COUNTERPARTY_NIP_INVALID",
                            "NIP must have 10 digits and a valid check digit")));
        }
        if (nip != null && repository.existsByCompanyIdAndNipAndIdNot(c.getCompanyId(), nip, c.getId())) {
            throw nipExists(nip);
        }
        String country = in.country() == null ? "" : in.country().trim();
        if (!country.isEmpty() && !country.matches("\\p{Alpha}{2}") || country.length() > 2) {
            throw invalid("country", "country must be a two-letter code");
        }
        int days = in.paymentTermDays() == null ? 14 : in.paymentTermDays();
        BigDecimal discount = in.discountPct() == null ? BigDecimal.ZERO : in.discountPct();
        if (days < 0 || days > 365) {
            throw invalid("paymentTermDays", "paymentTermDays must be between 0 and 365");
        }
        if (discount.signum() < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw invalid("discountPct", "discountPct must be between 0 and 100");
        }
        c.setName(name);
        c.setShortName(optional(in.shortName(), 64, "shortName"));
        c.setNip(nip);
        c.setRegon(optional(in.regon(), 14, "regon"));
        c.setKrs(optional(in.krs(), 10, "krs"));
        c.setStreet(optional(in.street(), 255, "street"));
        c.setPostalCode(optional(in.postalCode(), 16, "postalCode"));
        c.setCity(optional(in.city(), 128, "city"));
        c.setCountry(country.isEmpty() ? "PL" : country.toUpperCase(Locale.ROOT));
        c.setEmail(optional(in.email(), 255, "email"));
        c.setPhone(optional(in.phone(), 64, "phone"));
        c.setCustomer(customer);
        c.setSupplier(supplier);
        c.setPaymentTermDays(days);
        c.setDiscountPct(discount.setScale(2, RoundingMode.HALF_UP));
        c.setPriceListId(priceList(in.priceListId(), c.getCompanyId()));
        c.setNote(in.note() == null || in.note().isBlank() ? null : in.note().trim());
        c.setPlatformCompanyId(nip == null ? null : platformCompany(nip, c.getCompanyId()));
    }

    /**
     * The price list must be the company's own ({@code trade} owns the table; this leaf package reaches it through SQL
     * and a foreign key backs the check up).
     */
    private UUID priceList(UUID id, UUID company) {
        if (id == null) {
            return null;
        }
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM trade_price_lists WHERE id = :id AND company_id = :company)",
                new MapSqlParameterSource("id", id).addValue("company", company), Boolean.class);
        if (!Boolean.TRUE.equals(exists)) {
            throw new NotFoundException("PRICE_LIST_NOT_FOUND", "Price list not found");
        }
        return id;
    }

    private UUID platformCompany(String nip, UUID own) {
        return jdbc.query("""
                SELECT company_id FROM seller_profiles
                WHERE regexp_replace(nip, '[^0-9]', '', 'g') = :nip AND company_id <> :own
                ORDER BY company_id LIMIT 1""",
                new MapSqlParameterSource("nip", nip).addValue("own", own),
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
    }

    private static ValidationException invalid(String field, String message) {
        return new ValidationException("COUNTERPARTY_INVALID", message,
                List.of(new FieldViolation(field, "COUNTERPARTY_INVALID", message)));
    }

    private static String text(String raw, int max, String field, boolean required) {
        String v = raw == null ? "" : raw.trim();
        if (required && v.isEmpty()) {
            throw new BadRequestException(field + " is required");
        }
        if (v.length() > max) {
            throw new BadRequestException(field + " is longer than " + max + " characters");
        }
        return v;
    }

    private static String optional(String raw, int max, String field) {
        String v = text(raw, max, field, false);
        return v.isEmpty() ? null : v;
    }

    private CounterpartyView view(Counterparty c) {
        return views(List.of(c)).getFirst();
    }

    private List<CounterpartyView> views(List<Counterparty> list) {
        Set<UUID> ids = list.stream().map(Counterparty::getPlatformCompanyId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, String> names = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            jdbc.query("SELECT company_id, name FROM seller_profiles WHERE company_id IN (:ids)",
                    new MapSqlParameterSource("ids", ids), rs -> {
                        names.put(rs.getObject("company_id", UUID.class), rs.getString("name"));
                    });
        }
        return list.stream().map(c -> new CounterpartyView(c.getId().toString(), c.getName(), c.getShortName(),
                c.getNip(), c.getRegon(), c.getKrs(), c.getStreet(), c.getPostalCode(), c.getCity(), c.getCountry(),
                c.getEmail(), c.getPhone(), c.isCustomer(), c.isSupplier(), c.getPaymentTermDays(),
                c.getDiscountPct(), c.getPriceListId(), c.getNote(), c.getStatus(), c.getVatStatus(),
                c.getRegistryCheckedAt(), names.get(c.getPlatformCompanyId()), c.getCreatedAt(),
                c.getUpdatedAt())).toList();
    }

    /** Parses a path id: a malformed one cannot exist, so it is the same 404 as a foreign id. */
    public static UUID id(String raw) {
        try {
            return Ids.uuid(raw);
        } catch (NotFoundException e) {
            throw notFound();
        }
    }
}
