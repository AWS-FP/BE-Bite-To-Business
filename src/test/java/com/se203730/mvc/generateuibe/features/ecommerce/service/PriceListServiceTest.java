package com.se203730.mvc.generateuibe.features.ecommerce.service;
import com.se203730.mvc.generateuibe.features.ecommerce.entity.Product;
import com.se203730.mvc.generateuibe.features.ecommerce.entity.ProductPrice;
import com.se203730.mvc.generateuibe.features.ecommerce.entity.ProductPriceTier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class PriceListServiceTest {
    @Test void rendersFreshVietnamesePricesAndStoredTiers() throws Exception {
        Product product = new Product();
        ReflectionTestUtils.setField(product, "sku", "TEST-01");
        ReflectionTestUtils.setField(product, "nameVi", "Trứng gà tươi");
        ReflectionTestUtils.setField(product, "unitCode", "BOX");
        ReflectionTestUtils.setField(product, "minOrderQuantity", new BigDecimal("2"));
        ReflectionTestUtils.setField(product, "vatRate", new BigDecimal("5"));
        ProductPrice price = new ProductPrice();
        ReflectionTestUtils.setField(price, "listPrice", new BigDecimal("100000"));
        ProductPriceTier tier = new ProductPriceTier();
        ReflectionTestUtils.setField(tier, "minQuantity", new BigDecimal("10"));
        ReflectionTestUtils.setField(tier, "unitPrice", new BigDecimal("90000"));
        PriceListPdfRenderer renderer = new PriceListPdfRenderer();
        byte[] sample = renderer.render(List.of(new PriceListService.Item(product, "Thực phẩm tươi", price, List.of(tier))));
        String first = extract(sample);
        assertTrue(first.contains("Trứng gà tươi"));
        assertTrue(first.contains("Thực phẩm tươi"));
        assertTrue(first.contains("VAT: 5%"));
        assertTrue(first.contains("Từ 10: 90.000 VND"));
        ReflectionTestUtils.setField(price, "listPrice", new BigDecimal("120000"));
        String second = extract(renderer.render(List.of(new PriceListService.Item(product, "Thực phẩm tươi", price, List.of()))));
        assertTrue(second.contains("120.000 VND"));
        assertTrue(second.contains("Chưa có bậc giá sỉ."));
        assertFalse(second.contains("Từ 10: 90.000 VND"));
    }
    private String extract(byte[] data) throws Exception {
        try (var document = Loader.loadPDF(data)) { return new PDFTextStripper().getText(document); }
    }
}
