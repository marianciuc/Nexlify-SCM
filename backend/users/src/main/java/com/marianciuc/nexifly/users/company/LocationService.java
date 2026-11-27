package com.marianciuc.nexifly.users.company;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.CompanyAddress;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.Geo;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.SaveAddress;
import com.marianciuc.nexifly.users.domain.CompanyLocation;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyLocationRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.support.AuditLog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Delivery addresses of the own company (SCR-805, checkout SCR-105.01). Foreign ids → 404. */
@Service
public class LocationService {

    private final CompanyLocationRepository locations;
    private final CompanyRepository companies;
    private final AuditLog audit;
    private final Clock clock;

    public LocationService(CompanyLocationRepository locations, CompanyRepository companies, AuditLog audit,
                           Clock clock) {
        this.companies = companies;
        this.locations = locations;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<CompanyAddress> list(UUID companyId) {
        return locations.findAllByCompanyIdOrderByCreatedAtAsc(companyId).stream().map(LocationService::toDto).toList();
    }

    @Transactional
    public CompanyAddress create(UUID companyId, SaveAddress req) {
        validate(req);
        CompanyLocation l = new CompanyLocation();
        l.setId(UUID.randomUUID());
        l.setCompanyId(companyId);
        l.setCreatedAt(clock.instant());
        l.setDefaultAddress(locations.findAllByCompanyIdOrderByCreatedAtAsc(companyId).isEmpty());
        apply(l, req);
        locations.save(l);
        audit.record("company.location.create", l.getName());
        return toDto(l);
    }

    @Transactional
    public CompanyAddress update(UUID companyId, UUID id, SaveAddress req) {
        validate(req);
        CompanyLocation l = owned(companyId, id);
        apply(l, req);
        l.setUpdatedAt(clock.instant());
        audit.record("company.location.update", l.getName());
        return toDto(l);
    }

    /**
     * Service-to-service upsert (integration LOCATION import): {@code id} set → update that location of the company
     * (404 {@code LOCATION_NOT_FOUND} when it is unknown or belongs to another company), else create.
     */
    @Transactional
    public CompanyAddress upsert(UUID companyId, SaveAddress req) {
        if (!companies.existsById(companyId)) {
            throw new NotFoundException("COMPANY_NOT_FOUND", "Company not found");
        }
        if (req.id() == null || req.id().isBlank()) {
            return create(companyId, req);
        }
        UUID id;
        try {
            id = UUID.fromString(req.id().trim());
        } catch (IllegalArgumentException e) {
            throw new NotFoundException("LOCATION_NOT_FOUND", "Address not found");
        }
        return update(companyId, id, req);
    }

    @Transactional
    public CompanyAddress makeDefault(UUID companyId, UUID id) {
        CompanyLocation target = owned(companyId, id);
        Instant now = clock.instant();
        for (CompanyLocation l : locations.findAllByCompanyIdOrderByCreatedAtAsc(companyId)) {
            boolean isTarget = l.getId().equals(target.getId());
            if (l.isDefaultAddress() != isTarget) {
                l.setDefaultAddress(isTarget);
                l.setUpdatedAt(now);
            }
        }
        audit.record("company.location.default", target.getName());
        return toDto(target);
    }

    private CompanyLocation owned(UUID companyId, UUID id) {
        return locations.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new NotFoundException("LOCATION_NOT_FOUND", "Address not found"));
    }

    private static void validate(SaveAddress req) {
        if (!req.postalCode().trim().matches("\\d{2}-\\d{3}")) {
            throw new ValidationException("POSTAL_CODE_INVALID", "Postal code must be NN-NNN",
                    List.of(new FieldViolation("postalCode", "POSTAL_CODE_INVALID", "NN-NNN")));
        }
    }

    private static void apply(CompanyLocation l, SaveAddress req) {
        l.setName(req.name().trim());
        l.setStreet(req.street().trim());
        l.setPostalCode(req.postalCode().trim());
        l.setCity(req.city().trim());
        l.setContact(req.contact());
        l.setReceivingWindow(req.window());
        l.setLiftRequired(req.liftRequired());
        l.setLatitude(req.geo() == null ? null : req.geo().lat());
        l.setLongitude(req.geo() == null ? null : req.geo().lng());
    }

    static CompanyAddress toDto(CompanyLocation l) {
        Geo geo = l.getLatitude() == null || l.getLongitude() == null ? null : new Geo(l.getLatitude(), l.getLongitude());
        return new CompanyAddress(l.getId(), l.getName(), l.getStreet(), l.getPostalCode(), l.getCity(),
                l.getContact() == null ? "" : l.getContact(), l.getReceivingWindow() == null ? "" : l.getReceivingWindow(),
                l.isDefaultAddress() ? "DEFAULT" : "DELIVERY", l.isLiftRequired(), geo,
                l.getStreet() + ", " + l.getPostalCode() + " " + l.getCity(), geo != null);
    }
}
