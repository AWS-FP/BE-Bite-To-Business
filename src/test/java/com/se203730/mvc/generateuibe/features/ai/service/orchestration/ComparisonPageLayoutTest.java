package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Trang so sánh dựng sẵn: đủ khối, đúng thứ tự và qua được validator. */
class ComparisonPageLayoutTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void twoProductsGetEveryBlockAndPassValidation() {
        var rows = List.<Map<String, Object>>of(
                Map.of("productId", "a", "name", "Bột Thịt Gà Ajinomoto 1kg", "priceAvailable", true),
                Map.of("productId", "b", "name", "Bột Chanh Knorr 400g", "priceAvailable", true));
        var components = ComparisonPageLayout.components(rows, true, false, false);

        assertEquals(List.of("header", "verdict-section", "cards-section", "table-section", "chart-section"),
                components.get(0).get("children"));
        var message = new A2uiLayouts(MAPPER).updateComponents("page-test", components);
        var validator = new A2uiValidator(new AiPromptLibrary(MAPPER, Set.of("APPROVED")));
        assertEquals(List.of(), validator.validate(message, Map.of("/products", 2), true));
    }
}
