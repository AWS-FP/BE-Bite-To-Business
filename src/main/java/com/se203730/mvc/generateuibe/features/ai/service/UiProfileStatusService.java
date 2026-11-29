package com.se203730.mvc.generateuibe.features.ai.service;

import com.se203730.mvc.generateuibe.common.exception.BusinessException;
import com.se203730.mvc.generateuibe.common.exception.ErrorCode;
import com.se203730.mvc.generateuibe.features.admin.enums.UserRole;
import com.se203730.mvc.generateuibe.features.admin.service.AccountAccessService;
import com.se203730.mvc.generateuibe.features.ai.dto.response.UiProfileStatusResponse;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService.UiProfile;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Cho FE biết hồ sơ thói quen của Customer đã đủ để AI tự dựng giao diện cá nhân hóa chưa (không cần khách gõ
 * prompt), kèm gợi ý câu hỏi rút ra từ thói quen. Tính bằng quy tắc (UiProfileService), không gọi LLM.
 */
@Service
@Slf4j
public class UiProfileStatusService {
    private final AccountAccessService accounts;
    private final UiProfileService profiles;
    private final ProductSearchTool products;

    public UiProfileStatusService(AccountAccessService accounts, UiProfileService profiles,
            ProductSearchTool products) {
        this.accounts = accounts;
        this.profiles = profiles;
        this.products = products;
    }

    public UiProfileStatusResponse status(UUID userId, String locale) {
        if (userId == null || accounts.requireActiveUser(userId).getRole() != UserRole.CUSTOMER) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        boolean en = "en".equals(locale);
        UiProfile profile = profiles.profile(userId, null);
        List<String> interested = names(profile.interested(), en ? "en" : "vi");
        List<String> searches = profile.frequentSearches().stream().limit(3).toList();

        // Gợi ý câu hỏi theo thói quen: từ khóa hay tìm, sản phẩm quan tâm và kiểu hiển thị ưa thích.
        List<String> prompts = new ArrayList<>();
        if (!searches.isEmpty()) {
            prompts.add(en ? "Compare prices of " + searches.get(0) : "So sánh giá " + searches.get(0));
        }
        if (!interested.isEmpty()) {
            prompts.add(en ? "How should I store " + interested.get(0) + "?"
                    : interested.get(0) + " bảo quản thế nào?");
        }
        if (interested.size() > 1) {
            prompts.add(en ? "Products similar to " + interested.get(1) : "Sản phẩm tương tự " + interested.get(1));
        }
        if (searches.size() > 1) {
            prompts.add(en ? "Show " + searches.get(1) + " in stock" : "Còn hàng " + searches.get(1) + " không?");
        }
        if ("table".equals(profile.preferredView()) && !searches.isEmpty()) {
            prompts.add(en ? "Price table for " + searches.get(0) : "Bảng giá " + searches.get(0));
        }
        return new UiProfileStatusResponse(profile.personalized(), profile.evidenceEvents(), UiProfileService.MIN_EVENTS,
                profile.preferredView(), searches, interested, prompts.stream().distinct().limit(4).toList());
    }

    private List<String> names(List<UUID> ids, String locale) {
        if (ids.isEmpty()) return List.of();
        try {
            return products.byIds(ids.stream().limit(4).toList(), locale).stream()
                    .map(row -> row.get("name")).filter(name -> name != null).map(Object::toString).toList();
        } catch (RuntimeException exception) {
            log.warn("Profile product names unavailable: {}", exception.getClass().getSimpleName());
            return List.of();
        }
    }
}
