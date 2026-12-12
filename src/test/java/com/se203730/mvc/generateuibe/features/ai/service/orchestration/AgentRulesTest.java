package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Luật đọc ý định: slot do model hiểu được dùng trước, regex chỉ là dự phòng. */
class AgentRulesTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static GenerativeUiService.Intent intent(String intentsJson, String slotsJson) {
        List<String> intents = MAPPER.readValue(intentsJson, MAPPER.getTypeFactory()
                .constructCollectionType(List.class, String.class));
        return new GenerativeUiService.Intent(intents, MAPPER.readTree(slotsJson), MAPPER.createArrayNode(), false, null);
    }

    @Test
    void allStockFromSlotEvenWhenWordingDiffers() {
        var slot = intent("[\"ADD_TO_CART\"]", "{\"quantity_mode\":\"all_available\"}");
        assertTrue(AgentRules.wantsAllStock(slot, "gom sạch chỗ hàng đang có giúp tui"));
        assertFalse(AgentRules.wantsAllStock(intent("[\"ADD_TO_CART\"]", "{}"), "gom sạch chỗ hàng đang có giúp tui"));
        // Regex dự phòng vẫn chạy khi model không trả slot.
        assertTrue(AgentRules.wantsAllStock(intent("[\"ADD_TO_CART\"]", "{}"), "lấy hết hàng còn trong kho"));
    }

    @Test
    void emptySlotsDoNotBreakComparisonOrQuickOrder() {
        // Trang so sánh từ nút "So sánh ngay": chỉ có product_names, không có criteria/info_topics.
        var compare = intent("[\"COMPARE_PRODUCTS\"]", "{\"product_names\":[\"Bánh Oreo Vani 105g\",\"Bánh Oreo Pie 336g\"]}");
        assertFalse(AgentRules.wantsNutrition(compare));
        assertTrue(AgentRules.wantsNutrition(intent("[\"COMPARE_PRODUCTS\"]", "{\"info_topics\":[\"nutrition\"]}")));
        // Đặt nhanh chỉ có product_name (không có product_names).
        var order = intent("[\"ADD_TO_CART\"]", "{\"product_name\":\"ba chỉ bò\",\"quantity\":2}");
        assertEquals(1, AgentRules.wantedItems(order).size());
    }

    @Test
    void favoritesOrderFromSlot() {
        var slot = intent("[\"ADD_TO_CART\"]", "{\"source\":\"favorites\"}");
        assertTrue(AgentRules.wantsFavoritesOrder(slot, "mua lại mấy món tui hay chọn"));
    }

    @Test
    void eachQuantityPrefersSlot() {
        var slot = intent("[\"ADD_TO_CART\"]", "{\"each_quantity\":5}");
        assertEquals(0, new BigDecimal("5").compareTo(AgentRules.eachQuantity(slot, "loại nào cũng năm thùng")));
        assertEquals(0, new BigDecimal("3").compareTo(
                AgentRules.eachQuantity(intent("[\"ADD_TO_CART\"]", "{}"), "mỗi món 3")));
    }

    @Test
    void readsShoppingNeeds() {
        var slot = intent("[\"RECOMMEND_BUNDLE\"]",
                "{\"excludes\":[\"heo\",\"lợn\",\"pork\"],\"budget\":\"low\",\"prefer_tier_discount\":true}");
        assertEquals(List.of("heo", "lợn", "pork"), AgentRules.excludes(slot));
        assertTrue(AgentRules.lowBudget(slot));
        assertTrue(AgentRules.preferTierDiscount(slot));
        var none = intent("[\"SEARCH_PRODUCT\"]", "{}");
        assertEquals(List.of(), AgentRules.excludes(none));
        assertFalse(AgentRules.lowBudget(none));
        assertFalse(AgentRules.preferTierDiscount(none));
    }
}
