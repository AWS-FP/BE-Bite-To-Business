package com.se203730.mvc.generateuibe.features.ai.service.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Số liệu tham khảo USDA (amount "22.5 g", basis "100 g") phải đọc được như số liệu nhãn. */
class NutritionCriteriaReferenceTest {
    @Test
    void readsUsdaReferenceFormat() {
        assertTrue(NutritionCriteria.per100g("100 g"));
        assertEquals(22.5, NutritionCriteria.grams("22.5 g"));
        assertEquals(0.0, NutritionCriteria.grams("0 g"));
        assertEquals("protein", NutritionCriteria.nutrient("Protein"));
        assertEquals("fiber", NutritionCriteria.nutrient("Fiber"));
        assertEquals("protein", NutritionCriteria.nutrient("Chất đạm"));
        assertEquals("fiber", NutritionCriteria.nutrient("Chất xơ"));
    }

    @Test
    void thresholdUsesReferenceValues() {
        NutritionCriteria criteria = NutritionCriteria.parse("giàu đạm trên 20g/100g");
        assertTrue(criteria.matches(22.5, null));
        assertFalse(criteria.matches(9.34, null));
    }
}
