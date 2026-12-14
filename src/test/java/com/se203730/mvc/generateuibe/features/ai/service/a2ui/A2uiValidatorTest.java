package com.se203730.mvc.generateuibe.features.ai.service.a2ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Giao diện do AI sinh ra phải đúng catalog trước khi gửi xuống trình duyệt. */
class A2uiValidatorTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final A2uiValidator VALIDATOR = new A2uiValidator(new AiPromptLibrary(MAPPER, Set.of("APPROVED")));

    /** Bọc các component (sau root) vào một khối chat. */
    private static List<String> validate(String components) {
        String json = """
                {"version":"v0.9","updateComponents":{"surfaceId":"chat-1","components":[
                  {"id":"root","component":"Column","children":["main"]},%s]}}
                """.formatted(components);
        return VALIDATOR.validate(MAPPER.readTree(json), Map.of("/products", 2), false);
    }

    @Test
    void productListBoundToRealDataIsValid() {
        assertEquals(List.of(), validate("""
                {"id":"main","component":"ProductList","items":{"path":"/products"}}"""));
    }

    @Test
    void unknownComponentIsRejected() {
        assertFalse(validate("""
                {"id":"main","component":"FancyWidget"}""").isEmpty());
    }

    @Test
    void writtenPricesAreRejected() {
        // Giá phải lấy từ data model, model không được tự ghi số tiền vào chữ.
        assertFalse(validate("""
                {"id":"main","component":"Text","text":"Chỉ 50.000đ hôm nay"}""").isEmpty());
    }
}
