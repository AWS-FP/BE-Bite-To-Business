package com.se203730.mvc.generateuibe.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Danh sách mã lỗi nghiệp vụ thống nhất; mỗi mã đi kèm HTTP status và thông báo có thể trả cho frontend.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    AI_RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "You have reached the limit of 50 AI requests per hour. Please try again later."),
    AI_TRANSLATION_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "You have reached the limit of 200 AI translation suggestions per hour. Please try again later."),
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "The request is invalid."), VALIDATION_FAILED(
            HttpStatus.BAD_REQUEST,
            "Please check the submitted information."), UNAUTHORIZED(HttpStatus.UNAUTHORIZED,
                    "Authentication is required."), ACCESS_DENIED(HttpStatus.FORBIDDEN,
                            "You do not have permission to access this resource."), RESOURCE_NOT_FOUND(
                                    HttpStatus.NOT_FOUND,
                                    "The requested resource was not found."), METHOD_NOT_ALLOWED(
                                            HttpStatus.METHOD_NOT_ALLOWED,
                                            "This HTTP method is not supported."), NOT_ACCEPTABLE(
                                                    HttpStatus.NOT_ACCEPTABLE,
                                                    "The requested response format is not supported."), CONFLICT(
                                                            HttpStatus.CONFLICT,
                                                            "The request conflicts with the current data."), PAYLOAD_TOO_LARGE(
                                                                    HttpStatus.CONTENT_TOO_LARGE,
                                                                    "The request exceeds the allowed size."), UNSUPPORTED_MEDIA_TYPE(
                                                                            HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                                                                            "The request content type is not supported."), TOO_MANY_REQUESTS(
                                                                                    HttpStatus.TOO_MANY_REQUESTS,
                                                                                    "Too many requests. Please try again later."), INTERNAL_SERVER_ERROR(
                                                                                            HttpStatus.INTERNAL_SERVER_ERROR,
                                                                                            "An unexpected error occurred. Please try again later."), EXTERNAL_SERVICE_UNAVAILABLE(
                                                                                                    HttpStatus.SERVICE_UNAVAILABLE,
                                                                                                    "The external service is temporarily unavailable."),

    // Authentication
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Incorrect email or password."), ACCOUNT_BANNED(
            HttpStatus.FORBIDDEN,
            "This account has been banned."), EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN,
                    "Please verify your email address."), ACCOUNT_NOT_ACTIVATED(
                            HttpStatus.FORBIDDEN,
                            "This account has not been activated."), EMAIL_ALREADY_EXISTS(
                                    HttpStatus.CONFLICT,
                                    "This email address is already registered."), PHONE_ALREADY_EXISTS(
                                            HttpStatus.CONFLICT,
                                            "This phone number is already registered."), USER_NOT_FOUND(
                                                    HttpStatus.NOT_FOUND,
                                                    "The user was not found."), INVALID_OTP(
                                                            HttpStatus.BAD_REQUEST,
                                                            "The verification code is invalid."), OTP_EXPIRED(
                                                                    HttpStatus.BAD_REQUEST,
                                                                    "The verification code has expired."), PASSWORD_CONFIRMATION_MISMATCH(
                                                                            HttpStatus.BAD_REQUEST,
                                                                            "Password confirmation does not match."), PASSWORD_POLICY_REJECTED(
                                                                                    HttpStatus.BAD_REQUEST,
                                                                                    "The password does not meet the password policy."), PASSWORD_LOGIN_REQUIRED(
                                                                                            HttpStatus.FORBIDDEN,
                                                                                            "Please sign in with your email and password."), REGISTRATION_ALREADY_REVIEWED(
                                                                                                    HttpStatus.CONFLICT,
                                                                                                    "This registration has already been reviewed."), REGISTRATION_ALREADY_ACTIVATED(
                                                                                                            HttpStatus.CONFLICT,
                                                                                                            "This account has already been activated."), REGISTRATION_APPROVAL_LOCKED(
                                                                                                            HttpStatus.CONFLICT,
                                                                                                            "This email was used again in a duplicate registration; approval is locked."), REJECTION_NOTE_REQUIRED(
                                                                                                                    HttpStatus.BAD_REQUEST,
                                                                                                                    "A reason is required when rejecting a registration."), EMAIL_DELIVERY_FAILED(
                                                                                                                            HttpStatus.SERVICE_UNAVAILABLE,
                                                                                                                            "The email could not be sent. Please retry."), AUTH_NOT_CONFIGURED(
                                                                                                                                    HttpStatus.SERVICE_UNAVAILABLE,
                                                                                                                                    "The authentication service is not configured."), SETUP_SESSION_EXPIRED(
                                                                                                                                            HttpStatus.UNAUTHORIZED,
                                                                                                                                            "The password setup session has expired."),

    CUSTOMER_PROFILE_NOT_FOUND(HttpStatus.NOT_FOUND, "The customer profile was not found."),
    QUOTE_REVISION_CONFLICT(HttpStatus.CONFLICT, "The quote has changed. Refresh and review it again."),
    QUOTE_INCOMPLETE(HttpStatus.BAD_REQUEST, "Complete the quote and allocate every item before submitting."),
    QUOTE_PRICING_STALE(HttpStatus.CONFLICT, "Prices or discounts changed. Refresh the quote before submitting."),
    QUOTE_STOCK_UNAVAILABLE(HttpStatus.CONFLICT, "One or more products do not have enough available stock."),
    QUOTE_ADDRESS_UNVERIFIED(HttpStatus.CONFLICT, "Every delivery address must be verified before approval."),
    QUOTE_DUPLICATE_DELIVERY_ADDRESS(HttpStatus.CONFLICT, "Delivery packages cannot have the same address."),
    QUOTE_PRODUCT_VAT_MISSING(HttpStatus.CONFLICT, "VAT rates are missing for one or more products."),
    QUOTE_APPROVAL_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "Final quote approval is not available yet."),

    WAREHOUSE_PRODUCT_NOT_DRAFT(HttpStatus.CONFLICT, "Only draft products can be edited by logistics staff."),
    WAREHOUSE_PRODUCT_SKU_EXISTS(HttpStatus.CONFLICT, "The product SKU already exists."),
    WAREHOUSE_PRODUCT_UNIT_IN_USE(HttpStatus.CONFLICT, "The selling unit is in use by stock or related transactions."),

    DELIVERY_TRIP_NOT_FOUND(HttpStatus.NOT_FOUND, "No assigned delivery trip was found."),
    DELIVERY_STOP_NOT_FOUND(HttpStatus.NOT_FOUND, "The stop was not found in this delivery trip."),
    DELIVERY_TRIP_INVALID_STATE(HttpStatus.CONFLICT, "The delivery trip is not in the required state."),
    DELIVERY_ROUTE_NOT_READY(HttpStatus.CONFLICT, "The route and active package stops must be prepared before departure."),
    DELIVERY_NO_ACTIVE_PACKAGES(HttpStatus.CONFLICT, "There are no active packages to deliver."),
    DELIVERY_PACKAGE_CANCELLED(HttpStatus.CONFLICT, "This package has been cancelled."),
    DELIVERY_PACKAGES_NOT_DELIVERED(HttpStatus.CONFLICT, "Confirm delivery of every active package before completing the trip."),
    DELIVERY_DATA_INVALID(HttpStatus.CONFLICT, "The delivery trip and order data are inconsistent."),
    ORDER_PAYMENT_REQUIRED(HttpStatus.CONFLICT, "Successful payment of the order total is required before departure."),
    ORDER_NOT_READY_FOR_DELIVERY(HttpStatus.CONFLICT, "The order must be processing before delivery."),
    ORDER_CANCELLED(HttpStatus.CONFLICT, "This order has been cancelled."),
    REFUND_PACKAGE_NOT_CANCELLABLE(HttpStatus.CONFLICT, "This package is already out for delivery, delivered or cancelled."),
    REFUND_INVALID_STATE(HttpStatus.CONFLICT, "The cancellation request is not in the required state."),
    RETURN_NOT_ALLOWED(HttpStatus.CONFLICT, "This package can no longer be returned."),
    DELIVERY_LOCATION_UNREACHABLE(HttpStatus.UNPROCESSABLE_CONTENT, "The selected location is too far from a road."),
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "The payment was not found."),
    PAYMENT_ALREADY_PAID(HttpStatus.CONFLICT, "This order has already been paid."),
    PAYMENT_INVALID_STATE(HttpStatus.CONFLICT, "The order or payment is not in a valid state."),
    PAYMENT_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "The payment service is not configured."),
    PAYMENT_WEBHOOK_UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "The payment notification could not be verified."),
    PAYMENT_REVIEW_ALREADY_RESOLVED(HttpStatus.CONFLICT, "This payment has already been handled."),
    PAYMENT_REVIEW_NOT_RESTORABLE(HttpStatus.CONFLICT, "This payment cannot restore its order. Refund it instead.");

    private final HttpStatus status;

    private final String message;

    static ErrorCode fromHttpStatus(HttpStatusCode status) {
        return switch (status.value()) {
            case 401 -> UNAUTHORIZED;
            case 403 -> ACCESS_DENIED;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 409 -> CONFLICT;
            case 413 -> PAYLOAD_TOO_LARGE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 429 -> TOO_MANY_REQUESTS;
            case 503 -> EXTERNAL_SERVICE_UNAVAILABLE;
            default -> status.is5xxServerError() ? INTERNAL_SERVER_ERROR : INVALID_REQUEST;
        };
    }
}
