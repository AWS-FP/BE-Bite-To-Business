package com.se203730.mvc.generateuibe.features.logistics.controller;

import com.se203730.mvc.generateuibe.common.exception.BusinessException;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WarehouseProductControllerTest {
    @Test void keepsGeneratedRuleAndSkipsExistingSkus() {
        var result = WarehouseProductController.parseSuggestion("BRAND-PRODUCT-PACK|FARM-MILK-1L",
                Set.of("FARM-MILK-1L", "FARM-MILK-1L-2")::contains);
        assertEquals("FARM-MILK-1L-3", result.get("sku"));
        assertEquals("BRAND-PRODUCT-PACK", result.get("rule"));
    }

    @Test void rejectsMalformedAiOutputAndBoundsDuplicateChecks() {
        for (String text : new String[]{"", "INVALID|A-B-C", "BRAND-PRODUCT-PACK|A-B-!", "BRAND-PRODUCT-PACK|A-B-C|extra"}) {
            assertThrows(BusinessException.class, () -> WarehouseProductController.parseSuggestion(text, sku -> false));
        }
        assertThrows(BusinessException.class, () -> WarehouseProductController.parseSuggestion(
                "CATEGORY-BRAND-PRODUCT|DAIRY-FARM-MILK", sku -> true));
    }
}
