package com.se203730.mvc.generateuibe.features.ai.service.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Số liệu mua hàng tính sẵn cho câu trả lời AI. */
class ProductInsightsTest {

    @Test
    void computesBulkSavingsPricePerKgAndStock() {
        Map<String, Object> row = Map.of(
                "listPrice", new BigDecimal("200000.00"),
                "saleActive", false,
                "minOrderQuantity", new BigDecimal("2"),
                "availableQuantity", new BigDecimal("45"),
                "priceTiers", List.of(
                        Map.of("minQuantity", new BigDecimal("2"), "unitPrice", new BigDecimal("200000")),
                        Map.of("minQuantity", new BigDecimal("10"), "unitPrice", new BigDecimal("180000"))),
                "facts", Map.of("netWeightKg", new BigDecimal("2.5")));

        Map<String, Object> insights = ProductInsights.of(row);

        assertEquals(200000L, insights.get("unitPrice"));
        assertEquals(80000L, insights.get("pricePerKg"));
        assertEquals(22L, insights.get("minimumOrdersInStock"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tiers = (List<Map<String, Object>>) insights.get("bulkTiers");
        assertEquals(1, tiers.size());
        assertEquals("10", tiers.get(0).get("fromQuantity"));
        assertEquals(20000L, tiers.get(0).get("savedPerUnit"));
        assertEquals(10L, tiers.get(0).get("savedPercent"));
    }

    @Test
    void doesNotDivideWhenSoldByKilogram() {
        Map<String, Object> row = Map.of(
                "unitCode", "KG",
                "listPrice", new BigDecimal("60000"),
                "facts", Map.of("netWeightKg", new BigDecimal("0.172")));
        assertFalse(ProductInsights.of(row).containsKey("pricePerKg"));
    }

    @Test
    void usesSalePriceWhenActiveAndSkipsMissingData() {
        Map<String, Object> row = Map.of(
                "listPrice", new BigDecimal("100000"),
                "salePrice", new BigDecimal("90000"),
                "saleActive", true);
        Map<String, Object> insights = ProductInsights.of(row);
        assertEquals(90000L, insights.get("unitPrice"));
        assertFalse(insights.containsKey("pricePerKg"));
        assertFalse(insights.containsKey("bulkTiers"));
        assertFalse(insights.containsKey("minimumOrdersInStock"));
    }
}
