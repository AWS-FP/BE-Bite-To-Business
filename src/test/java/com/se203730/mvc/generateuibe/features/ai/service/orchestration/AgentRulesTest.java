package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Luật đọc ý định: chọn luồng trả lời, lấy mặt hàng đặt nhanh, lựa chọn hiển thị. */
class AgentRulesTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static Intent intent(ObjectNode slots, String... codes) {
        return new Intent(List.of(codes), slots, MAPPER.createArrayNode(), false, null);
    }

    @Test
    void routeDependsOnIntentGroup() {
        assertEquals(Route.GENERATE_UI, AgentRules.route(intent(MAPPER.createObjectNode(), "SEARCH_PRODUCT")));
        assertEquals(Route.NAVIGATE, AgentRules.route(intent(MAPPER.createObjectNode(), "VIEW_CART")));
        assertEquals(Route.UNSUPPORTED, AgentRules.route(intent(MAPPER.createObjectNode(), "CANCEL_ORDER")));
        assertEquals(Route.ANSWER, AgentRules.route(intent(MAPPER.createObjectNode(), "INQUIRE_POLICY")));
    }

    @Test
    void quickOrderReadsProductAndQuantity() {
        ObjectNode slots = MAPPER.createObjectNode().put("product_name", "coca zero").put("quantity", 20);
        List<WantedItem> items = AgentRules.wantedItems(intent(slots, "ADD_TO_CART"));

        assertEquals(1, items.size());
        assertEquals("coca zero", items.get(0).subject());
        assertEquals(0, new BigDecimal("20").compareTo(items.get(0).quantity()));
    }

    @Test
    void emptySlotListIsEmptyNotNull() {
        // Trước đây slot trống trả null và làm trang so sánh lỗi NullPointerException.
        assertTrue(AgentRules.wordList(MAPPER.createObjectNode().path("product_names")).isEmpty());
    }

    @Test
    void preferenceKeepsOnlyKnownValues() {
        ObjectNode slots = MAPPER.createObjectNode().put("target_view", "table").put("density", "huge");
        assertEquals(Map.of("view", "table"), AgentRules.preference(intent(slots, "SEARCH_PRODUCT"), null));
    }
}
