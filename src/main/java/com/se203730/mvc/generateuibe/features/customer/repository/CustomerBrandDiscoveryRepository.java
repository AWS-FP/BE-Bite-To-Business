package com.se203730.mvc.generateuibe.features.customer.repository;

import com.se203730.mvc.generateuibe.features.ecommerce.entity.Brand;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.UUID;

/** Read-only storefront discovery queries. No changes to the Ecommerce catalog module. */
public interface CustomerBrandDiscoveryRepository extends Repository<Brand, UUID> {

    // Only expose public catalog labels, never raw search text.
    @Query(value = """
            with terms as (
                select c.name_vi as label from public.categories c
                where c.is_active and exists (select 1 from public.products p where p.category_id=c.id and p.is_active)
                union
                select c.name_en from public.categories c
                where c.is_active and exists (select 1 from public.products p where p.category_id=c.id and p.is_active)
                union
                select b.name from public.brands b
                where exists (select 1 from public.products p where p.brand_id=b.id and p.is_active)
            )
            select min(t.label) from terms t join public.user_search_history h
                on lower(t.label)=lower(trim(h.keyword))
            where h.searched_at >= current_timestamp - interval '30 days'
            group by lower(t.label) having count(distinct h.user_id) >= 3
            order by count(distinct h.user_id) desc, lower(t.label) limit 8
            """, nativeQuery = true)
    List<String> popularCatalogTerms();

    @Query("""
        select p.brandId, p.categoryId, count(p.id)
        from Product p
        where p.status = 'PUBLISHED' and p.brandId is not null
        group by p.brandId, p.categoryId
        """)
    List<Object[]> findPublishedCountsByBrandAndCategory();

    @Query(value = """
        select b.*
        from public.brands b
        join (
            select p.brand_id, count(distinct p.category_id) as shared_categories
            from public.products p
            where p.status = 'PUBLISHED'
              and p.brand_id is not null
              and p.brand_id <> :brandId
              and p.category_id in (
                  select distinct source.category_id
                  from public.products source
                  where source.brand_id = :brandId and source.status = 'PUBLISHED'
              )
            group by p.brand_id
        ) shared on shared.brand_id = b.id
        order by shared.shared_categories desc, lower(b.name) asc, b.id asc
        """, nativeQuery = true)
    List<Brand> findRelatedPublishedBrands(@Param("brandId") UUID brandId, Pageable pageable);
}
