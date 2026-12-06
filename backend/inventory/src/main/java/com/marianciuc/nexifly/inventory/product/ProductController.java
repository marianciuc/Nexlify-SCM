package com.marianciuc.nexifly.inventory.product;

import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.product.ProductDtos.ProductInput;
import com.marianciuc.nexifly.inventory.product.ProductDtos.ProductView;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Company products: the warehouse's own item cards (WS-1). */
@RestController
@RequestMapping("/api/v1/inventory/products")
public class ProductController {

    private static final int MAX_SIZE = 200;

    private final ProductService service;

    public ProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Roles.PRODUCT_READ)
    public PageResponse<ProductView> list(@RequestParam(required = false) String q,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        PageRequest paging = PageRequest.of(Math.max(0, page), Math.min(MAX_SIZE, Math.max(1, size)),
                Sort.by("name").and(Sort.by("id")));
        Page<Product> found = service.search(Caller.companyId(), q, status, paging);
        return new PageResponse<>(service.views(found.getContent()), found.getNumber(), found.getSize(),
                found.getTotalElements(), found.getTotalPages());
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.PRODUCT_READ)
    public ProductView get(@PathVariable String id) {
        return service.view(ProductService.id(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.PRODUCT_CREATE)
    public ProductView create(@RequestBody ProductInput input) {
        return service.view(service.create(input).getId());
    }

    @PutMapping("/{id}")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public ProductView update(@PathVariable String id, @RequestBody ProductInput input) {
        return service.view(service.update(ProductService.id(id), input).getId());
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public ProductView archive(@PathVariable String id) {
        java.util.UUID uuid = ProductService.id(id);
        service.archive(uuid);
        return service.view(uuid);
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public ProductView restore(@PathVariable String id) {
        java.util.UUID uuid = ProductService.id(id);
        service.restore(uuid);
        return service.view(uuid);
    }
}
