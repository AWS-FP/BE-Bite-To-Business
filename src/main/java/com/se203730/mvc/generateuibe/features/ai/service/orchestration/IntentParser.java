package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.IntentCodes.*;

import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Chuyển JSON của model thành ba phần: ý định, thông tin chung và yêu cầu cho từng mặt hàng. */
final class IntentParser {
    private IntentParser() {}

    static Intent parse(JsonNode json, ObjectMapper mapper) {
        List<String> intents = knownIntents(json.path("intents"));
        ObjectNode slots = cleanSlots(json.path("slots"), mapper);
        ArrayNode requests = cleanRequests(json.path("requests"), intents, mapper);
        JsonNode question = json.path("clarification_question");
        return new Intent(intents, slots, requests, json.path("needs_clarification").asBoolean(false),
                question.isString() ? question.asString() : null);
    }

    /** Ngược lại với {@link #parse}: đổi ý định về JSON (tên trường như model trả) để đưa vào prompt bước sau. */
    static Map<String, Object> toJson(Intent intent) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("intents", intent.intents());
        value.put("slots", intent.slots());
        value.put("requests", intent.requests());
        value.put("needs_clarification", intent.needsClarification());
        value.put("clarification_question", intent.question());
        return value;
    }

    /** Chỉ giữ mã ý định đã biết; model trả toàn mã lạ thì coi là câu hỏi chính sách. */
    private static List<String> knownIntents(JsonNode codes) {
        List<String> intents = new ArrayList<>();
        for (JsonNode node : codes) {
            String code = node.asString("");
            boolean known = UI_INTENTS.contains(code) || NAVIGATE_PAGES.containsKey(code)
                    || UNSUPPORTED_INTENTS.contains(code) || POLICY_INTENTS.contains(code);
            if (known && !intents.contains(code)) intents.add(code);
        }
        if (intents.isEmpty() && !codes.isEmpty()) intents.add("INQUIRE_POLICY");
        return intents;
    }

    /** Chuẩn hóa tên món để tìm kiếm (gọn khoảng trắng, bỏ chữ "trái/quả" đứng đầu, tối đa 100 ký tự). */
    private static ObjectNode cleanSlots(JsonNode slots, ObjectMapper mapper) {
        if (!(slots instanceof ObjectNode source)) return mapper.createObjectNode();
        ObjectNode result = source.deepCopy();
        JsonNode name = source.path("product_name");
        if (name.isString()) result.put("product_name", ProductSearchTool.searchTerm(name.asString()));
        if (source.path("product_names").isArray()) {
            ArrayNode names = result.putArray("product_names");
            for (JsonNode value : source.path("product_names")) {
                if (value.isString()) names.add(ProductSearchTool.searchTerm(value.asString()));
            }
        }
        return result;
    }

    /** Giữ tối đa 6 yêu cầu nhỏ có ý định hợp lệ; chỉ giữ các trường đã biết, chuỗi tối đa 160 ký tự. */
    private static ArrayNode cleanRequests(JsonNode parts, List<String> intents, ObjectMapper mapper) {
        ArrayNode requests = mapper.createArrayNode();
        if (!parts.isArray()) return requests;
        for (JsonNode part : parts) {
            if (!part.isObject() || !intents.contains(part.path("intent").asString(""))) continue;
            ObjectNode item = requests.addObject();
            for (String key : List.of("intent", "subject", "constraint", "subject_source", "unit")) {
                JsonNode field = part.path(key);
                if (field.isString() && field.asString().length() <= 160) item.put(key, field.asString());
            }
            JsonNode quantity = part.path("quantity");
            if (quantity.isNumber() && quantity.decimalValue().signum() > 0) item.set("quantity", quantity);
            if (requests.size() == 6) break;
        }
        return requests;
    }
}
