package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.AgentState;
import com.se203730.mvc.generateuibe.features.ai.service.context.ShoppingResponsePolicy;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tạo và gửi các event AG-UI về trình duyệt. Chỉ là hàm tiện ích (static), không giữ trạng thái.
 *
 * <p>Các loại event dùng trong dự án:</p>
 * <ul>
 *   <li>TEXT_MESSAGE_START / CONTENT / END: một tin nhắn chữ của trợ lý.</li>
 *   <li>CUSTOM name=a2ui: một khối giao diện A2UI (createSurface → updateDataModel → updateComponents).</li>
 *   <li>CUSTOM name=page_widget / quick_order / open_ai_page / a2ui_locales: việc riêng cho FE.</li>
 *   <li>STATE_SNAPSHOT: trạng thái ngắn hạn (kiểu hiển thị, từ khóa…) để FE gửi lại ở lượt sau.</li>
 * </ul>
 */
final class AgUiEvents {
    private AgUiEvents() {
    }

    /** Một event: {"type": type, key1: value1, key2: value2, ...}. */
    static Map<String, Object> event(String type, Object... pairs) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        for (int i = 0; i < pairs.length; i += 2) {
            event.put((String) pairs[i], pairs[i + 1]);
        }
        return event;
    }

    /** Id ngẫu nhiên cho một khối giao diện, ví dụ "chat-1a2b3c4d" hoặc "page-1a2b3c4d". */
    static String newSurfaceId(String mode) {
        return mode + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Gửi một tin nhắn chữ. Câu rỗng thì bỏ qua; câu lộ mã kỹ thuật thì thay bằng câu "không biết" an toàn. */
    static void sendText(EventSink sink, String text) throws IOException {
        if (text == null || text.isBlank()) {
            return;
        }
        if (ShoppingResponsePolicy.containsCode(text)) text = ShoppingResponsePolicy.unknown("vi");
        String messageId = UUID.randomUUID().toString();
        sink.send(event("TEXT_MESSAGE_START", "messageId", messageId, "role", "assistant"));
        sink.send(event("TEXT_MESSAGE_CONTENT", "messageId", messageId, "delta", text));
        sink.send(event("TEXT_MESSAGE_END", "messageId", messageId));
    }

    /**
     * Gửi một khối giao diện A2UI gồm 3 message: tạo surface, dữ liệu (do BE lấy từ DB), bố cục (components).
     *
     * @param catalogId id catalog component mà FE dùng để vẽ (lấy từ AiPromptLibrary.contract())
     */
    static void sendSurface(EventSink sink, String catalogId, String surfaceId, Map<String, Object> dataModel,
            JsonNode components) throws IOException {
        ((ObjectNode) components.path("updateComponents")).put("surfaceId", surfaceId);
        sink.send(event("CUSTOM", "name", "a2ui", "value", surfaceMessages(catalogId, surfaceId, dataModel, components)));
    }

    /** Ba message A2UI của một surface (dùng chung cho khối trong chat và khối gắn lên trang). */
    static List<Object> surfaceMessages(String catalogId, String surfaceId, Map<String, Object> dataModel,
            Object components) {
        Map<String, Object> create = Map.of("version", "v0.9", "createSurface",
                Map.of("surfaceId", surfaceId, "catalogId", catalogId));
        Map<String, Object> data = Map.of("version", "v0.9", "updateDataModel",
                Map.of("surfaceId", surfaceId, "path", "/", "value", dataModel));
        return List.of(create, data, components);
    }

    /** Gửi STATE_SNAPSHOT tối thiểu: ngôn ngữ, lựa chọn hiển thị cũ (nếu có) và ý định của lượt này. */
    static void sendSnapshot(EventSink sink, String locale, AgentState state, List<String> intents) throws IOException {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("locale", locale);
        if (state != null) {
            snapshot.put("view", state.view());
            snapshot.put("density", state.density());
            snapshot.put("lastQuery", state.lastQuery());
            snapshot.put("lastSort", state.lastSort());
        } else {
            snapshot.put("lastQuery", null);
            snapshot.put("lastSort", null);
        }
        snapshot.put("lastIntents", intents);
        sink.send(event("STATE_SNAPSHOT", "snapshot", snapshot));
    }

    /** Không tìm thấy sản phẩm nào: báo cho khách (câu riêng khi khách hỏi theo tiêu chí dinh dưỡng). */
    static void sendNoMatches(EventSink sink, String locale, boolean nutrition) throws IOException {
        boolean en = "en".equals(locale);
        sendText(sink, nutrition ? (en
                ? "No products have sufficient verified nutrition on the required basis to confirm this request. Missing values are unknown, not zero."
                : "Chưa có sản phẩm đủ số liệu dinh dưỡng đã đối chiếu nguồn, cùng cơ sở tính, để xác nhận đúng yêu cầu. Dữ liệu thiếu là chưa biết, không phải bằng 0.")
                : (en ? "No matching product was found in the catalog."
                : "Chưa tìm thấy sản phẩm phù hợp trong danh mục."));
        sendSnapshot(sink, locale, null, List.of("NO_MATCHES"));
    }
}
