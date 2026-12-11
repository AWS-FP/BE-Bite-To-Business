package com.se203730.mvc.generateuibe.features.ai.service.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Lọc sản phẩm khách kiêng/dị ứng theo chữ trong tên, mô tả, thông số. */
class ProductExcludeMatchTest {
    private static final List<String> PORK = List.of("heo", "lợn", "pork");

    @Test
    void findsPorkInVietnameseAndEnglish() {
        assertTrue(ProductSearchTool.mentionsAny("Xúc xích heo xông khói 500g", PORK));
        assertTrue(ProductSearchTool.mentionsAny("Nước hầm xương lợn cô đặc", PORK));
        assertTrue(ProductSearchTool.mentionsAny("Smoked pork sausage", PORK));
        assertTrue(ProductSearchTool.mentionsAny("XÚC XÍCH HEO", PORK));
    }

    @Test
    void doesNotConfuseLonCanWithPig() {
        // "lợn" có dấu không được trùng "lon" (lon nước) sau khi bỏ dấu.
        assertFalse(ProductSearchTool.mentionsAny("Coca Cola lon 330ml", PORK));
        assertFalse(ProductSearchTool.mentionsAny("Mì cay Hàn Quốc vị hải sản", PORK));
    }

    @Test
    void matchesWholeWordsOnly() {
        assertFalse(ProductSearchTool.mentionsAny("Sốt Sriracha", List.of("rac")));
        assertTrue(ProductSearchTool.mentionsAny("Tôm sú đông lạnh", List.of("tôm", "shrimp")));
    }
}
