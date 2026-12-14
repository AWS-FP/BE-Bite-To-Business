package com.se203730.mvc.generateuibe.features.customer.dto.response;

import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** deliveryStatus: WAITING | IN_DELIVERY | DELIVERED | CANCELLED | OVERDUE (quá hạn giao). */
public record CustomerOrderPackageResponse(
        UUID packageId, String packageNumber, String packageName,
        LocalDate deliveryDate, String deliveryAddress,
        String recipientName, String recipientPhone,
        boolean cancelled, String deliveryStatus, Instant deliveredAt,
        String returnStatus, boolean returnable, BigDecimal packageAmount,
        BigDecimal returnFee, BigDecimal refundAmount,
        /** RETURN | OVERDUE | null. OVERDUE: kiện quá hạn giao, hoàn đủ tiền (returnFee = 0). */
        String returnKind,
        /** Kiện quá hạn giao chưa có tài khoản nhận tiền hoàn: khách cần nhập ở trang đơn hàng. */
        boolean refundAccountNeeded,
        Instant refundedAt) {}
