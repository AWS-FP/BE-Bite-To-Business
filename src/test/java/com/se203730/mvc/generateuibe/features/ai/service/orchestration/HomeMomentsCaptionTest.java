package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HomeMomentsCaptionTest {
    private static final String SOURCE = "{\"reorder\":[{\"name\":\"Ba chỉ bò VinaBeef 500g\",\"lastQuantity\":4}]}";

    @Test
    void acceptsShortCaptionsUsingOnlyGivenFacts() {
        assertTrue(HomeMomentsService.acceptable("Ba chỉ bò 500g sắp hết chưa?", 130, SOURCE));
        assertTrue(HomeMomentsService.acceptable("Thêm chút gia vị cho bếp nhé", 130, SOURCE));
        assertTrue(HomeMomentsService.acceptable("Lần trước bạn lấy 4 khay", 130, SOURCE));
    }

    @Test
    void rejectsInventedNumbersPricesAndSystemTalk() {
        assertFalse(HomeMomentsService.acceptable("Đặt lại 10 khay ngay", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("Giá chỉ còn 99.000đ", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("Giảm sâu hôm nay", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("AI gợi ý cho bạn", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("Dựa trên thói quen của bạn", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("Ba chỉ bò, 7Up,... chờ bạn", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("Hàng mới về cho bạn", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("Discover our latest arrivals", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("", 130, SOURCE));
        assertFalse(HomeMomentsService.acceptable("x".repeat(131), 130, SOURCE));
    }
}
