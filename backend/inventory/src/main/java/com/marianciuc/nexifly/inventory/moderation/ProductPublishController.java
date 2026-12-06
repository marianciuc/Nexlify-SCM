package com.marianciuc.nexifly.inventory.moderation;

import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.moderation.ProductPublishService.PublishInput;
import com.marianciuc.nexifly.inventory.product.ProductService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Publication of a company product on the marketplace. */
@RestController
public class ProductPublishController {

    private final ProductPublishService service;

    public ProductPublishController(ProductPublishService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/inventory/products/{id}/publish")
    @PreAuthorize(Roles.OFFER_WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    public SellerDtos.SubmitNewProductResult publish(@PathVariable String id, @RequestBody PublishInput body) {
        return service.publish(ProductService.id(id), body);
    }
}
