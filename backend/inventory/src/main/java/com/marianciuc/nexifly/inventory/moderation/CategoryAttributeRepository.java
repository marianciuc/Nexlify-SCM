package com.marianciuc.nexifly.inventory.moderation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CategoryAttributeRepository extends JpaRepository<CategoryAttribute, UUID> {

    List<CategoryAttribute> findByCategoryIdOrderBySortOrderAscCreatedAtAsc(String categoryId);
}
