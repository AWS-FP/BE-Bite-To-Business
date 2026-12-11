package com.se203730.mvc.generateuibe.features.ai.service.a2ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Ô nhập (TextField, ChoicePicker, CheckBox), checks và hàm {call, args} trong message A2UI. */
class A2uiValidatorFormTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static A2uiValidator validator;

    @BeforeAll
    static void setUp() {
        validator = new A2uiValidator(new AiPromptLibrary(MAPPER, Set.of("APPROVED")));
    }

    /** Bọc các component (không gồm root) vào Column root của surface chat. */
    private static List<String> validate(String components) {
        String json = """
                {"version":"v0.9","updateComponents":{"surfaceId":"chat-1","components":[%s]}}
                """.formatted(components);
        JsonNode message = MAPPER.readTree(json);
        return validator.validate(message, Map.of("/products", 2), false);
    }

    private static final String QUANTITY_FORM = """
            {"id":"root","component":"Column","children":["qty","add"]},
            {"id":"qty","component":"TextField","label":"Số lượng","variant":"number",
             "value":{"path":"/form/quantity"},
             "checks":[{"condition":{"call":"regex","args":{"value":{"path":"/form/quantity"},"pattern":"^[1-9][0-9]{0,4}$"}},
                        "message":"Nhập số lượng từ 1 trở lên"}]},
            {"id":"addLabel","component":"Text","text":"Thêm vào giỏ"},
            {"id":"add","component":"Button","child":"addLabel",
             "action":{"event":{"name":"add_to_cart","context":{
                 "productId":"6f1c2c8e-1111-4a1a-9c1c-000000000001","quantity":{"path":"/form/quantity"}}}}}
            """;

    @Test
    void acceptsQuantityFormWithCheckAndBoundAction() {
        assertEquals(List.of(), validate(QUANTITY_FORM));
    }

    @Test
    void rejectsInputWritingOutsideForm() {
        List<String> errors = validate("""
                {"id":"root","component":"Column","children":["qty"]},
                {"id":"qty","component":"TextField","label":"Tên","value":{"path":"/products"}}
                """);
        assertTrue(errors.stream().anyMatch(e -> e.contains("qty.value phải bind")), errors.toString());
    }

    @Test
    void formatCurrencyMustReadPriceFromDataModel() {
        String bound = """
                {"id":"root","component":"Text","text":{"call":"formatCurrency",
                 "args":{"value":{"path":"/products/0/listPrice"},"currency":"VND","decimals":0}}}
                """;
        assertEquals(List.of(), validate(bound));

        List<String> literal = validate("""
                {"id":"root","component":"Text","text":{"call":"formatCurrency",
                 "args":{"value":125000,"currency":"VND","decimals":0}}}
                """);
        assertTrue(literal.stream().anyMatch(e -> e.contains("phải bind giá")), literal.toString());

        List<String> missing = validate("""
                {"id":"root","component":"Text","text":{"call":"formatCurrency",
                 "args":{"value":{"path":"/products/5/listPrice"},"currency":"VND","decimals":0}}}
                """);
        assertTrue(missing.stream().anyMatch(e -> e.contains("không tồn tại")), missing.toString());
    }

    @Test
    void numericCannotCheckTypedInput() {
        List<String> errors = validate("""
                {"id":"root","component":"TextField","label":"Số lượng","value":{"path":"/form/quantity"},
                 "checks":[{"condition":{"call":"numeric","args":{"value":{"path":"/form/quantity"},"min":1}},
                            "message":"Nhập số lượng"}]}
                """);
        assertTrue(errors.stream().anyMatch(e -> e.contains("dùng regex")), errors.toString());
    }

    @Test
    void formatCurrencyNeedsZeroDecimals() {
        List<String> errors = validate("""
                {"id":"root","component":"Text","text":{"call":"formatCurrency",
                 "args":{"value":{"path":"/products/0/listPrice"},"currency":"VND"}}}
                """);
        assertTrue(errors.stream().anyMatch(e -> e.contains("decimals: 0")), errors.toString());
    }

    @Test
    void rejectsBlockedFunctions() {
        List<String> errors = validate("""
                {"id":"root","component":"Text","text":{"call":"openUrl","args":{"url":"https://example.com"}}}
                """);
        assertTrue(errors.stream().anyMatch(e -> e.contains("hàm không cho phép")), errors.toString());
    }

    @Test
    void acceptsChoicePickerOptions() {
        assertEquals(List.of(), validate("""
                {"id":"root","component":"ChoicePicker","label":"Quy cách",
                 "options":[{"label":"Thùng 24 lon","value":"case"},{"label":"Lốc 6 lon","value":"pack"}],
                 "value":{"path":"/form/packing"}}
                """));

        List<String> errors = validate("""
                {"id":"root","component":"ChoicePicker","label":"Quy cách",
                 "options":["Thùng","Lốc"],"value":{"path":"/form/packing"}}
                """);
        assertTrue(errors.stream().anyMatch(e -> e.contains("label và value")), errors.toString());
    }
}
