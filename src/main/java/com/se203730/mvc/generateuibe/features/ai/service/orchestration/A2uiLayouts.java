package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.service.tools.PageDataTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool.SearchResult;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Dựng các bố cục có sẵn và kiểm tra nội dung trang. Không gọi Bedrock hay cơ sở dữ liệu. */
final class A2uiLayouts {
    private final ObjectMapper mapper;

    A2uiLayouts(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    // Simple quantity questions need one interactive control, with no second model call.
    static String shoppingWidget(Intent intent) {
        if (intent.intents().isEmpty() || !intent.intents().stream().allMatch(code ->
                code.equals("CHECK_TIER_PRICE") || code.equals("CHECK_MOQ_AND_SPEC") || code.equals("CHECK_STOCK_AVAILABILITY"))) return null;
        return intent.intents().equals(List.of("CHECK_STOCK_AVAILABILITY")) && !intent.slots().hasNonNull("quantity")
                ? "StockCoverage" : "PurchasePlanner";
    }

    // Prefill only a quantity present in the current question with the matching selling unit.
    // This affects the local estimate only. The cart never reads previewQuantity.
    static Map<String, Object> previewData(Map<String, Object> data, Intent intent, String latest) {
        JsonNode quantity = intent.slots().path("quantity");
        if (!"PurchasePlanner".equals(shoppingWidget(intent)) || !quantity.isNumber()
                || quantity.asDouble() <= 0 || quantity.asDouble() > 1_000_000
                || !(data.get("products") instanceof List<?> rows)) return data;
        String unit = AgentRules.normalized(AgentRules.slot(intent, "unit"));
        if (unit.isBlank()) return data;
        var matcher = Pattern.compile("(?<![\\d.,])(\\d{1,7}(?:[.,]\\d{1,3})?)\\s*([\\p{L}]+)").matcher(latest);
        boolean confirmed = false;
        while (matcher.find()) {
            if (AgentRules.normalized(matcher.group(2)).equals(unit)
                    && new BigDecimal(matcher.group(1).replace(',', '.')).compareTo(quantity.decimalValue()) == 0) {
                confirmed = true;
                break;
            }
        }
        if (!confirmed) return data;

        Map<String, Object> preview = new LinkedHashMap<>(data);
        List<Object> products = new ArrayList<>();
        for (Object row : rows) {
            if (row instanceof Map<?, ?> product && matchesUnit(unit, String.valueOf(product.get("unitCode")))) {
                Map<Object, Object> copy = new LinkedHashMap<>(product);
                copy.put("previewQuantity", quantity.decimalValue());
                products.add(copy);
            } else {
                products.add(row);
            }
        }
        preview.put("products", products);
        return preview;
    }

    private static boolean matchesUnit(String unit, String code) {
        String english = AgentRules.unitLabel(code, true);
        return unit.equals(AgentRules.normalized(AgentRules.unitLabel(code, false)))
                || unit.equals(english) || unit.equals(english + ("BOX".equals(code) ? "es" : "s"));
    }

    JsonNode shoppingLayout(String widget, String surfaceId) {
        return updateComponents(surfaceId, List.of(Map.of("id", "root", "component", widget,
                "items", Map.of("path", "/products"))));
    }

    /** Bố cục cố định khi model lỗi hoặc sai schema hai lần; không phụ thuộc AI. */
    JsonNode defaultChatLayout(SearchResult result, String surfaceId) {
        List<Map<String, Object>> components = new ArrayList<>();
        if (result.resultCount() == 0) {
            components.add(Map.of("id", "root", "component", "Column", "children", List.of("empty")));
            components.add(Map.of("id", "empty", "component", "Notice", "tone", "empty", "text",
                    "Chưa có sản phẩm phù hợp. Bạn thử từ khóa khác nhé."));
        } else {
            components.add(Map.of("id", "root", "component", "Column", "children", List.of("title", "results")));
            components.add(Map.of("id", "title", "component", "Text", "variant", "h3", "text",
                    result.query() == null ? "Sản phẩm" : (Object) Map.of("path", "/query/text")));
            components.add(Map.of("id", "results", "component", "ProductList", "items", Map.of("path", "/products"),
                    "maxItems", 20));
        }
        return updateComponents(surfaceId, components);
    }

    /** Surface chỉ có một nút open_page tới trang có sẵn (giỏ, đơn hàng, hồ sơ); dựng cố định, không qua model. */
    JsonNode navigateLayout(String page, String locale) {
        boolean en = "en".equals(locale);
        String label = switch (page) {
            case "cart" -> en ? "Open cart" : "Mở giỏ hàng";
            case "orders" -> en ? "View my orders" : "Xem đơn hàng của tôi";
            case "profile" -> en ? "Open profile" : "Mở hồ sơ";
            default -> en ? "Browse products" : "Xem sản phẩm";
        };
        List<Map<String, Object>> components = List.of(
                Map.of("id", "root", "component", "Column", "children", List.of("open-btn")),
                Map.of("id", "open-btn", "component", "Button", "child", "open-label", "variant", "primary", "action",
                        Map.of("event", Map.of("name", "open_page", "context", Map.of("page", page)))),
                Map.of("id", "open-label", "component", "Text", "text", label));
        return updateComponents(null, components);
    }

    /** Gói danh sách component thành message A2UI v0.9 updateComponents. */
    JsonNode updateComponents(String surfaceId, List<Map<String, Object>> components) {
        ObjectNode message = mapper.createObjectNode();
        message.put("version", "v0.9");
        ObjectNode update = message.putObject("updateComponents");
        update.put("surfaceId", surfaceId);
        update.set("components", mapper.valueToTree(components));
        return message;
    }

    List<String> pageRelevanceErrors(JsonNode message, PageDataTool.PageData data) {
        List<String> errors = new ArrayList<>();
        if (message == null || !Boolean.TRUE.equals(data.summary().get("focused"))) return errors;
        @SuppressWarnings("unchecked")
        List<String> topics = (List<String>) data.summary().getOrDefault("infoTopics", List.of());
        boolean nutritionShown = false;
        boolean tableShown = false;
        for (JsonNode component : message.path("updateComponents").path("components")) {
            if ("ProductTable".equals(component.path("component").asString())) tableShown = true;
            if ("NutritionTable".equals(component.path("component").asString())) nutritionShown = true;
            if ("ProductFacts".equals(component.path("component").asString())) {
                for (JsonNode topic : component.path("sections")) {
                    if (!topics.contains(topic.asString())) errors.add("ProductFacts may only use these sections: " + topics);
                    if ("nutrition".equals(topic.asString())) nutritionShown = true;
                }
            }
        }
        if (topics.contains("nutrition") && data.lists().getOrDefault("/products", 0) > 0 && !nutritionShown) {
            errors.add("Nutrition requires NutritionTable or ProductFacts with the nutrition section. Show missing evidence explicitly.");
        }
        if (Boolean.TRUE.equals(data.summary().get("comparison")) && !tableShown) errors.add("Include ProductTable for a table request.");
        return errors;
    }

    /** Trang mặc định khi model lỗi hoặc sai schema hai lần; chỉ dùng danh sách có dữ liệu. */
    JsonNode defaultPageLayout(PageDataTool.PageData data, String latest, String surfaceId) {
        if (Boolean.TRUE.equals(data.summary().get("focused"))) {
            return focusedFallback(data, latest, surfaceId);
        }
        boolean en = "en".equals(data.summary().get("locale"));
        List<Map<String, Object>> components = new ArrayList<>();
        List<String> sections = new ArrayList<>(List.of("header"));
        components.add(Map.of("id", "header", "component", "PageHeader", "title", data.query() == null
                ? (en ? "Shopping picks" : "Gợi ý mua sắm")
                : (en ? "Results for “" : "Kết quả cho “") + data.query() + "”"));
        Map<String, Integer> lists = data.lists();
        // Trang dự phòng vẫn có khối trưng bày từ thói quen (dành cho bạn / vừa xem) để không chỉ là một lưới.
        String showcase = lists.getOrDefault("/forYou", 0) > 0 ? "/forYou"
                : lists.getOrDefault("/recentlyViewed", 0) > 0 ? "/recentlyViewed" : null;
        if (showcase != null && data.query() == null) {
            sections.add("showcase");
            components.add(Map.of("id", "showcase", "component", "ProductShowcase", "items", Map.of("path", showcase),
                    "title", "/forYou".equals(showcase) ? (en ? "You may also like" : "Có thể bạn sẽ thích")
                            : (en ? "Continue where you left off" : "Xem tiếp sản phẩm bạn quan tâm"),
                    "maxItems", 5));
        }
        if (lists.getOrDefault("/products", 0) > 0) {
            sections.add("main");
            components.add(Map.of("id", "main", "component", "Section", "title", en ? "Matching products" : "Sản phẩm phù hợp", "variant",
                    "highlight", "child", "main-grid"));
            components.add(Map.of("id", "main-grid", "component", "ProductGrid", "items",
                    Map.of("path", "/products"), "columns", 3));
        } else if (data.query() != null) {
            sections.add("empty");
            components.add(Map.of("id", "empty", "component", "Notice", "tone", "empty", "text",
                    en ? "Nothing matches yet. Have a look at the categories below."
                            : "Chưa có sản phẩm khớp yêu cầu. Bạn xem thử các nhóm hàng bên dưới."));
        }
        String side = lists.getOrDefault("/favorites", 0) > 0 ? "/favorites"
                : lists.getOrDefault("/home/bestSelling", 0) > 0 ? "/home/bestSelling" : null;
        if (side != null) {
            sections.add("side");
            components.add(Map.of("id", "side", "component", "Section", "title",
                    "/favorites".equals(side) ? (en ? "Saved for later" : "Sản phẩm bạn đã lưu")
                            : (en ? "Best sellers" : "Bán chạy"), "child", "side-row"));
            components.add(Map.of("id", "side-row", "component", "ProductCarousel", "items", Map.of("path", side)));
        }
        if (lists.getOrDefault("/categories", 0) > 0) {
            sections.add("cats");
            components.add(Map.of("id", "cats", "component", "Section", "title", en ? "Categories" : "Nhóm hàng", "variant", "card",
                    "child", "cat-grid"));
            components.add(Map.of("id", "cat-grid", "component", "CategoryGrid", "items",
                    Map.of("path", "/categories")));
        }
        components.add(0, Map.of("id", "root", "component", "Column", "children", sections));
        return updateComponents(surfaceId, components);
    }

    /** A model failure retains the question and relevant facts instead of turning into a generic homepage. */
    private JsonNode focusedFallback(PageDataTool.PageData data, String latest, String surfaceId) {
        boolean en = "en".equals(data.summary().get("locale"));
        @SuppressWarnings("unchecked")
        List<String> topics = (List<String>) data.summary().getOrDefault("infoTopics", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.dataModel().getOrDefault("products", List.of());
        List<Map<String, Object>> components = new ArrayList<>();
        List<String> children = new ArrayList<>(List.of("header"));
        components.add(Map.of("id", "header", "component", "PageHeader", "title",
                latest.substring(0, Math.min(latest.length(), 240))));
        if (rows.isEmpty()) {
            children.add("empty");
            components.add(Map.of("id", "empty", "component", "Notice", "tone", "empty", "text", en
                    ? "The catalog does not have enough matching information. Please specify the food, meal or dietary preference."
                    : "Danh mục chưa có đủ thông tin khớp yêu cầu. Bạn cho biết thêm món ăn, bữa ăn hoặc tiêu chí dinh dưỡng nhé."));
        } else {
            children.add("main");
            components.add(Map.of("id", "main", "component", "Section", "title", en ? "Matching products" : "Sản phẩm theo yêu cầu",
                    "variant", "highlight", "child", "results"));
            boolean comparison = Boolean.TRUE.equals(data.summary().get("comparison"));
            components.add(comparison
                    ? Map.of("id", "results", "component", "ProductTable", "items", Map.of("path", "/products"),
                            "columns", List.of("name", "spec", "price", "priceTiers", "stock"))
                    : Map.of("id", "results", "component", "ProductList", "items", Map.of("path", "/products"), "maxItems", 8));
            if (topics.contains("nutrition")) {
                if (comparison) children.add(1, "nutrition-section");
                else children.add("nutrition-section");
                components.add(Map.of("id", "nutrition-section", "component", "Section", "title",
                        en ? "Nutrition from product records" : "Dinh dưỡng từ thông tin sản phẩm", "child", "nutrition"));
                components.add(Map.of("id", "nutrition", "component", "NutritionTable", "items", Map.of("path", "/products")));
            }
            // So sánh: bảng đã đủ, không thêm lưới mô tả dài từng món (làm lệch bố cục, che mất phần so sánh).
            List<String> factTopics = comparison
                    ? topics.stream().filter(topic -> !"nutrition".equals(topic) && !"description".equals(topic)).toList()
                    : topics;
            if (!factTopics.isEmpty()) {
                children.add("facts-section");
                components.add(Map.of("id", "facts-section", "component", "Section", "title",
                        en ? "Relevant product details" : "Thông tin liên quan", "child", "facts-grid"));
                List<String> facts = new ArrayList<>();
                for (int i = 0; i < Math.min(rows.size(), 3); i++) {
                    facts.add("facts-" + i);
                    components.add(Map.of("id", "facts-" + i, "component", "ProductFacts", "product", Map.of("path", "/products/" + i),
                            "sections", factTopics, "showProduct", true));
                }
                components.add(Map.of("id", "facts-grid", "component", "LayoutGrid", "layout",
                        facts.size() == 3 ? "thirds" : "equal", "children", facts));
            }
        }
        components.add(0, Map.of("id", "root", "component", "Column", "children", children));
        return updateComponents(surfaceId, components);
    }
}
