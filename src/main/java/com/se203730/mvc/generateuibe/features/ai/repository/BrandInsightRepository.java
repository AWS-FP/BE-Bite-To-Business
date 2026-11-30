package com.se203730.mvc.generateuibe.features.ai.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Dữ liệu thương hiệu cho trợ lý AI: danh sách thương hiệu, sản phẩm đang bán của một thương hiệu và số liệu
 * từng sản phẩm (danh mục, số đơn 90 ngày, có nằm trong nhóm bán chạy toàn web không, đánh giá).
 */
@Repository
public class BrandInsightRepository {
    /** Số sản phẩm đầu bảng (theo số đơn 90 ngày trên toàn web) được tính là "bán chạy". */
    public static final int BESTSELLER_RANK = 20;

    private final NamedParameterJdbcTemplate jdbc;

    public BrandInsightRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record BrandRow(UUID id, String name) {
    }

    /** Số liệu một sản phẩm đang bán của thương hiệu. rootId/root* là danh mục cha (hoặc chính nó nếu là gốc). */
    public record ProductStats(UUID productId, String nameVi, String nameEn, UUID categoryId, String categoryVi,
            String categoryEn, UUID rootId, String rootVi, String rootEn, long orders, boolean bestseller,
            long reviews, BigDecimal averageRating) {
    }

    public List<BrandRow> brands() {
        return jdbc.query("SELECT id, name FROM public.brands ORDER BY LOWER(name)",
                (rs, row) -> new BrandRow(rs.getObject("id", UUID.class), rs.getString("name")));
    }

    public List<UUID> publishedProductIds(UUID brandId, int limit) {
        return jdbc.query("""
                SELECT id FROM public.products
                WHERE brand_id = :brandId AND status = 'PUBLISHED'
                ORDER BY LOWER(name_vi), id
                LIMIT :limit
                """, new MapSqlParameterSource().addValue("brandId", brandId).addValue("limit", limit),
                (rs, row) -> rs.getObject("id", UUID.class));
    }

    public List<ProductStats> productStats(UUID brandId) {
        return jdbc.query("""
                WITH sales AS (
                    SELECT oi.product_id, COUNT(DISTINCT oi.order_id) AS orders
                    FROM public.order_items oi
                    JOIN public.orders o ON o.id = oi.order_id
                    WHERE o.status IN ('PROCESSING', 'COMPLETED')
                      AND o.confirmed_at >= NOW() - INTERVAL '90 days'
                    GROUP BY oi.product_id
                ), ranked AS (
                    SELECT product_id, orders, RANK() OVER (ORDER BY orders DESC) AS position FROM sales
                ), rated AS (
                    SELECT product_id, COUNT(*) AS reviews, AVG(rating) AS average_rating
                    FROM public.product_reviews WHERE deleted_at IS NULL
                    GROUP BY product_id
                )
                SELECT p.id, p.name_vi, p.name_en,
                    c.id AS category_id, c.name_vi AS category_vi, c.name_en AS category_en,
                    COALESCE(root.id, c.id) AS root_id, COALESCE(root.name_vi, c.name_vi) AS root_vi,
                    COALESCE(root.name_en, c.name_en) AS root_en,
                    COALESCE(r.orders, 0) AS orders, COALESCE(r.position <= :rank, FALSE) AS bestseller,
                    COALESCE(rv.reviews, 0) AS reviews, rv.average_rating
                FROM public.products p
                JOIN public.categories c ON c.id = p.category_id
                LEFT JOIN public.categories root ON root.id = c.parent_id
                LEFT JOIN ranked r ON r.product_id = p.id
                LEFT JOIN rated rv ON rv.product_id = p.id
                WHERE p.brand_id = :brandId AND p.status = 'PUBLISHED'
                """, new MapSqlParameterSource().addValue("brandId", brandId).addValue("rank", BESTSELLER_RANK),
                (rs, row) -> new ProductStats(rs.getObject("id", UUID.class), rs.getString("name_vi"),
                        rs.getString("name_en"), rs.getObject("category_id", UUID.class), rs.getString("category_vi"),
                        rs.getString("category_en"), rs.getObject("root_id", UUID.class), rs.getString("root_vi"),
                        rs.getString("root_en"), rs.getLong("orders"), rs.getBoolean("bestseller"),
                        rs.getLong("reviews"), rs.getBigDecimal("average_rating")));
    }
}
