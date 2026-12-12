package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Trang so sánh dựng sẵn: đủ khối, đúng thứ tự và luôn qua validator của trang AI. */
class ComparisonPageLayoutTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static A2uiValidator validator;

    @BeforeAll
    static void setUp() {
        validator = new A2uiValidator(new AiPromptLibrary(MAPPER, Set.of("APPROVED")));
    }

    private static Map<String, Object> product(String name, boolean priced) {
        return Map.of("productId", "6f1c2c8e-1111-4a1a-9c1c-00000000000" + name.length(), "name", name,
                "priceAvailable", priced);
    }

    /** Bọc component thành message updateComponents rồi chạy validator ở chế độ page. */
    private static List<String> validate(List<Map<String, Object>> components, int productCount) {
        ObjectNode message = MAPPER.createObjectNode();
        message.put("version", "v0.9");
        ObjectNode update = message.putObject("updateComponents");
        update.put("surfaceId", "page-compare-test");
        update.set("components", MAPPER.valueToTree(components));
        return validator.validate(message, Map.of("/products", productCount), true);
    }

    private static List<?> rootChildren(List<Map<String, Object>> components) {
        return (List<?>) components.get(0).get("children");
    }

    @Test
    void twoPricedProductsGetEveryBlockAndPassValidation() {
        var rows = List.of(product("Bột Thịt Gà Ajinomoto 1kg", true), product("Bột Chanh Knorr 400g", true));
        var components = ComparisonPageLayout.components(rows, true, false, false);

        assertEquals(List.of("header", "verdict-section", "cards-section", "table-section", "chart-section"),
                rootChildren(components));
        assertEquals(List.of(), validate(components, rows.size()));
        assertEquals("So sánh Bột Thịt Gà Ajinomoto 1kg và Bột Chanh Knorr 400g",
                components.stream().filter(c -> "header".equals(c.get("id"))).findFirst().orElseThrow().get("title"));
    }

    @Test
    void noVerdictNoChartButNutritionWhenAsked() {
        // Một món chưa có giá → không vẽ biểu đồ; không soạn được nhận xét → bỏ khối nhận xét.
        var rows = List.of(product("Phô mai A", true), product("Phô mai B", false));
        var components = ComparisonPageLayout.components(rows, false, true, true);

        var blocks = rootChildren(components);
        assertEquals(List.of("header", "nutrition-section", "cards-section", "table-section"), blocks);
        assertFalse(blocks.contains("chart-section"));
        assertEquals(List.of(), validate(components, rows.size()));
        assertTrue(String.valueOf(components.get(1).get("title")).startsWith("Compare "));
    }
}
