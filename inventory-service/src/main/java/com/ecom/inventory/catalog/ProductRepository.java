package com.ecom.inventory.catalog;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, Long> {

    Optional<Product> findBySku(String sku);

    boolean existsBySku(String sku);

    boolean existsByCategory(Category category);

    /** Up to 20 active products whose SKU starts with the given text (for completions while typing a SKU). */
    List<Product> findTop20BySkuStartingWithAndActiveTrueOrderBySkuAsc(String prefix);

    /** Active products of one category, with their specifications (for the alternatives search). */
    @Query("select distinct p from Product p left join fetch p.specifications where p.active = true "
            + "and p.category.id = :categoryId")
    List<Product> findActiveInCategory(@Param("categoryId") Long categoryId);

    /**
     * Products, optionally filtered by category code, by a case-insensitive name fragment and by a price range
     * (inclusive; null means no limit). Only active ones unless {@code includeInactive} is true.
     * The count query is written out because a "join fetch" cannot be used to count rows.
     */
    @Query(value = """
            select p from Product p join fetch p.category c
            where (:includeInactive = true or p.active = true)
              and (:categoryCode is null or c.code = :categoryCode)
              and (:text is null or lower(p.name) like lower(concat('%', :text, '%')))
              and (:minPrice is null or p.price >= :minPrice)
              and (:maxPrice is null or p.price <= :maxPrice)
            """,
            countQuery = """
            select count(p) from Product p join p.category c
            where (:includeInactive = true or p.active = true)
              and (:categoryCode is null or c.code = :categoryCode)
              and (:text is null or lower(p.name) like lower(concat('%', :text, '%')))
              and (:minPrice is null or p.price >= :minPrice)
              and (:maxPrice is null or p.price <= :maxPrice)
            """)
    Page<Product> search(@Param("categoryCode") String categoryCode, @Param("text") String text,
            @Param("minPrice") BigDecimal minPrice, @Param("maxPrice") BigDecimal maxPrice,
            @Param("includeInactive") boolean includeInactive, Pageable pageable);
}
