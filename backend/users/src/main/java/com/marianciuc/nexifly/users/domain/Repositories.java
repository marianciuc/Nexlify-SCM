package com.marianciuc.nexifly.users.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data repositories of the users schema. */
public final class Repositories {

    private Repositories() {
    }

    public interface CompanyRepository extends JpaRepository<Company, UUID> {
        boolean existsByNip(String nip);

        Optional<Company> findByNip(String nip);

        List<Company> findAllByDeletedFalseOrderByNameAsc();
    }

    public interface AppUserRepository extends JpaRepository<AppUser, UUID> {
        Optional<AppUser> findByEmailIgnoreCase(String email);

        boolean existsByEmailIgnoreCase(String email);

        Optional<AppUser> findByInviteToken(String token);

        List<AppUser> findAllByCompanyIdOrderByCreatedAtAsc(UUID companyId);

        Optional<AppUser> findByIdAndCompanyId(UUID id, UUID companyId);

        /** Seats taken under a plan: users in the given statuses (ACTIVE and INVITED). */
        long countByCompanyIdAndStatusIn(UUID companyId, Collection<String> statuses);
    }

    public interface CompanyLocationRepository extends JpaRepository<CompanyLocation, UUID> {
        List<CompanyLocation> findAllByCompanyIdOrderByCreatedAtAsc(UUID companyId);

        Optional<CompanyLocation> findByIdAndCompanyId(UUID id, UUID companyId);
    }

    public interface VerificationCaseRepository extends JpaRepository<VerificationCase, UUID> {
        List<VerificationCase> findAllByOrderBySubmittedAtDesc();

        Optional<VerificationCase> findFirstByCompanyIdOrderBySubmittedAtDesc(UUID companyId);

        List<VerificationCase> findAllByStatusIn(Collection<VerificationCase.Status> statuses);

        List<VerificationCase> findTop50ByChecksStatusAndChecksRequestedAtBeforeOrderByChecksRequestedAtAsc(
                String checksStatus, java.time.Instant before);

        Optional<VerificationCase> findFirstByCompanyIdAndRegistryRecordJsonIsNotNullOrderBySubmittedAtDesc(UUID companyId);
    }

    public interface KybMonitoringCheckRepository extends JpaRepository<KybMonitoringCheck, UUID> {
        List<KybMonitoringCheck> findTop50ByCompletedAtIsNullAndRequestedAtBeforeOrderByRequestedAtAsc(
                java.time.Instant before);
    }

    public interface CompanyDocumentRepository extends JpaRepository<CompanyDocument, UUID> {
        List<CompanyDocument> findAllByCompanyId(UUID companyId);

        Optional<CompanyDocument> findByCompanyIdAndType(UUID companyId, String type);
    }

    public interface KybEventRepository extends JpaRepository<KybEvent, UUID> {
        List<KybEvent> findAllByCompanyIdOrderByAtDesc(UUID companyId);
    }

    public interface AuditEntryRepository extends JpaRepository<AuditEntry, UUID> {
        List<AuditEntry> findTop500ByOrderByAtDesc();
    }
}
