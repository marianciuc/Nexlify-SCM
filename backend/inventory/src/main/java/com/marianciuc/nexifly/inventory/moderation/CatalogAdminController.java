package com.marianciuc.nexifly.inventory.moderation;

import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.inventory.common.Roles;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Platform catalog admin: categories, attribute schema, duplicates, master products (SCR-703…707; map §3.3). */
@RestController
@RequestMapping("/api/v1/catalog")
public class CatalogAdminController {

    private final CatalogAdminService admin;
    private final DuplicateService duplicates;

    public CatalogAdminController(CatalogAdminService admin, DuplicateService duplicates) {
        this.admin = admin;
        this.duplicates = duplicates;
    }

    // ------------------------------------------------------------------ categories & attributes

    /** Leaf categories (sellers pick one in the wizard, moderators on approve). */
    @GetMapping("/categories/leaves")
    @PreAuthorize(Roles.CATALOG_READ)
    public List<ModerationDtos.CatalogCategoryOption> leaves() {
        return admin.leaves();
    }

    @GetMapping("/categories")
    @PreAuthorize(Roles.MODERATION_READ)
    public List<ModerationDtos.CatalogAdminCategory> categories() {
        return admin.categories();
    }

    @GetMapping("/categories/attribute-counts")
    @PreAuthorize(Roles.MODERATION_READ)
    public Map<String, Long> attributeCounts() {
        return admin.attributeCounts();
    }

    @GetMapping("/categories/{categoryId}/attributes")
    @PreAuthorize(Roles.CATALOG_READ)
    public List<ModerationDtos.CategoryAttributeView> attributes(@PathVariable String categoryId) {
        return admin.attributes(categoryId);
    }

    @PostMapping("/categories/{categoryId}/attributes")
    @PreAuthorize(Roles.MODERATION_WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    public ModerationDtos.CategoryAttributeView createAttribute(@PathVariable String categoryId,
                                                                @RequestBody ModerationDtos.SaveCategoryAttributeRequest body) {
        return admin.createAttribute(categoryId, body);
    }

    @PutMapping("/categories/{categoryId}/attributes/{attributeId}")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.CategoryAttributeView updateAttribute(@PathVariable String categoryId,
                                                                @PathVariable String attributeId,
                                                                @RequestBody ModerationDtos.SaveCategoryAttributeRequest body) {
        return admin.updateAttribute(categoryId, attributeId, body);
    }

    // ------------------------------------------------------------------ duplicates

    @GetMapping("/duplicates")
    @PreAuthorize(Roles.MODERATION_READ)
    public List<ModerationDtos.DuplicatePairView> duplicatePairs() {
        return duplicates.list();
    }

    @GetMapping("/duplicates/{pairId}")
    @PreAuthorize(Roles.MODERATION_READ)
    public ModerationDtos.DuplicatePairView duplicatePair(@PathVariable String pairId) {
        return duplicates.get(pairId);
    }

    @PostMapping("/duplicates/{pairId}/merge")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.DuplicatePairView merge(@PathVariable String pairId,
                                                  @RequestBody(required = false) ModerationDtos.MergeRequest body) {
        return duplicates.merge(pairId, body);
    }

    @PostMapping("/duplicates/{pairId}/dismiss")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.DuplicatePairView dismiss(@PathVariable String pairId) {
        return duplicates.dismiss(pairId);
    }

    // ------------------------------------------------------------------ master products (admin)

    /** {@code ?scope=admin} (the only scope the UI sends). */
    @GetMapping("/products")
    @PreAuthorize(Roles.MODERATION_READ)
    public List<ModerationDtos.MasterProductAdmin> products(@RequestParam(required = false) String scope) {
        return admin.products();
    }

    @GetMapping("/products/{productId}")
    @PreAuthorize(Roles.MODERATION_READ)
    public ModerationDtos.MasterProductAdmin product(@PathVariable String productId) {
        return admin.product(productId);
    }

    @PatchMapping("/products/{productId}")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.MasterProductAdmin update(@PathVariable String productId,
                                                    @RequestBody ModerationDtos.UpdateMasterProductRequest body) {
        return admin.update(productId, body);
    }

    @PostMapping("/products/{productId}/discontinue")
    @PreAuthorize(Roles.MODERATION_WRITE)
    public ModerationDtos.MasterProductAdmin discontinue(@PathVariable String productId) {
        return admin.discontinue(productId);
    }
}
