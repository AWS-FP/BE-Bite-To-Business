package com.se203730.mvc.generateuibe.features.customer.service;

import com.se203730.mvc.generateuibe.common.outbox.service.OutboxEventService;
import com.se203730.mvc.generateuibe.common.util.DatabaseClock;
import com.se203730.mvc.generateuibe.features.customer.repository.OrderRepository;
import com.se203730.mvc.generateuibe.features.customer.repository.PackageReturnRepository;
import com.se203730.mvc.generateuibe.features.customer.repository.PackageStockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;

/**
 * Kiện quá hạn giao: đã qua ngày giao mà không có nhân viên giao hàng nhận. Hệ thống hủy kiện, tạo yêu cầu hoàn
 * tiền loại OVERDUE cho Admin (xử lý ở trang trả hàng: nhập lại kho rồi hoàn tiền) và gửi lời xin lỗi cho khách.
 * Phần hàng đang giữ cho kiện chưa được nhả ở đây; Admin nhả khi bấm "Nhập lại kho" (PackageReturnService.accept).
 */
@Service
@RequiredArgsConstructor
public class PackageExpiryService {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final OrderRepository orders;
    private final PackageStockRepository packages;
    private final PackageReturnRepository returns;
    private final NotificationEventPublisher notifications;
    private final OutboxEventService outbox;
    private final DatabaseClock clock;

    @Transactional
    public void markOverdue(PackageStockRepository.ExpiredPackage parcel) {
        // Khóa đơn theo cùng thứ tự với lúc nhân viên nhận package để không chen ngang.
        orders.findForUpdate(parcel.orderId()).orElseThrow();
        Instant now = clock.now();
        if (packages.cancelIfUnclaimed(parcel.packageId(), now) != 1) {
            return;
        }
        BigDecimal amount = returns.overdueAmount(parcel.packageId());
        if (amount != null) {
            returns.insertOverdue(UUID.randomUUID(), parcel.packageId(), parcel.customerId(),
                    "Quá hạn giao: chưa có nhân viên nhận giao trong ngày " + DAY.format(parcel.deliveryDate()) + ".",
                    now, amount);
        }
        String name = parcel.packageName();
        notifications.publish(parcel.customerId(), null, null, "DELIVERY",
                "Xin lỗi, kiện hàng đã quá hạn giao", "Sorry, your package is overdue",
                "Kiện \"" + name + "\" đã quá ngày giao mà chưa được giao. Bite to Business xin lỗi vì sự bất tiện. "
                        + "Bạn sẽ được hoàn toàn bộ tiền của kiện; vui lòng nhập tài khoản nhận hoàn tiền ở trang đơn hàng.",
                "Package \"" + name + "\" passed its delivery date without being delivered. We are sorry for the "
                        + "inconvenience. You will get a full refund; please enter your refund account on the order page.",
                "/orders/" + parcel.orderId());
        // Lambda btb-customer-notifier gửi email xin lỗi cho khách từ sự kiện này.
        outbox.record("package.cancelled_unclaimed", "ORDER_PACKAGE", parcel.packageId(), Map.of(
                "orderId", parcel.orderId(),
                "customerId", parcel.customerId(),
                "packageName", name,
                "cancelledAt", now));
    }
}
