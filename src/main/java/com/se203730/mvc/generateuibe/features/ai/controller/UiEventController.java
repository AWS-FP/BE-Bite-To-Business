package com.se203730.mvc.generateuibe.features.ai.controller;

import com.se203730.mvc.generateuibe.common.annotation.CurrentUserUUID;
import com.se203730.mvc.generateuibe.features.ai.dto.request.UiEventBatchRequest;
import com.se203730.mvc.generateuibe.common.api.ResponseObject;
import com.se203730.mvc.generateuibe.features.ai.dto.response.UiProfileStatusResponse;
import com.se203730.mvc.generateuibe.features.ai.service.UiEventService;
import com.se203730.mvc.generateuibe.features.ai.service.UiProfileStatusService;
import org.springframework.http.CacheControl;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Nhận lô sự kiện tương tác từ storefront ({@code POST /api/ui-events}): xem trang, thời gian ở lại, back nhanh,
 * tìm kiếm, thêm giỏ, render/bấm widget A2UI. Đây là nguồn dữ liệu cho hồ sơ thói quen (UiProfileService).
 * Chỉ ghi cho Customer đã đăng nhập (user gắn từ cookie); route yêu cầu đăng nhập. Luôn trả 204 để không
 * ảnh hưởng thao tác mua hàng.
 */
@RestController
@RequestMapping("/api/ui-events")
@Tag(name = "AI")
public class UiEventController {
    private final UiEventService events;
    private final UiProfileStatusService profileStatus;

    public UiEventController(UiEventService events, UiProfileStatusService profileStatus) {
        this.events = events;
        this.profileStatus = profileStatus;
    }

    /**
     * Hồ sơ thói quen đã đủ để AI tự dựng khối cá nhân hóa ở trang chủ chưa, kèm gợi ý câu hỏi theo thói quen.
     * Chỉ Customer; FE gọi khi mở trang chủ để quyết định có tự chạy AI hay không (không cần khách gõ prompt).
     */
    @GetMapping("/profile")
    @Operation(summary = "Habit profile status used to auto-generate personalised UI")
    public ResponseEntity<ResponseObject<UiProfileStatusResponse>> profile(
            @CurrentUserUUID
            UUID userId,
            @RequestParam(defaultValue = "vi")
            String locale) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new ResponseObject<>(200, "Success", profileStatus.status(userId, locale)));
    }

    @PostMapping
    @Operation(summary = "Record storefront and A2UI interaction events used to personalise generated UI")
    public ResponseEntity<Void> record(
            @CurrentUserUUID(required = false)
            UUID userId,
            @Valid
            @RequestBody
            UiEventBatchRequest request) {
        events.record(userId, request);
        return ResponseEntity.noContent().build();
    }
}
