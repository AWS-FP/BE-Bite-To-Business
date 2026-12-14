package com.se203730.mvc.generateuibe.features.ai.service.tools;

import com.se203730.mvc.generateuibe.features.customer.dto.response.CustomerOrderDetailResponse;
import com.se203730.mvc.generateuibe.features.customer.dto.response.CustomerOrderPackageResponse;
import com.se203730.mvc.generateuibe.features.customer.dto.response.CustomerOrderSummaryResponse;
import com.se203730.mvc.generateuibe.features.customer.service.CustomerOrderQueryService;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Tình trạng đơn hàng/giao hàng của CHÍNH Customer đang đăng nhập, để trợ lý trả lời "đơn của tôi tới đâu rồi".
 * Chỉ đọc qua {@link CustomerOrderQueryService} (lọc theo customerId); không đưa số điện thoại người nhận vào prompt.
 * Trạng thái được đổi sang nhãn tiếng Việt/Anh để model không phải đoán nghĩa mã nội bộ.
 */
@Service
@Slf4j
public class OrderStatusTool {
    private static final int MAX_ORDERS = 5;
    private static final int MAX_DETAILED = 3;
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    private final CustomerOrderQueryService orders;

    public OrderStatusTool(CustomerOrderQueryService orders) {
        this.orders = orders;
    }

    /** Tối đa 5 đơn gần nhất (đơn đang xử lý trước); 3 đơn đầu kèm các gói giao. Lỗi thì trả rỗng. */
    public List<Map<String, Object>> recent(UUID customerId, String locale) {
        if (customerId == null) return List.of();
        boolean en = "en".equals(locale);
        try {
            List<CustomerOrderSummaryResponse> list = new ArrayList<>(
                    orders.list(customerId, "ACTIVE", 0, MAX_ORDERS).content());
            if (list.size() < MAX_ORDERS) {
                for (CustomerOrderSummaryResponse order : orders.list(customerId, "FINISHED", 0, MAX_ORDERS).content()) {
                    if (list.size() >= MAX_ORDERS) break;
                    list.add(order);
                }
            }
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                CustomerOrderSummaryResponse order = list.get(i);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("orderId", order.orderId().toString());
                row.put("orderNumber", order.orderNumber());
                row.put("status", orderStatus(order.status(), en));
                row.put("payment", paymentStatus(order.paymentStatus(), en));
                row.put("totalAmount", order.totalAmount());
                row.put("shippingFee", order.shippingFee());
                if (order.createdAt() != null) row.put("orderedAt", DATE_TIME.format(order.createdAt().atZone(ZONE)));
                if (i < MAX_DETAILED) row.put("packages", packages(customerId, order.orderId(), en));
                rows.add(row);
            }
            return rows;
        } catch (RuntimeException exception) {
            log.warn("Orders unavailable for assistant: {}", exception.getClass().getSimpleName());
            return List.of();
        }
    }

    private List<Map<String, Object>> packages(UUID customerId, UUID orderId, boolean en) {
        CustomerOrderDetailResponse detail = orders.get(customerId, orderId);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CustomerOrderPackageResponse pack : detail.packages()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("packageNumber", pack.packageNumber());
            row.put("name", pack.packageName());
            if (pack.deliveryDate() != null) row.put("deliveryDate", DATE.format(pack.deliveryDate()));
            row.put("delivery", deliveryStatus(pack.deliveryStatus(), en));
            if (pack.deliveredAt() != null) row.put("deliveredAt", DATE_TIME.format(pack.deliveredAt().atZone(ZONE)));
            row.put("canRequestReturn", pack.returnable());
            if (pack.returnStatus() != null) row.put("returnRequest", pack.returnStatus());
            rows.add(row);
        }
        return rows;
    }

    private static String orderStatus(String status, boolean en) {
        return switch (status == null ? "" : status) {
            case "CONFIRMED" -> en ? "confirmed, waiting for payment" : "đã xác nhận, chờ thanh toán";
            case "PROCESSING" -> en ? "paid, being delivered" : "đã thanh toán, đang giao";
            case "COMPLETED" -> en ? "completed" : "đã hoàn tất";
            case "CANCELLED" -> en ? "cancelled" : "đã hủy";
            case "OVERDUE" -> en ? "overdue (not delivered on its date), will be fully refunded"
                    : "quá hạn giao, sẽ được hoàn đủ tiền";
            default -> status;
        };
    }

    private static String paymentStatus(String status, boolean en) {
        return switch (status == null ? "" : status) {
            case "SUCCESS" -> en ? "paid" : "đã thanh toán";
            case "NOT_STARTED" -> en ? "not paid yet" : "chưa thanh toán";
            case "PENDING" -> en ? "waiting for the bank transfer" : "đang chờ chuyển khoản";
            case "EXPIRED" -> en ? "payment QR expired" : "mã QR thanh toán đã hết hạn";
            default -> en ? "not paid yet" : "chưa thanh toán";
        };
    }

    private static String deliveryStatus(String status, boolean en) {
        return switch (status == null ? "" : status) {
            case "WAITING" -> en ? "waiting for a shipper to pick up" : "đang chờ shipper nhận gói";
            case "IN_DELIVERY" -> en ? "a shipper has picked it up and is delivering" : "shipper đã nhận và đang giao";
            case "DELIVERED" -> en ? "delivered" : "đã giao";
            case "CANCELLED" -> en ? "cancelled" : "đã hủy";
            case "OVERDUE" -> en ? "overdue (not delivered on its date), will be fully refunded"
                    : "quá hạn giao, sẽ được hoàn đủ tiền";
            default -> status;
        };
    }
}
