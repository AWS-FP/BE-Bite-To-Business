package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Mô tả catalog component A2UI cho model đọc trong prompt.
 * Lấy từ cùng schema mà A2uiValidator dùng để kiểm tra, nên prompt và luật kiểm tra không bị lệch nhau.
 */
final class CatalogGuide {
    private CatalogGuide() {
    }

    /**
     * Catalog rút gọn cho một chế độ.
     *
     * @param mode "chat" (khối trong khung chat) hoặc "page" (cả trang /ai)
     */
    static ObjectNode forMode(AiPromptLibrary library, ObjectMapper mapper, String mode) {
        JsonNode contract = library.contract();
        ObjectNode catalog = mapper.createObjectNode();
        catalog.set("components", components(library, mapper, mode));
        catalog.set("functions", functions(library, mapper));
        catalog.set("actions", contract.path("actions"));
        if ("page".equals(mode)) {
            catalog.set("dataModel", contract.path("dataModel"));
        }
        catalog.set("limits", contract.path("modes").path(mode));
        if ("chat".equals(mode)) {
            catalog.set("bindablePaths", contract.path("dataModel").path("bindablePaths"));
        }
        return catalog;
    }

    /** Từng component: mô tả, thuộc tính và thuộc tính bắt buộc. */
    private static ObjectNode components(AiPromptLibrary library, ObjectMapper mapper, String mode) {
        ObjectNode guide = mapper.createObjectNode();
        for (Map.Entry<String, JsonNode> entry : library.catalogSchema().path("components").properties()) {
            if (!library.allowsComponent(mode, entry.getKey())) continue;
            ObjectNode component = guide.putObject(entry.getKey());
            component.set("description", library.contract().path("components").path(entry.getKey()));
            ObjectNode props = component.putObject("properties");
            var required = component.putArray("required");
            for (JsonNode part : entry.getValue().path("allOf")) {
                for (Map.Entry<String, JsonNode> property : part.path("properties").properties()) {
                    if (!"component".equals(property.getKey())) props.set(property.getKey(), property.getValue());
                }
                part.path("required").forEach(field -> {
                    if (!"component".equals(field.asString())) required.add(field.asString());
                });
            }
        }
        return guide;
    }

    /** Hàm model được gọi trong JSON ({call, args}): mô tả, tham số và kiểu trả về. */
    private static ObjectNode functions(AiPromptLibrary library, ObjectMapper mapper) {
        ObjectNode guide = mapper.createObjectNode();
        for (Map.Entry<String, JsonNode> entry : library.catalogSchema().path("functions").properties()) {
            JsonNode args = entry.getValue().path("properties").path("args");
            ObjectNode function = guide.putObject(entry.getKey());
            function.set("description", entry.getValue().path("description"));
            function.set("args", args.path("properties"));
            function.set("required", args.path("required"));
            function.set("returns", entry.getValue().path("properties").path("returnType").path("const"));
        }
        return guide;
    }
}
