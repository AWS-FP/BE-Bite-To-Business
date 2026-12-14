package com.se203730.mvc.generateuibe.features.customer.repository;

import com.se203730.mvc.generateuibe.features.customer.dto.response.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class CustomerOrderQueryRepository {
    private final JdbcTemplate jdbc;

    private static final String SELECT_SUMMARY = """
            SELECT o.id, o.order_number, o.status, o.items_subtotal, o.vat_amount,
                   o.shipping_fee, o.total_amount, o.confirmed_at, o.completed_at,
                   o.cancelled_at, o.created_at,
                   COALESCE(
                       (SELECT 'SUCCESS' FROM public.payments pay
                        WHERE pay.order_id = o.id AND pay.status='SUCCESS' LIMIT 1),
                       (SELECT pay.status FROM public.payments pay WHERE pay.order_id = o.id
                        ORDER BY pay.created_at DESC, pay.id DESC LIMIT 1),
                       'NOT_STARTED') AS payment_status
            FROM public.orders o
            """;

    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }

    private CustomerOrderSummaryResponse mapSummary(ResultSet rs) throws SQLException {
        return new CustomerOrderSummaryResponse(
                rs.getObject("id", UUID.class), rs.getString("order_number"), rs.getString("status"),
                rs.getString("payment_status"), rs.getBigDecimal("items_subtotal"),
                rs.getBigDecimal("vat_amount"), rs.getBigDecimal("shipping_fee"),
                rs.getBigDecimal("total_amount"), instant(rs.getTimestamp("confirmed_at")),
                instant(rs.getTimestamp("completed_at")), instant(rs.getTimestamp("cancelled_at")),
                instant(rs.getTimestamp("created_at")));
    }

    /** SQL condition per order group; fixed strings only, never built from request input. */
    private static String statusCondition(String group) {
        return switch (group) {
            // Đang xử lý: chờ thanh toán, hoặc đã thanh toán nhưng còn package chưa giao.
            case "ACTIVE" -> " AND (o.status IN ('CONFIRMED', 'PROCESSING') OR (o.status = 'COMPLETED' AND EXISTS (SELECT 1 FROM public.order_packages p WHERE p.order_id = o.id AND p.cancelled_at IS NULL AND NOT EXISTS (SELECT 1 FROM public.delivery_package_claims c WHERE c.package_id = p.id AND c.delivered_at IS NOT NULL))))";
            case "FINISHED" -> " AND (o.status = 'CANCELLED' OR (o.status = 'COMPLETED' AND NOT EXISTS (SELECT 1 FROM public.order_packages p WHERE p.order_id = o.id AND p.cancelled_at IS NULL AND NOT EXISTS (SELECT 1 FROM public.delivery_package_claims c WHERE c.package_id = p.id AND c.delivered_at IS NOT NULL))))";
            default -> "";
        };
    }

    public long countForCustomer(UUID customerId, String group) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM public.orders o WHERE o.customer_id = ?" + statusCondition(group),
                Long.class, customerId);
        return count == null ? 0 : count;
    }

    public List<CustomerOrderSummaryResponse> listForCustomer(UUID customerId, String group, int size, long offset) {
        return jdbc.query(SELECT_SUMMARY + " WHERE o.customer_id = ?" + statusCondition(group)
                + " ORDER BY o.created_at DESC, o.id DESC LIMIT ? OFFSET ?",
                (rs, row) -> mapSummary(rs), customerId, size, offset);
    }

    public Optional<CustomerOrderSummaryResponse> findOwned(UUID customerId, UUID orderId) {
        List<CustomerOrderSummaryResponse> rows = jdbc.query(SELECT_SUMMARY + """
                WHERE o.customer_id = ? AND o.id = ?
                """, (rs, row) -> mapSummary(rs), customerId, orderId);
        return rows.stream().findFirst();
    }

    public List<CustomerOrderItemResponse> items(UUID customerId, UUID orderId) {
        return jdbc.query("""
                SELECT oi.id, oi.product_id, oi.sku, oi.name_vi, oi.name_en,
                       oi.unit_code, oi.quantity, oi.sale_unit_price, oi.vat_rate,
                       oi.vat_amount, oi.line_total
                FROM public.order_items oi JOIN public.orders o ON o.id = oi.order_id
                WHERE o.id = ? AND o.customer_id = ? ORDER BY oi.created_at, oi.id
                """, (rs, row) -> new CustomerOrderItemResponse(
                rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
                rs.getString("sku"), rs.getString("name_vi"), rs.getString("name_en"),
                rs.getString("unit_code"), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("sale_unit_price"), rs.getBigDecimal("vat_rate"),
                rs.getBigDecimal("vat_amount"), rs.getBigDecimal("line_total")), orderId, customerId);
    }

    public List<CustomerOrderPackageResponse> packages(UUID customerId, UUID orderId) {
        return jdbc.query("""
                SELECT op.id, op.package_number, op.package_name, op.delivery_date,
                       op.delivery_address, op.recipient_name, op.recipient_phone,
                       op.cancelled_at, c.package_id AS claimed_package, c.delivered_at,
                       r.status AS return_status, r.kind AS return_kind, r.refund_amount AS overdue_refund,
                       r.recipient_account IS NULL AS refund_account_missing, r.refunded_at,
                       op.merchandise_amount - op.product_coupon_discount_amount + op.vat_amount AS package_amount,
                       (c.delivered_at IS NOT NULL AND op.cancelled_at IS NULL
                        AND (r.id IS NULL OR r.status = 'REJECTED')
                        AND NOW() < c.delivered_at + INTERVAL '24 hours') AS returnable
                FROM public.order_packages op JOIN public.orders o ON o.id = op.order_id
                LEFT JOIN public.delivery_package_claims c ON c.package_id = op.id
                LEFT JOIN LATERAL (
                    SELECT id, status, kind, refund_amount, recipient_account, refunded_at FROM public.package_returns
                    WHERE order_package_id = op.id
                    ORDER BY CASE WHEN status IN ('REQUESTED', 'ACCEPTED') THEN 0 ELSE 1 END,
                             created_at DESC, id DESC LIMIT 1
                ) r ON TRUE
                WHERE o.id = ? AND o.customer_id = ?
                ORDER BY op.delivery_date, op.package_number, op.id
                """, (rs, row) -> {
            UUID packageId = rs.getObject("id", UUID.class);
            // Kiện quá hạn giao: hệ thống đã hủy và tạo yêu cầu hoàn đủ tiền (package_returns.kind = OVERDUE).
            boolean overdue = "OVERDUE".equals(rs.getString("return_kind"));
            var amount = overdue ? rs.getBigDecimal("overdue_refund") : rs.getBigDecimal("package_amount");
            var fee = amount == null ? null : overdue ? java.math.BigDecimal.ZERO
                    : amount.multiply(new java.math.BigDecimal("0.02")).setScale(0, java.math.RoundingMode.HALF_UP);
            Instant refundedAt = instant(rs.getTimestamp("refunded_at"));
            return new CustomerOrderPackageResponse(
                packageId, rs.getString("package_number"),
                rs.getString("package_name"), rs.getObject("delivery_date", java.time.LocalDate.class),
                rs.getString("delivery_address"), rs.getString("recipient_name"),
                rs.getString("recipient_phone"), rs.getTimestamp("cancelled_at") != null,
                overdue ? "OVERDUE" : rs.getTimestamp("cancelled_at") != null ? "CANCELLED"
                        : rs.getTimestamp("delivered_at") != null ? "DELIVERED"
                        : rs.getObject("claimed_package") != null ? "IN_DELIVERY" : "WAITING",
                instant(rs.getTimestamp("delivered_at")), rs.getString("return_status"),
                rs.getBoolean("returnable"), amount, fee, amount == null ? null : amount.subtract(fee),
                overdue ? "OVERDUE" : rs.getString("return_kind"),
                overdue && refundedAt == null && rs.getBoolean("refund_account_missing"), refundedAt);
        }, orderId, customerId);
    }
}
