package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.event;
import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.sendText;

import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient.ModelReply;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.AgentState;
import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService.UiProfile;
import com.se203730.mvc.generateuibe.features.ai.service.tools.NutritionCriteria;
import com.se203730.mvc.generateuibe.features.ai.service.tools.PageDataTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.PageDataTool.PageData;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool.SearchResult;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductKnowledgeService.AttributeQuery;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Chế độ page: dựng cả một trang AI (trang /ai, khối "Dành riêng cho bạn" trên trang chủ).
 *
 * <p>Các bước:</p>
 * <ol>
 *   <li>Tìm sản phẩm theo câu hỏi ({@link ProductFinder}) và lấy thêm các danh sách trang có thể dùng
 *       ({@link PageDataTool}: danh mục, khuyến mãi, danh sách riêng của khách…).</li>
 *   <li>Trang so sánh: dựng bố cục cố định ({@link ComparisonPageLayout}), không cần model.</li>
 *   <li>Trang khác: cho model chọn các khối (prompts/page.md), kiểm tra bằng A2uiValidator, sai thì sửa một lần,
 *       vẫn sai thì dùng bố cục mặc định ({@link A2uiLayouts#defaultPageLayout}).</li>
 *   <li>Gửi trang, bản dịch ngôn ngữ còn lại ({@link PageTranslator}) và STATE_SNAPSHOT.</li>
 * </ol>
 */
@Service
@Slf4j
class AiPageService {
    private final ProductFinder finder;
    private final ProductSearchTool products;
    private final PageDataTool pageData;
    private final AnswerComposer answers;
    private final A2uiValidator validator;
    private final AiPromptLibrary library;
    private final ModelGateway model;
    private final PageTranslator translator;
    private final ObjectMapper mapper;
    private final A2uiLayouts layouts;

    AiPageService(ProductFinder finder, ProductSearchTool products, PageDataTool pageData, AnswerComposer answers,
            A2uiValidator validator, AiPromptLibrary library, ModelGateway model, PageTranslator translator,
            ObjectMapper mapper) {
        this.finder = finder;
        this.products = products;
        this.pageData = pageData;
        this.answers = answers;
        this.validator = validator;
        this.library = library;
        this.model = model;
        this.translator = translator;
        this.mapper = mapper;
        this.layouts = new A2uiLayouts(mapper);
    }

    /**
     * @param personalize khách bật cá nhân hóa: thêm danh sách riêng (dành cho bạn, vừa xem…) theo hồ sơ thói quen
     */
    void generate(Intent intent, String latest, AgentState state, String locale, UUID customerId,
            boolean personalize, UiProfile profile, EventSink sink) throws IOException {
        UUID recommendationOwner = personalize ? customerId : null;

        // 1. Từ khóa.
        List<String> keywords = new ArrayList<>();
        for (JsonNode node : intent.slots().path("product_names")) {
            if (!node.asString("").isBlank()) keywords.add(node.asString());
        }
        String name = AgentRules.slot(intent, "product_name");
        if (keywords.isEmpty() && !name.isBlank()) keywords.add(name);
        // Mở từ nút "So sánh ngay" (FE gửi view=table và danh sách tên): so đúng các món đó.
        if (state != null && "table".equals(state.view()) && state.lastQuery() != null && !state.lastQuery().isBlank()) {
            keywords = Arrays.stream(state.lastQuery().split(",")).map(ProductSearchTool::searchTerm).toList();
            ((ObjectNode) intent.slots()).put("target_view", "table");
        }

        // 2. Tìm sản phẩm và gom dữ liệu trang.
        String sort = AgentRules.effectiveSort(intent, latest);
        AttributeQuery attributes = AgentRules.attributes(intent, keywords);
        boolean nutrition = NutritionCriteria.parse(latest).active();
        SearchResult found;
        if (nutrition) {
            found = null;
        } else if (finder.needsRecommendation(intent, latest)) {
            found = finder.recommend(intent, latest, keywords, attributes, locale);
        } else if (keywords.isEmpty() && attributes == null) {
            found = null;
        } else {
            found = finder.find(intent, keywords, attributes, sort, locale, 12);
        }
        String fallbackNote = found == null ? "" : AgentRules.fallbackNote(found);
        PageData data;
        if (nutrition) {
            data = pageData.build(products.searchNutrition(latest, keywords, locale), locale, recommendationOwner, profile);
        } else if (found == null) {
            data = pageData.build(keywords, sort, locale, recommendationOwner, profile);
        } else {
            data = pageData.build(finder.withNeeds(found, intent, locale), locale, recommendationOwner, profile);
        }

        // "focused": trang trả lời một câu hỏi cụ thể (chỉ dùng /products), khác trang duyệt chung.
        boolean focused = !AgentRules.isGeneralBrowse(latest)
                && !(intent.intents().contains("CHECK_PROMOTIONS") && keywords.isEmpty());
        if (focused && data.lists().getOrDefault("/products", 0) == 0) {
            AgUiEvents.sendNoMatches(sink, locale, nutrition);
            return;
        }
        if (!fallbackNote.isBlank()) sendText(sink, fallbackNote);
        boolean home = !focused && state != null && "home".equals(state.placement());
        if (home) data = AgentRules.homeOnly(data);
        data = withSummary(data, intent, latest, locale, focused, home);

        // 3. Bố cục.
        Map<String, Object> preference = AgentRules.preference(intent, state);
        String surfaceId = AgUiEvents.newSurfaceId("page");
        List<String> diagnostics = new ArrayList<>();
        JsonNode components = null;
        boolean comparisonPage = Boolean.TRUE.equals(data.summary().get("comparison"))
                && data.lists().getOrDefault("/products", 0) > 0;
        if (comparisonPage) {
            // Đoạn "Nhận xét nhanh" đi trong data model (/comparison/verdict), layout chỉ trỏ tới nó.
            String verdict = comparisonVerdict(latest, found, data, locale);
            if (verdict != null) {
                Map<String, Object> dataModel = new LinkedHashMap<>(data.dataModel());
                dataModel.put("comparison", Map.of("verdict", verdict));
                data = new PageData(dataModel, data.summary(), data.lists(), data.query(), data.sort(), data.productNames());
            }
            components = comparisonLayout(data, verdict != null, locale, surfaceId);
        }
        if (components == null) {
            String profilePrompt = profile.personalized() ? model.json(profile.toPrompt(data.productNames())) : "null";
            components = generateComponents(intent, latest, data, preference, profilePrompt, customerId != null,
                    surfaceId, diagnostics);
        }

        // 4. Gửi trang, bản dịch và trạng thái.
        AgUiEvents.sendSurface(sink, library.contract().path("catalogId").asString(), surfaceId, data.dataModel(), components);
        translator.sendLocales(sink, surfaceId, components, data.dataModel(), locale, data.query());
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("locale", locale);
        snapshot.put("view", preference.get("view"));
        snapshot.put("density", preference.get("density"));
        snapshot.put("lastQuery", data.query());
        snapshot.put("lastSort", data.sort());
        snapshot.put("lastIntents", intent.intents());
        // Cho bảng cây widget/nghiên cứu: trang có phải bố cục dự phòng không và vì sao.
        snapshot.put("pageFallback", !diagnostics.isEmpty());
        snapshot.put("personalized", profile.personalized());
        snapshot.put("profileEvents", profile.evidenceEvents());
        snapshot.put("validationErrors", diagnostics.stream().limit(8).toList());
        sink.send(event("STATE_SNAPSHOT", "snapshot", snapshot));
    }

    /**
     * Tóm tắt gửi cho model (và cho validator): yêu cầu, ngôn ngữ, có phải so sánh không, chủ đề thông tin…
     * Trang focused chỉ được dùng danh sách /products; trang chủ chỉ dùng danh sách riêng của khách.
     */
    private static PageData withSummary(PageData data, Intent intent, String latest, String locale, boolean focused,
            boolean home) {
        Map<String, Object> summary = new LinkedHashMap<>(focused ? Map.of() : data.summary());
        summary.put("query", data.summary().get("query"));
        summary.put("/products", data.summary().get("/products"));
        summary.put("request", latest);
        summary.put("locale", locale);
        summary.put("focused", focused);
        summary.put("comparison", intent.intents().contains("COMPARE_PRODUCTS")
                || "table".equals(AgentRules.slot(intent, "target_view")));
        summary.put("infoTopics", AgentRules.infoTopics(intent, latest));
        if (focused) {
            summary.put("allowedLists", List.of("/products"));
        }
        if (home) {
            summary.put("placement", "home");
            summary.put("allowedLists", List.copyOf(data.lists().keySet()));
        }
        Map<String, Integer> lists = focused ? Map.of("/products", data.lists().getOrDefault("/products", 0)) : data.lists();
        return new PageData(data.dataModel(), summary, lists, data.query(), data.sort(), data.productNames());
    }

    /**
     * Đoạn "Nhận xét nhanh" cho trang so sánh, soạn bằng đúng hàm trợ lý chat dùng khi khách hỏi so sánh
     * ({@link AnswerComposer#compose}). Hàm đó tự kiểm tra số liệu với dữ liệu sản phẩm.
     *
     * @param found kết quả tìm sản phẩm (null với câu hỏi dinh dưỡng, khi đó dùng dòng trong data model)
     * @return đoạn nhận xét, hoặc null nếu không soạn được (trang vẫn hiện, chỉ thiếu khối này)
     */
    private String comparisonVerdict(String latest, SearchResult found, PageData data, String locale) {
        try {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) data.dataModel().get("products");
            // Kèm thông tin mô tả (bảo quản, xuất xứ…) để nhận xét có nội dung, không chỉ nhắc lại giá.
            List<Map<String, Object>> facts = found == null ? rows : AgentRules.rows(products.withFacts(found, locale, 8));
            return answers.compose(latest, "", locale, facts, false).orElse(null);
        } catch (RuntimeException exception) {
            log.warn("Comparison verdict unavailable: {}", exception.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Ghép trang so sánh theo bố cục cố định rồi kiểm tra bằng A2uiValidator như mọi trang AI khác.
     *
     * @param hasVerdict data model đã có /comparison/verdict chưa
     * @return message updateComponents, hoặc null nếu không hợp lệ để nơi gọi quay về cách nhờ model xếp bố cục
     */
    private JsonNode comparisonLayout(PageData data, boolean hasVerdict, String locale, String surfaceId) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.dataModel().get("products");
        @SuppressWarnings("unchecked")
        List<String> topics = (List<String>) data.summary().getOrDefault("infoTopics", List.of());
        JsonNode message = layouts.updateComponents(surfaceId,
                ComparisonPageLayout.components(rows, hasVerdict, topics.contains("nutrition"), "en".equals(locale)));
        List<String> errors = validator.validate(message, data.lists(), true);
        if (!errors.isEmpty()) {
            log.warn("Comparison layout rejected, falling back to model layout: {}", errors);
            return null;
        }
        return message;
    }

    /**
     * Cho model chọn các khối của trang.
     *
     * <p>Prompt gồm: luật chung + business-context + prompts/page.md + catalog; phần câu hỏi gồm yêu cầu, ý định,
     * tóm tắt từng danh sách (số lượng + tên, không có giá), lựa chọn hiển thị, hồ sơ thói quen và loại khách.</p>
     *
     * @param diagnostics nhận lỗi kiểm tra của lần thử cuối (rỗng nếu thành công)
     */
    private JsonNode generateComponents(Intent intent, String latest, PageData data, Map<String, Object> preference,
            String profilePrompt, boolean customer, String surfaceId, List<String> diagnostics) {
        String system = library.systemPrompt() + "\n\n<business_context>\n" + library.businessContext()
                + "\n</business_context>\n\n" + library.pagePrompt() + "\n\n<catalog>\n"
                + model.json(CatalogGuide.forMode(library, mapper, "page")) + "\n</catalog>";
        String user = "<latest_message>\n" + latest + "\n</latest_message>\n<intent>\n" + model.json(IntentParser.toJson(intent))
                + "\n</intent>\n<data_model_summary>\n" + model.json(data.summary()) + "\n</data_model_summary>\n"
                + "<ui_preference>\n" + (preference.isEmpty() ? "null" : model.json(preference)) + "\n</ui_preference>\n"
                + "<ui_profile>\n" + profilePrompt + "\n</ui_profile>\n"
                + "<customer>" + (customer ? "CUSTOMER" : "GUEST") + "</customer>\n<surface_id>" + surfaceId
                + "</surface_id>";
        // Nói trước điều validator sẽ kiểm, để lần đầu đã đúng thay vì tốn một lượt sửa (~20k token).
        List<String> required = new ArrayList<>();
        if (Boolean.TRUE.equals(data.summary().get("comparison"))) required.add("ProductTable bind /products");
        if (((List<?>) data.summary().getOrDefault("infoTopics", List.of())).contains("nutrition")
                && data.lists().getOrDefault("/products", 0) > 0) required.add("NutritionTable bind /products");
        if (!required.isEmpty()) {
            user += "\n<required_components>\n- " + String.join("\n- ", required) + "\n</required_components>";
        }
        String prompt = user;
        // Gộp lỗi của mọi lần thử: sửa lỗi lần 2 không được làm mất điều kiện đã báo ở lần 1.
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (int attempt = 1; attempt <= 2; attempt++) {
            ModelReply reply;
            try {
                reply = model.call(system, prompt, 3000, 0.3F, "PAGE");
            } catch (RuntimeException exception) {
                diagnostics.add("MODEL_ERROR: " + exception.getClass().getSimpleName());
                return layouts.defaultPageLayout(data, latest, surfaceId);
            }
            JsonNode message = model.parseJson(reply.text());
            if (message != null && message.path("updateComponents").isObject()) {
                ((ObjectNode) message.path("updateComponents")).put("surfaceId", surfaceId);
            }
            List<String> errors = validator.validate(message, data.lists(), true);
            errors.addAll(layouts.pageRelevanceErrors(message, data));
            if (errors.isEmpty()) {
                model.record(reply, "SUCCEEDED", null);
                diagnostics.clear();
                return message;
            }
            model.record(reply, "FAILED", "PAGE_INVALID");
            diagnostics.clear();
            diagnostics.addAll(errors);
            log.info("A2UI page validation failed (attempt {}): {}", attempt, errors);
            seen.addAll(errors);
            List<String> all = new ArrayList<>(seen);
            prompt = user + "\n\nKết quả trước của bạn chưa hợp lệ. Trang mới phải thỏa TẤT CẢ các điều kiện sau cùng lúc:\n- "
                    + String.join("\n- ", all.subList(0, Math.min(all.size(), 12)))
                    + "\nHãy sửa và trả lại đúng một JSON updateComponents.";
        }
        return layouts.defaultPageLayout(data, latest, surfaceId);
    }
}
