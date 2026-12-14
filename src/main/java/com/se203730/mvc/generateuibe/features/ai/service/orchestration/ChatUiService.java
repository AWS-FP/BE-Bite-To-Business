package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.event;
import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.sendText;

import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient.ModelReply;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.AgentState;
import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService.UiProfile;
import com.se203730.mvc.generateuibe.features.ai.service.tools.NutritionCriteria;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool.SearchResult;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductKnowledgeService.AttributeQuery;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Trả lời trong khung chat kèm khối sản phẩm (danh sách hoặc dải cuộn).
 *
 * <p>Các bước:</p>
 * <ol>
 *   <li>Xác định từ khóa (từ ý định, hoặc dùng lại từ khóa lượt trước khi khách chỉ đổi kiểu hiển thị).</li>
 *   <li>Tìm sản phẩm thật ({@link ProductFinder}).</li>
 *   <li>Cho model chọn bố cục khối (chỉ thấy tóm tắt, không thấy giá), kiểm tra bằng A2uiValidator; sai thì sửa
 *       một lần, vẫn sai thì dùng bố cục mặc định.</li>
 *   <li>Gửi câu trả lời chữ, khối giao diện và STATE_SNAPSHOT (FE gửi lại ở lượt sau để nhớ từ khóa, kiểu hiển thị).</li>
 * </ol>
 */
@Service
@Slf4j
class ChatUiService {
    /** Số ví dụ mẫu đưa vào prompt cho model tham khảo. */
    private static final int UI_EXAMPLES = 4;

    private final ProductFinder finder;
    private final ProductSearchTool products;
    private final AnswerComposer answers;
    private final A2uiValidator validator;
    private final AiPromptLibrary library;
    private final ModelGateway model;
    private final ObjectMapper mapper;
    private final A2uiLayouts layouts;

    ChatUiService(ProductFinder finder, ProductSearchTool products, AnswerComposer answers, A2uiValidator validator,
            AiPromptLibrary library, ModelGateway model, ObjectMapper mapper) {
        this.finder = finder;
        this.products = products;
        this.answers = answers;
        this.validator = validator;
        this.library = library;
        this.model = model;
        this.mapper = mapper;
        this.layouts = new A2uiLayouts(mapper);
    }

    void reply(Intent intent, String latest, String history, AgentState state, String locale, UiProfile profile,
            EventSink sink) throws IOException {
        // 1. Từ khóa: danh sách tên món, hoặc một tên món.
        List<String> keywords = new ArrayList<>();
        intent.slots().path("product_names").forEach(node -> keywords.add(node.asString("")));
        if (keywords.stream().allMatch(String::isBlank)) {
            keywords.clear();
            String name = AgentRules.slot(intent, "product_name");
            if (!name.isBlank()) keywords.add(name);
        }
        // Khách chỉ đổi kiểu hiển thị ("xem dạng bảng"): dùng lại từ khóa và cách sắp xếp lượt trước.
        boolean reuseLast = intent.intents().contains("CHANGE_UI_PREFERENCE") && keywords.isEmpty()
                && state != null && state.lastQuery() != null && !state.lastQuery().isBlank()
                && !intent.needsClarification();
        if (reuseLast) keywords.add(state.lastQuery());
        String sort = AgentRules.effectiveSort(intent, latest);
        if (sort.isBlank() && reuseLast) sort = state.lastSort();

        // 2. Tìm sản phẩm.
        boolean browseNewest = keywords.isEmpty() && Set.of("newest", "price_asc", "most_reviewed").contains(sort);
        AttributeQuery attributes = AgentRules.attributes(intent, keywords);
        String question = intent.question();
        SearchResult result;
        if (NutritionCriteria.parse(latest).active()) {
            result = products.searchNutrition(latest, keywords, locale);
        } else if (finder.needsRecommendation(intent, latest)) {
            result = finder.recommend(intent, latest, keywords, attributes, locale);
        } else if (keywords.isEmpty() && !browseNewest && attributes == null) {
            result = products.empty();
            if (question == null || question.isBlank()) {
                question = "en".equals(locale) ? "Which product are you looking for?" : "Bạn đang tìm sản phẩm nào?";
            }
        } else {
            result = finder.find(intent, keywords, attributes, sort, locale, browseNewest ? 8 : 12);
        }

        String fallbackNote = AgentRules.fallbackNote(result);
        result = finder.withNeeds(result, intent, locale);
        String needsNote = String.join(" ", Stream.of(fallbackNote, AgentRules.needsNote(result, intent, locale))
                .filter(note -> !note.isBlank()).toList());
        boolean grounded = AgentRules.wantsGroundedAnswer(intent, latest);
        if (result.resultCount() == 0) {
            replyWithoutProducts(intent, latest, history, locale, keywords, grounded, sink);
            return;
        }

        // 3. Bố cục khối sản phẩm.
        Map<String, Object> preference = AgentRules.preference(intent, state);
        String surfaceId = AgUiEvents.newSurfaceId("chat");
        Intent shown = new Intent(intent.intents(), intent.slots(), intent.requests(), false, null);
        String profilePrompt = profile.personalized() ? model.json(profile.toPrompt(Map.of())) : "null";
        JsonNode components = generateComponents(shown, latest, result, preference, profilePrompt, surfaceId);

        // 4. Câu trả lời chữ: câu nhiều ý/hỏi thông tin thì trả lời bằng dữ liệu thật (facts, đánh giá, chính sách).
        String text = null;
        if (grounded) {
            SearchResult withFacts = intent.intents().contains("ASK_PRODUCT_INFO") ? result
                    : products.withFacts(result, locale, 6);
            text = answers.compose(latest, history, locale, AgentRules.rows(withFacts),
                    AgentRules.wantsReviews(intent, latest)).orElse(null);
        }
        String reply = text != null ? text : AgentRules.summaryText(result, shown.question(), locale);
        sendText(sink, needsNote.isBlank() ? reply : reply + "\n\n" + needsNote);
        AgUiEvents.sendSurface(sink, catalogId(), surfaceId, result.dataModel(), components);

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("locale", locale);
        snapshot.put("view", preference.get("view"));
        snapshot.put("density", preference.get("density"));
        snapshot.put("lastQuery", result.query());
        snapshot.put("lastSort", ((Map<?, ?>) result.dataModel().get("query")).get("sort"));
        snapshot.put("lastIntents", intent.intents());
        sink.send(event("STATE_SNAPSHOT", "snapshot", snapshot));
    }

    /** Không có sản phẩm nào: giải thích lý do, trả lời phần chính sách nếu có, hoặc gợi ý món gần giống. */
    private void replyWithoutProducts(Intent intent, String latest, String history, String locale,
            List<String> keywords, boolean grounded, EventSink sink) throws IOException {
        if (!AgentRules.excludes(intent).isEmpty()) {
            String excluded = String.join(", ", AgentRules.excludes(intent));
            sendText(sink, "en".equals(locale)
                    ? "Every product I found mentions " + excluded + ", so I left them all out. Try another ingredient group?"
                    : "Các sản phẩm mình tìm được đều có ghi " + excluded + " nên mình đã bỏ hết. Bạn thử nhóm nguyên liệu khác nhé?");
            return;
        }
        // Câu còn ý chính sách (giao hàng, thanh toán…): vẫn trả lời các ý đó.
        Optional<String> reply = grounded && intent.intents().stream().anyMatch(IntentCodes.POLICY_INTENTS::contains)
                ? answers.compose(latest, history, locale, List.of(), false) : Optional.empty();
        boolean nutrition = NutritionCriteria.parse(latest).active();
        if (reply.isPresent()) {
            sendText(sink, reply.get());
        } else if (nutrition || !suggestAlternatives(keywords, locale, sink)) {
            AgUiEvents.sendNoMatches(sink, locale, nutrition);
        }
    }

    /** Gợi ý món tương tự khi không có đúng món khách tìm; trả về false nếu cũng không có gì gần giống. */
    boolean suggestAlternatives(List<String> keywords, String locale, EventSink sink) throws IOException {
        SearchResult similar = finder.alternatives(keywords, locale);
        if (similar.resultCount() == 0) return false;
        String wanted = keywords.isEmpty() ? "" : keywords.get(0);
        sendText(sink, "en".equals(locale)
                ? "We don't carry \"" + wanted + "\" yet. Here are similar products you might like:"
                : "Hiện chưa có \"" + wanted + "\". Bạn tham khảo các sản phẩm tương tự nhé:");
        String surfaceId = AgUiEvents.newSurfaceId("chat");
        AgUiEvents.sendSurface(sink, catalogId(), surfaceId, similar.dataModel(), layouts.defaultChatLayout(similar, surfaceId));
        return true;
    }

    /** Khối danh sách sản phẩm mặc định (không qua model). */
    void sendDefaultList(SearchResult result, EventSink sink) throws IOException {
        String surfaceId = AgUiEvents.newSurfaceId("chat");
        AgUiEvents.sendSurface(sink, catalogId(), surfaceId, result.dataModel(), layouts.defaultChatLayout(result, surfaceId));
    }

    /**
     * Cho model sinh updateComponents cho khối chat. Model chỉ thấy tóm tắt không có giá; kết quả phải qua
     * A2uiValidator. Sai thì gửi danh sách lỗi để model sửa đúng 1 lần, sau đó dùng bố cục mặc định.
     */
    private JsonNode generateComponents(Intent intent, String latest, SearchResult result,
            Map<String, Object> preference, String profilePrompt, String surfaceId) {
        String system = systemPrompt(intent, result.resultCount(), !preference.isEmpty());
        String user = "<latest_message>\n" + latest + "\n</latest_message>\n<intent>\n" + model.json(IntentParser.toJson(intent))
                + "\n</intent>\n<data_model_summary>\n" + model.json(result.summary()) + "\n</data_model_summary>\n"
                + "<ui_preference>\n" + (preference.isEmpty() ? "null" : model.json(preference)) + "\n</ui_preference>\n"
                + "<ui_profile>\n" + profilePrompt + "\n</ui_profile>\n"
                + "<surface_id>" + surfaceId + "</surface_id>";
        String prompt = user;
        for (int attempt = 1; attempt <= 2; attempt++) {
            ModelReply reply;
            try {
                reply = model.call(system, prompt, 1500, 0.2F, "UI");
            } catch (RuntimeException exception) {
                return layouts.defaultChatLayout(result, surfaceId);
            }
            JsonNode message = model.parseJson(reply.text());
            if (message != null && message.path("updateComponents").isObject()) {
                ((ObjectNode) message.path("updateComponents")).put("surfaceId", surfaceId);
            }
            List<String> errors = validator.validate(message, result.resultCount());
            if (message != null) {
                for (JsonNode component : message.path("updateComponents").path("components")) {
                    if ("ProductTable".equals(component.path("component").asString())) {
                        errors.add("Chat dùng ProductList hoặc ProductCarousel. Bảng so sánh được mở ở trang AI riêng.");
                    }
                }
            }
            if (errors.isEmpty()) {
                model.record(reply, "SUCCEEDED", null);
                return message;
            }
            model.record(reply, "FAILED", "UI_INVALID");
            log.info("A2UI validation failed (attempt {}): {}", attempt, errors);
            prompt = user + "\n\nKết quả trước của bạn chưa hợp lệ:\n- "
                    + String.join("\n- ", errors.subList(0, Math.min(errors.size(), 10)))
                    + "\nHãy sửa và trả lại đúng một JSON updateComponents.";
        }
        return layouts.defaultChatLayout(result, surfaceId);
    }

    /** System prompt cho khối chat: luật chung + prompts/ui.md + catalog + vài ví dụ mẫu gần với câu hỏi. */
    private String systemPrompt(Intent intent, int resultCount, boolean hasPreference) {
        StringBuilder system = new StringBuilder()
                .append(library.systemPrompt()).append("\n\n")
                .append(library.uiPrompt()).append("\n\n<catalog>\n")
                .append(model.json(CatalogGuide.forMode(library, mapper, "chat"))).append("\n</catalog>\n")
                .append("Chat hẹp dùng ProductList hoặc ProductCarousel. Không dùng ProductTable. "
                        + "Giữ số kết quả đã tìm, không tự cắt xuống hai sản phẩm nếu khách không yêu cầu. "
                        + "Khi /query/sort là most_reviewed hoặc price_asc, dữ liệu đã xếp thứ tự đúng, không hỏi lại tên món.");
        List<JsonNode> examples = library.pickUiExamples(intent.intents(), resultCount, hasPreference, UI_EXAMPLES);
        if (!examples.isEmpty()) {
            system.append("\n# Ví dụ tham khảo (tên sản phẩm là giả lập)\n");
        }
        int index = 1;
        for (JsonNode example : examples) {
            system.append("\n## Ví dụ ").append(index++).append("\n<latest_message>")
                    .append(example.path("input").asString()).append("</latest_message>\n<intent>")
                    .append(model.json(example.path("intent"))).append("</intent>\n<data_model_summary>")
                    .append(model.json(example.path("data_model_summary"))).append("</data_model_summary>\n<ui_preference>")
                    .append(model.json(example.path("ui_preference"))).append("</ui_preference>\nKết quả:\n")
                    .append(model.json(example.path("output"))).append("\n");
        }
        return system.toString();
    }

    private String catalogId() {
        return library.contract().path("catalogId").asString();
    }
}
