package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.event;

import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Khối A2UI do BE dựng sẵn rồi gắn vào một vị trí có sẵn trên trang thường (slot) thay vì trong khung chat.
 *
 * <p>Các slot FE hỗ trợ: {@code cart} (trang giỏ hàng), {@code product} (trang chi tiết sản phẩm),
 * {@code orders} (trang đơn hàng). Khối chỉ dùng widget trong catalog và dữ liệu thật, được kiểm tra bằng
 * A2uiValidator trước khi gửi; không hợp lệ thì bỏ qua (không gửi gì).</p>
 */
@Component
@Slf4j
class PageWidgets {
    private final A2uiValidator validator;
    private final AiPromptLibrary library;
    private final A2uiLayouts layouts;

    PageWidgets(A2uiValidator validator, AiPromptLibrary library, ObjectMapper mapper) {
        this.validator = validator;
        this.library = library;
        this.layouts = new A2uiLayouts(mapper);
    }

    /** Khối gợi ý sản phẩm: tiêu đề, một câu mô tả và dải sản phẩm cuộn ngang. */
    void sendProducts(EventSink sink, String slot, List<Map<String, Object>> products, String title,
            String description) throws IOException {
        send(sink, slot, Map.of("products", products), Map.of("/products", products.size()), List.of(
                Map.of("id", "root", "component", "Column", "children", List.of("title", "hint", "list")),
                Map.of("id", "title", "component", "Text", "variant", "h4", "text", title),
                Map.of("id", "hint", "component", "Text", "variant", "caption", "text", description),
                Map.of("id", "list", "component", "ProductCarousel", "items", Map.of("path", "/products"), "maxItems", 8)));
    }

    /**
     * Gửi CUSTOM {@code page_widget} với 3 message A2UI (tạo surface, dữ liệu, bố cục).
     *
     * @param lists số phần tử của từng danh sách trong dataModel, để validator kiểm tra binding
     */
    void send(EventSink sink, String slot, Map<String, Object> dataModel, Map<String, Integer> lists,
            List<Map<String, Object>> components) throws IOException {
        String surfaceId = AgUiEvents.newSurfaceId("chat");
        JsonNode layout = layouts.updateComponents(surfaceId, components);
        List<String> errors = validator.validate(layout, lists, false);
        if (!errors.isEmpty()) {
            log.info("Page widget rejected: {}", errors);
            return;
        }
        String catalogId = library.contract().path("catalogId").asString();
        sink.send(event("CUSTOM", "name", "page_widget", "value",
                Map.of("slot", slot, "messages", AgUiEvents.surfaceMessages(catalogId, surfaceId, dataModel, layout))));
    }
}
