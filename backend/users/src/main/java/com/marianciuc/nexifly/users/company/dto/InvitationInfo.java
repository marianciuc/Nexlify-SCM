package com.marianciuc.nexifly.users.company.dto;

/** {@code account/types.ts:InvitationInfo}. */
public record InvitationInfo(String token, String name, String email, String invitedBy, String companyName,
                             boolean expired) {
}
