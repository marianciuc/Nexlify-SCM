package com.marianciuc.nexifly.inventory.moderation;

import java.util.List;

import com.marianciuc.nexifly.inventory.common.Roles;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Moderation queue (SCR-701, DLG-701/702/703; map §3.3). Admin shape = {@code platform/types.ts:ProductProposal}. */
@RestController
@RequestMapping("/api/v1/catalog/proposals")
public class ModerationController {

    private final ModerationService moderation;

    public ModerationController(ModerationService moderation) {
        this.moderation = moderation;
    }

    @GetMapping
    @PreAuthorize(Roles.MODERATION_READ)
    public List<ModerationDtos.AdminProposal> queue() {
        return moderation.queue();
    }

    @GetMapping("/stats")
    @PreAuthorize(Roles.MODERATION_READ)
    public ModerationDtos.ModerationStats stats() {
        return moderation.stats();
    }

    @GetMapping("/{proposalId}")
    @PreAuthorize(Roles.MODERATION_READ)
    public ModerationDtos.AdminProposal get(@PathVariable String proposalId) {
        return moderation.get(proposalId);
    }

    @PostMapping("/{proposalId}/approve")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.AdminProposal approve(@PathVariable String proposalId,
                                                @RequestBody(required = false) ModerationDtos.ApproveRequest body) {
        return moderation.approve(proposalId, body);
    }

    @PostMapping("/{proposalId}/link")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.AdminProposal link(@PathVariable String proposalId,
                                             @RequestBody ModerationDtos.LinkRequest body) {
        return moderation.link(proposalId, body);
    }

    @PostMapping("/{proposalId}/reject")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.AdminProposal reject(@PathVariable String proposalId,
                                               @RequestBody ModerationDtos.RejectRequest body) {
        return moderation.reject(proposalId, body);
    }
}
