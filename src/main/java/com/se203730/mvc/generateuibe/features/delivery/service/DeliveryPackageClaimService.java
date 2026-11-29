package com.se203730.mvc.generateuibe.features.delivery.service;

import com.se203730.mvc.generateuibe.common.exception.BusinessException;
import com.se203730.mvc.generateuibe.common.exception.ErrorCode;
import com.se203730.mvc.generateuibe.common.util.DatabaseClock;
import com.se203730.mvc.generateuibe.features.admin.enums.UserRole;
import com.se203730.mvc.generateuibe.features.admin.service.AccountAccessService;
import com.se203730.mvc.generateuibe.features.customer.entity.Order;
import com.se203730.mvc.generateuibe.features.customer.entity.OrderPackage;
import com.se203730.mvc.generateuibe.features.customer.enums.OrderStatus;
import com.se203730.mvc.generateuibe.features.customer.repository.OrderPackageRepository;
import com.se203730.mvc.generateuibe.features.customer.repository.OrderRepository;
import com.se203730.mvc.generateuibe.features.customer.repository.PackageRefundRepository;
import com.se203730.mvc.generateuibe.features.customer.service.DeliveryEstimateService;
import com.se203730.mvc.generateuibe.features.customer.service.NotificationEventPublisher;
import com.se203730.mvc.generateuibe.features.delivery.dto.response.ClaimedPackageResponse;
import com.se203730.mvc.generateuibe.features.delivery.entity.DeliveryPackageClaim;
import com.se203730.mvc.generateuibe.features.delivery.repository.DeliveryPackageClaimRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DeliveryPackageClaimService {
    private final AccountAccessService accounts;
    private final OrderRepository orders;
    private final OrderPackageRepository packages;
    private final DeliveryPackageClaimRepository claims;
    private final PackageRefundRepository refunds;
    private final DatabaseClock clock;
    private final NotificationEventPublisher notifications;
    private final DeliveryEstimateService routing;
    private final com.se203730.mvc.generateuibe.features.customer.service.PackageStockService stockService;
    private static final List<String> ACTIVE_REFUNDS = List.of("REQUESTED", "APPROVED", "PROCESSING");

    @Transactional
    public ClaimedPackageResponse claim(UUID staffId, UUID packageId) {
        requireDeliveryStaff(staffId);
        UUID orderId = packages.findOrderIdByPackageId(packageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        Order order = orders.findForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        OrderPackage parcel = packages.findForUpdate(packageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        if (parcel.getCancelledAt() != null || order.getStatus() == OrderStatus.CANCELLED) {
            throw new BusinessException(ErrorCode.DELIVERY_PACKAGE_CANCELLED);
        }
        // Chỉ nhận package của ngày giao hôm nay.
        if (!parcel.getDeliveryDate().equals(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")))) {
            throw new BusinessException(ErrorCode.CONFLICT);
        }
        if (!orders.hasSuccessfulPayment(order.getId(), order.getTotalAmount())) {
            throw new BusinessException(ErrorCode.ORDER_PAYMENT_REQUIRED);
        }
        // Khách đang yêu cầu hủy package thì chưa được nhận giao.
        if (refunds.existsByOrderPackageIdInAndStatusIn(List.of(packageId), ACTIVE_REFUNDS)) {
            throw new BusinessException(ErrorCode.CONFLICT);
        }
        DeliveryPackageClaim existing = claims.findById(packageId).orElse(null);
        if (existing != null) {
            if (!existing.getDeliveryStaffId().equals(staffId)) {
                throw new BusinessException(ErrorCode.CONFLICT);
            }
            return response(existing, parcel, order);
        }
        DeliveryPackageClaim claim = new DeliveryPackageClaim();
        claim.setPackageId(packageId);
        claim.setDeliveryStaffId(staffId);
        claim.setClaimedAt(clock.now());
        claims.saveAndFlush(claim);
        notifications.publish(order.getCustomerId(), "DELIVERY_ETA", parcel.getId(), "DELIVERY",
                "Kiện hàng đang được giao", "Your package is on the way",
                "Kiện \"" + parcel.getPackageName() + "\" đã có nhân viên nhận giao.",
                "Package \"" + parcel.getPackageName() + "\" has been picked up for delivery.",
                "/orders");
        return response(claim, parcel, order);
    }

    @Transactional(readOnly = true)
    public ClaimedPackageResponse detail(UUID staffId, UUID packageId) {
        requireDeliveryStaff(staffId);
        DeliveryPackageClaim claim = claims.findById(packageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        if (!claim.getDeliveryStaffId().equals(staffId)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        OrderPackage parcel = packages.findById(packageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        Order order = orders.findById(parcel.getOrderId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        return response(claim, parcel, order);
    }

    /** Đường đi từ vị trí hiện tại của nhân viên tới điểm giao của package mình đã nhận. */
    @Transactional(readOnly = true)
    public DeliveryEstimateService.Route route(UUID staffId, UUID packageId, double lat, double lng) {
        ClaimedPackageResponse parcel = detail(staffId, packageId);
        if (parcel.latitude() == null || parcel.longitude() == null) {
            throw new BusinessException(ErrorCode.DELIVERY_DATA_INVALID);
        }
        return routing.route(lat, lng, parcel.latitude().doubleValue(), parcel.longitude().doubleValue());
    }

    @Transactional(readOnly = true)
    public Page<ClaimedPackageResponse> mine(UUID staffId, int page, int size) {
        requireDeliveryStaff(staffId);
        if (page < 0 || size < 1 || size > 100) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        Page<DeliveryPackageClaim> results = claims.findByDeliveryStaffIdAndDeliveredAtIsNullOrderByClaimedAtDescPackageIdAsc(staffId, PageRequest.of(page, size));
        return packageResponses(results);
    }

    @Transactional(readOnly = true)
    public Page<ClaimedPackageResponse> history(UUID staffId, int page, int size) {
        requireDeliveryStaff(staffId);
        if (page < 0 || size < 1 || size > 100) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        Page<DeliveryPackageClaim> results = claims.findByDeliveryStaffIdAndDeliveredAtIsNotNullOrderByDeliveredAtDescPackageIdAsc(staffId, PageRequest.of(page, size));
        return packageResponses(results);
    }

    @Transactional
    public ClaimedPackageResponse complete(UUID staffId, UUID packageId) {
        requireDeliveryStaff(staffId);
        UUID orderId = packages.findOrderIdByPackageId(packageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        Order order = orders.findForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        OrderPackage parcel = packages.findForUpdate(packageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        DeliveryPackageClaim claim = claims.findById(packageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        if (!claim.getDeliveryStaffId().equals(staffId)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if (claim.getDeliveredAt() != null) {
            return response(claim, parcel, order);
        }
        if (parcel.getCancelledAt() != null || order.getStatus() == OrderStatus.CANCELLED) {
            throw new BusinessException(ErrorCode.DELIVERY_PACKAGE_CANCELLED);
        }
        if (!orders.hasSuccessfulPayment(order.getId(), order.getTotalAmount())) {
            throw new BusinessException(ErrorCode.ORDER_PAYMENT_REQUIRED);
        }
        Instant now = clock.now();
        claim.setDeliveredAt(now);
        claims.saveAndFlush(claim);
        // Hàng của package rời kho khi giao xong.
        stockService.shipDelivered(order.getId(), parcel.getId(), staffId, now);
        notifications.publish(order.getCustomerId(), null, null, "DELIVERY",
                "Kiện hàng đã được giao", "Your package was delivered",
                "Kiện \"" + parcel.getPackageName() + "\" đã được giao thành công.",
                "Package \"" + parcel.getPackageName() + "\" has been delivered.",
                "/orders?view=history");
        return response(claim, parcel, order);
    }


    private Page<ClaimedPackageResponse> packageResponses(Page<DeliveryPackageClaim> results) {
        // Two batch queries for the whole page instead of two queries per claimed package.
        List<UUID> packageIds = results.getContent().stream().map(DeliveryPackageClaim::getPackageId).toList();
        Map<UUID, OrderPackage> parcels = packages.findAllById(packageIds).stream()
                .collect(Collectors.toMap(OrderPackage::getId, Function.identity()));
        Set<UUID> orderIds = parcels.values().stream().map(OrderPackage::getOrderId).collect(Collectors.toSet());
        Map<UUID, Order> ordersById = orders.findAllById(orderIds).stream()
                .collect(Collectors.toMap(Order::getId, Function.identity()));
        return results.map(claim -> {
            OrderPackage parcel = parcels.get(claim.getPackageId());
            Order order = parcel == null ? null : ordersById.get(parcel.getOrderId());
            if (order == null) {
                throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
            }
            return response(claim, parcel, order);
        });
    }

    private void requireDeliveryStaff(UUID staffId) {
        if (accounts.requireActiveUser(staffId).getRole() != UserRole.DELIVERY_STAFF) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
    }

    private ClaimedPackageResponse response(DeliveryPackageClaim claim, OrderPackage parcel, Order order) {
        return new ClaimedPackageResponse(parcel.getId(), parcel.getPackageNumber(), parcel.getPackageName(),
                order.getId(), order.getOrderNumber(), parcel.getDeliveryDate(),
                parcel.getDeliveryAddress(), parcel.getRecipientName(), parcel.getRecipientPhone(),
                parcel.getDeliveryNote(), parcel.getCity(), parcel.getLatitude(), parcel.getLongitude(),
                claim.getClaimedAt(), parcel.getCancelledAt() != null || order.getStatus() == OrderStatus.CANCELLED,
                claim.getDeliveredAt(), order.getContactName());
    }
}
