package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.AgentState;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Khi khách chat ở trang chi tiết sản phẩm: hiểu "món này" là sản phẩm đang xem, và gắn khối
 * "dùng kèm" / "tương tự" ngay trên trang sản phẩm.
 */
@Service
class CurrentProductContext {
    /** Câu nói về "món này / sản phẩm này". */
    private static final Pattern THIS_PRODUCT = Pattern.compile(
            ".*\\b(mon nay|san pham nay|loai nay|cai nay|hang nay|this product|this item|this one)\\b.*");
    /** Hỏi món dùng kèm: "nấu cùng gì", "ăn kèm"… */
    private static final Pattern WANTS_BUNDLE = Pattern.compile(
            ".*\\b(kem|di kem|an kem|dung kem|nau cung|nau voi|an voi|uong voi|ket hop|pair|goes with|with it)\\b.*");
    /** Hỏi món tương tự / rẻ hơn. */
    private static final Pattern WANTS_SIMILAR = Pattern.compile(
            ".*\\b(thay the|tuong tu|giong|loai khac|hang khac|re hon|similar|alternative|instead|cheaper)\\b.*");
    /** Câu xin sản phẩm tương tự/thay thế (dù model phân loại là tìm kiếm), để không trả lại chính món đó. */
    private static final Pattern SIMILAR_REQUEST = Pattern.compile(
            ".*\\b(tuong tu|thay the|similar|alternatives?|substitutes?)\\b.*");
    /** Ý định có thể hiểu là hỏi về sản phẩm đang xem. */
    private static final Set<String> PRODUCT_SUBJECT_INTENTS = Set.of("ASK_PRODUCT_INFO", "CHECK_TIER_PRICE",
            "CHECK_STOCK_AVAILABILITY", "CHECK_MOQ_AND_SPEC", "CHECK_SHELF_LIFE", "GET_COMPLIANCE_DOCS",
            "RECOMMEND_SUBSTITUTE", "RECOMMEND_BUNDLE", "ADD_TO_CART", "SEARCH_PRODUCT");

    private final ProductSearchTool products;
    private final ProductFinder finder;
    private final PageWidgets widgets;
    private final ObjectMapper mapper;

    CurrentProductContext(ProductSearchTool products, ProductFinder finder, PageWidgets widgets, ObjectMapper mapper) {
        this.products = products;
        this.finder = finder;
        this.widgets = widgets;
        this.mapper = mapper;
    }

    /** Sản phẩm khách đang xem (state.currentProductId), hoặc null nếu không ở trang sản phẩm. */
    Map<String, Object> currentProduct(AgentState state, String locale) {
        if (state == null || !"product".equals(state.currentPage()) || state.currentProductId() == null) return null;
        try {
            List<Map<String, Object>> rows = products.byIds(List.of(UUID.fromString(state.currentProductId())), locale);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    /** Câu có chữ "tương tự / thay thế" thì thêm ý định RECOMMEND_SUBSTITUTE lên đầu. */
    Intent asSimilarRequest(Intent intent, String latest) {
        if (intent.intents().contains("RECOMMEND_SUBSTITUTE")
                || !SIMILAR_REQUEST.matcher(AgentRules.normalized(latest)).matches()) {
            return intent;
        }
        List<String> intents = new ArrayList<>(intent.intents());
        intents.add(0, "RECOMMEND_SUBSTITUTE");
        return new Intent(intents, intent.slots(), intent.requests(), intent.needsClarification(), intent.question());
    }

    /**
     * "Món này" (hoặc câu hỏi sản phẩm không nêu tên) nghĩa là sản phẩm đang xem: điền product_name để công cụ
     * tìm đúng món thay vì hỏi lại.
     *
     * @param current sản phẩm đang xem, hoặc null
     */
    Intent withCurrentProduct(Intent intent, String latest, Map<String, Object> current) {
        // Biết sản phẩm đang xem chưa đủ để suy ra số lượng hoặc quy cách còn thiếu.
        if (intent.needsClarification() && AgentRules.wantsQuickOrder(intent)) return intent;
        if (current == null || !(intent.slots() instanceof ObjectNode slots)) return intent;
        boolean productQuestion = intent.intents().stream().anyMatch(PRODUCT_SUBJECT_INTENTS::contains);
        boolean named = !AgentRules.slot(intent, "product_name").isBlank() || intent.slots().path("product_names").size() > 0;
        // Model đánh dấu refers_to_current_product khi khách nói "nó", "cái đang xem"...; regex là dự phòng.
        boolean thisProduct = intent.slots().path("refers_to_current_product").asBoolean(false)
                || THIS_PRODUCT.matcher(AgentRules.normalized(latest)).matches();
        if (!productQuestion || (named && !thisProduct)) return intent;
        String name = String.valueOf(current.get("name"));
        slots.put("product_name", name);
        slots.remove("product_names");
        for (JsonNode part : intent.requests()) {
            if (part instanceof ObjectNode request && (request.path("subject").isNull()
                    || request.path("subject").asString("").isBlank()
                    || THIS_PRODUCT.matcher(AgentRules.normalized(request.path("subject").asString(""))).matches())) {
                request.put("subject", name);
            }
        }
        return new Intent(intent.intents(), slots, intent.requests(), false, null);
    }

    /**
     * Khách hỏi món dùng kèm / món tương tự với sản phẩm đang xem → gắn khối gợi ý ngay trên trang (slot "product"),
     * bên cạnh câu trả lời trong khung chat. Danh sách lấy từ catalog thật.
     */
    void sendProductPageWidget(Intent intent, String latest, Map<String, Object> current, String locale,
            EventSink sink) throws IOException {
        if (current == null) return;
        String text = AgentRules.normalized(latest);
        boolean bundle = intent.intents().contains("RECOMMEND_BUNDLE") || WANTS_BUNDLE.matcher(text).matches();
        boolean similar = intent.intents().contains("RECOMMEND_SUBSTITUTE") || WANTS_SIMILAR.matcher(text).matches();
        if (!bundle && !similar) return;
        boolean en = "en".equals(locale);
        String name = String.valueOf(current.get("name"));
        Object currentId = current.get("productId");
        List<Map<String, Object>> rows;
        if (bundle) {
            String request = (en ? "Ingredients or products to use together with " : "Món hoặc nguyên liệu dùng kèm với ")
                    + name;
            Intent purpose = new Intent(List.of("RECOMMEND_BUNDLE"), mapper.createObjectNode().put("purpose", request),
                    mapper.createArrayNode(), false, null);
            rows = AgentRules.rows(finder.recommend(purpose, request, List.of(), null, locale));
        } else {
            rows = AgentRules.rows(products.similar(name, locale, 9));
        }
        List<Map<String, Object>> picked = rows.stream()
                .filter(row -> !Objects.equals(row.get("productId"), currentId)).limit(8).toList();
        if (picked.isEmpty()) return;
        widgets.sendProducts(sink, "product", picked,
                bundle ? (en ? "Goes well with this" : "Dùng kèm món này")
                        : (en ? "Similar options" : "Lựa chọn tương tự"),
                bundle ? (en ? "A few things customers usually pick up alongside " + name + "."
                        : "Mấy món thường lấy cùng " + name + ", bạn thêm nhanh vào giỏ nhé.")
                        : (en ? "Other choices close to " + name + "." : "Vài lựa chọn gần giống " + name + "."));
    }
}
