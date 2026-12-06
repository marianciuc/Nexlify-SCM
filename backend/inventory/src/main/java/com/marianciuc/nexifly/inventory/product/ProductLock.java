package com.marianciuc.nexifly.inventory.product;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import jakarta.persistence.EntityManager;

/**
 * Receipt-side guard of the product row: stock of a product is created only while the row is held {@code FOR SHARE};
 * {@link ProductService#archive} holds it {@code FOR UPDATE}, so archiving and receiving cannot interleave.
 * A static helper over the caller's {@link EntityManager}, so the stock paths take the lock in their own transaction.
 */
public final class ProductLock {

    private ProductLock() {
    }

    /** Locks the product of the company for sharing; a missing, foreign or ARCHIVED one is {@code PRODUCT_NOT_FOUND}. */
    @SuppressWarnings("unchecked")
    public static void forReceipt(EntityManager em, UUID companyId, UUID productId) {
        List<String> status = em.createNativeQuery(
                        "SELECT status FROM products WHERE id = :id AND company_id = :company FOR SHARE")
                .setParameter("id", productId).setParameter("company", companyId).getResultList();
        if (status.isEmpty() || Product.ARCHIVED.equals(status.getFirst())) {
            throw new NotFoundException("PRODUCT_NOT_FOUND", "Product not found");
        }
    }
}
