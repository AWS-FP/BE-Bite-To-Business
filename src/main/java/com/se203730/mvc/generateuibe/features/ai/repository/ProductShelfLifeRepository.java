package com.se203730.mvc.generateuibe.features.ai.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Hạn sử dụng của sản phẩm (N ngày/tháng/năm kể từ ngày sản xuất) và các lô còn trong kho.
 * Kho không theo dõi xuất theo lô, nên lô còn lại được suy theo nhập trước xuất trước: hàng tồn
 * hiện tại là phần mới nhất của các lần nhập, cộng dồn từ lần nhập gần nhất trở về trước.
 */
@Repository
public class ProductShelfLifeRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public ProductShelfLifeRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** value/unit có thể null với sản phẩm cũ chỉ có dòng chữ "Hạn sử dụng: …" trong nội dung bảo quản. */
    public record ShelfLife(UUID productId, Integer value, String unit, String storageVi) {
    }

    /** Một lô còn trong kho; manufacturedOn null nếu lần nhập đó không ghi ngày sản xuất. */
    public record Lot(UUID productId, LocalDate manufacturedOn, BigDecimal quantity) {
    }

    public List<ShelfLife> shelfLives(Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT product_id, shelf_life_value, shelf_life_unit, kitchen_storage_content_vi
                FROM public.product_details WHERE product_id IN (:ids)
                """, new MapSqlParameterSource("ids", productIds),
                (rs, row) -> new ShelfLife(rs.getObject("product_id", UUID.class),
                        rs.getObject("shelf_life_value", Integer.class), rs.getString("shelf_life_unit"),
                        rs.getString("kitchen_storage_content_vi")));
    }

    public List<Lot> lotsOnHand(Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                WITH receipts AS (
                    SELECT m.product_id, m.manufactured_on, m.quantity, m.created_at, i.on_hand_quantity,
                        SUM(m.quantity) OVER (PARTITION BY m.product_id ORDER BY m.created_at DESC, m.id DESC)
                            AS newer_total
                    FROM public.inventory_movements m
                    JOIN public.inventory i ON i.product_id = m.product_id
                    WHERE m.movement_type = 'RECEIVE' AND m.product_id IN (:ids) AND i.on_hand_quantity > 0
                )
                SELECT product_id, manufactured_on,
                    LEAST(quantity, on_hand_quantity - (newer_total - quantity)) AS quantity
                FROM receipts
                WHERE newer_total - quantity < on_hand_quantity
                ORDER BY product_id, created_at
                """, new MapSqlParameterSource("ids", productIds),
                (rs, row) -> new Lot(rs.getObject("product_id", UUID.class),
                        rs.getObject("manufactured_on", LocalDate.class), rs.getBigDecimal("quantity")));
    }
}
