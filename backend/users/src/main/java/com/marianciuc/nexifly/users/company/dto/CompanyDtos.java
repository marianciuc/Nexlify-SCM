package com.marianciuc.nexifly.users.company.dto;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Company-workspace wire types ({@code account/types.ts}, {@code company/types.ts}, {@code orders/*-types.ts}). */
public final class CompanyDtos {

    private CompanyDtos() {
    }

    /** {@code account/types.ts:CompanyStatus}. */
    public record CompanyStatus(UUID companyId, String name, String status, Instant reverificationDueAt) {
    }

    /** {@code account/types.ts:TaxIdLookup}. */
    public record TaxIdLookup(String nip, String name, String address, String krs, boolean vatActive) {
    }

    /** Body of {@code POST /companies/register} (snake_case {@code tax_id}, map §2 / §14.14). */
    public record RegisterCompanyRequest(@NotBlank @Size(max = 255) String name,
                                         @JsonProperty("tax_id") @NotBlank String taxId,
                                         @NotBlank @Email String email,
                                         @Valid @NotNull Address address,
                                         @Valid @NotNull Admin admin,
                                         Set<String> capabilities) {
        public record Address(@NotBlank String street) {
        }

        public record Admin(@NotBlank String name, String phone) {
        }
    }

    /** {@code account/types.ts:RegisterCompanyResult}. */
    public record RegisterCompanyResult(UUID companyId, String email) {
    }

    public record BankAccount(String iban, String bankName, String whitelist) {
    }

    /** {@code company/types.ts:CompanyProfile}. */
    public record CompanyProfile(UUID id, String name, String nip, String regon, String krs, String legalForm,
                                 String address, String invoiceEmail, int paymentTermDays, boolean ksef,
                                 List<String> capabilities, BankAccount bank) {
    }

    /** {@code company/types.ts:UpdateCompanyProfileInput}. */
    public record UpdateCompanyProfile(@NotBlank @Size(max = 255) String name, String regon, String krs, String legalForm,
                                       @NotBlank String address, @NotBlank @Email String invoiceEmail,
                                       @NotNull @Min(0) @Max(120) Integer paymentTermDays, boolean ksef) {
    }

    /** {@code company/types.ts:ChangeBankAccountInput}. */
    public record ChangeBankAccount(@NotBlank String iban, @NotBlank String bankName) {
    }

    /** {@code company/types.ts:Employee}. */
    public record Employee(UUID id, String name, String email, List<String> roles, String status, String form,
                           Long inviteExpiresInHours, String warehouseId, int activeSessions, int openCarts) {
    }

    /** A member of the caller's company as other services show it: id and display name only. */
    public record DirectoryEntry(UUID id, String name) {
    }

    /** {@code company/types.ts:InviteEmployeeInput}. */
    public record InviteEmployee(@NotBlank @Email String email, @NotBlank String name, @NotEmpty Set<String> roles,
                                 String warehouseId) {
    }

    public record UpdateRoles(@NotEmpty Set<String> roles) {
    }

    public record Geo(double lat, double lng) {
    }

    /**
     * Superset of {@code company/types.ts:CompanyAddress} and {@code orders/purchase-types.ts:DeliveryLocation}
     * (same path, two consumers — map §14.1).
     */
    public record CompanyAddress(UUID id, String name, String street, String postalCode, String city, String contact,
                                 String window, String kind, boolean liftRequired, Geo geo, String address,
                                 boolean hasGeo) {
    }

    /** {@code company/types.ts:SaveAddressInput}. */
    public record SaveAddress(String id, @NotBlank String name, @NotBlank String street, @NotBlank String postalCode,
                              @NotBlank String city, String contact, String window, boolean liftRequired, Geo geo) {
    }

}
