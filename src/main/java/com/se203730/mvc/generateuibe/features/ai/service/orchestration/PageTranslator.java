package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.event;

import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient.ModelReply;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput;
import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.a2ui.StablePageRepair;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import com.se203730.mvc.generateuibe.features.ai.service.tools.PageDataTool;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Hai ngôn ngữ cho trang AI (/ai và các khối AI trên trang chủ).
 *
 * <p>Có hai việc:</p>
 * <ol>
 *   <li>{@link #sendLocales}: sau khi gửi trang, gửi kèm bản dịch câu chữ và dữ liệu ở ngôn ngữ còn lại.
 *       FE lưu lại và đổi ngôn ngữ ngay khi khách bấm, không phải gọi lại BE.</li>
 *   <li>{@link #restorePage}: FE gửi lại trang đã lưu (khi không có sẵn bản dịch). BE dựng lại đúng trang đó
 *       (cùng widget, thứ tự, sản phẩm) bằng ngôn ngữ mới thay vì để AI làm trang khác.</li>
 * </ol>
 */
@Service
@Slf4j
class PageTranslator {
    /** Các trường chữ do model viết trong component. */
    private static final Set<String> TEXT_KEYS = Set.of("title", "subtitle", "description", "text", "prompt",
            "emptyText", "label", "eyebrow");
    /** Trường chữ có thể bỏ mà component vẫn hợp lệ. */
    private static final Set<String> OPTIONAL_TEXT_KEYS = Set.of("subtitle", "description", "eyebrow", "emptyText",
            "label");
    /** Danh sách (ngoài danh sách sản phẩm) nạp lại được theo ngôn ngữ khác (PageDataTool.relocalize hỗ trợ). */
    private static final Set<String> RELOCALIZABLE = Set.of("/categories", "/home/combos", "/home/banners",
            "/home/promotions");

    private final ModelGateway model;
    private final AiPromptLibrary library;
    private final A2uiValidator validator;
    private final PageDataTool pageData;

    PageTranslator(ModelGateway model, AiPromptLibrary library, A2uiValidator validator, PageDataTool pageData) {
        this.model = model;
        this.library = library;
        this.validator = validator;
        this.pageData = pageData;
    }

    /**
     * Gửi CUSTOM {@code a2ui_locales}: câu chữ của trang ở cả hai ngôn ngữ và data model (tên sản phẩm, danh mục…)
     * ở ngôn ngữ còn lại. Gửi sau surface nên không làm trang hiện chậm. Lỗi thì bỏ qua: FE vẫn có đường dự phòng
     * là gửi lại trang để {@link #restorePage} dịch.
     */
    void sendLocales(EventSink sink, String surfaceId, JsonNode layout, Map<String, Object> dataModel,
            String locale, String query) {
        try {
            String other = "en".equals(locale) ? "vi" : "en";
            Map<String, String> texts = texts(layout);
            Map<String, String> otherTexts = new LinkedHashMap<>(texts);
            if (!texts.isEmpty()) {
                otherTexts.putAll(translate(texts, Map.of(), other, dataModel));
            }
            Map<String, Object> otherLocale = new LinkedHashMap<>();
            otherLocale.put("texts", otherTexts);
            Map<String, Object> otherModel = otherDataModel(dataModel, other, query);
            if (otherModel != null) otherLocale.put("dataModel", otherModel);
            sink.send(event("CUSTOM", "name", "a2ui_locales", "value", Map.of("surfaceId", surfaceId,
                    "locales", Map.of(locale, Map.of("texts", texts), other, otherLocale))));
        } catch (IOException | RuntimeException exception) {
            log.warn("Page translations unavailable: {}", exception.getClass().getSimpleName());
        }
    }

    /**
     * Dựng lại trang AI đã lưu bằng ngôn ngữ mới mà giữ nguyên thiết kế.
     * <ol>
     *   <li>Nạp lại đúng các sản phẩm đã chọn theo ngôn ngữ mới; món nào ngừng bán thì bỏ phần tử đó và sửa
     *       binding, bỏ khối trống ({@link StablePageRepair}).</li>
     *   <li>Gọi model một lần (prompts/localize.md) để dịch câu chữ và viết lại những câu vi phạm luật hiện tại
     *       (từ kỹ thuật, quá dài, có số tiền…). Câu trả về không đạt thì bỏ (trường tùy chọn) hoặc thay câu an toàn
     *       (tiêu đề).</li>
     *   <li>Kiểm tra cả trang lần cuối bằng A2uiValidator rồi gửi.</li>
     * </ol>
     *
     * @return false khi không dựng lại được (chưa gửi gì cho FE); nơi gọi tự dựng trang mới
     */
    boolean restorePage(RunAgentInput.StablePage saved, String latest, String locale, String catalogId,
            EventSink sink) throws IOException {
        if (saved.layout() == null || saved.layout().toString().length() > 60000) return false;
        PageDataTool.Relocalized fresh;
        try {
            fresh = pageData.relocalize(saved.lists(), locale, latest);
        } catch (IllegalArgumentException exception) {
            log.info("Stable page data unavailable ({}); regenerating in {}", exception.getMessage(), locale);
            return false;
        }
        JsonNode layout = StablePageRepair.repair(saved.layout(), fresh.kept());
        if (layout == null) {
            log.info("Stable page has no content left; regenerating in {}", locale);
            return false;
        }
        PageDataTool.PageData data = fresh.data();

        // Câu nào cần đưa cho model: tất cả nếu đổi ngôn ngữ, hoặc chỉ những câu đang vi phạm luật.
        Map<String, String> literals = texts(layout);
        Map<String, String> mustRewrite = new LinkedHashMap<>();
        literals.forEach((key, value) -> {
            List<String> problems = validator.textProblems(value);
            if (!problems.isEmpty()) mustRewrite.put(key, String.join("; ", problems).replace("text ", ""));
        });
        boolean changeLanguage = !locale.equals(saved.locale());
        Map<String, String> rewritten = new LinkedHashMap<>();
        if (!literals.isEmpty() && (changeLanguage || !mustRewrite.isEmpty())) {
            Map<String, String> toSend = new LinkedHashMap<>();
            literals.forEach((key, value) -> {
                if (changeLanguage || mustRewrite.containsKey(key)) toSend.put(key, value);
            });
            try {
                rewritten.putAll(translate(toSend, mustRewrite, locale, data.dataModel()));
            } catch (RuntimeException exception) {
                log.warn("UI text localization unavailable: {}", exception.getClass().getSimpleName());
            }
        }

        // Ghép câu đã dịch vào layout.
        boolean en = "en".equals(locale);
        for (JsonNode component : layout.path("updateComponents").path("components")) {
            ObjectNode node = (ObjectNode) component;
            for (String field : TEXT_KEYS) {
                String key = node.path("id").asString() + "." + field;
                if (!literals.containsKey(key)) continue;
                if (rewritten.containsKey(key)) {
                    node.put(field, rewritten.get(key));
                } else if (mustRewrite.containsKey(key)) {
                    // Không sửa được câu vi phạm: bỏ nếu tùy chọn, tiêu đề thì thay câu an toàn, còn lại dựng trang mới.
                    if (OPTIONAL_TEXT_KEYS.contains(field)) node.remove(field);
                    else if ("title".equals(field)) node.put(field, en ? "Picked for you" : "Gợi ý cho bạn");
                    else return false;
                }
            }
        }
        List<String> errors = validator.validate(layout, data.lists(), true);
        if (!errors.isEmpty()) {
            log.info("Restored page still invalid; regenerating in {}: {}", locale,
                    errors.subList(0, Math.min(errors.size(), 5)));
            return false;
        }
        String restoredId = AgUiEvents.newSurfaceId("page");
        AgUiEvents.sendSurface(sink, catalogId, restoredId, data.dataModel(), layout);
        sendLocales(sink, restoredId, layout, data.dataModel(), locale, latest);
        return true;
    }

    /** Mọi câu chữ trong layout, theo khóa "idComponent.tênTrường". */
    private static Map<String, String> texts(JsonNode layout) {
        Map<String, String> texts = new LinkedHashMap<>();
        for (JsonNode component : layout.path("updateComponents").path("components")) {
            for (var field : component.properties()) {
                if (TEXT_KEYS.contains(field.getKey()) && field.getValue().isString()) {
                    texts.put(component.path("id").asString() + "." + field.getKey(), field.getValue().asString());
                }
            }
        }
        return texts;
    }

    /**
     * Gọi model dịch (và viết lại) các câu. Chỉ nhận câu không thêm con số mới và không vi phạm luật câu chữ.
     *
     * @param mustRewrite câu cần viết lại kèm lý do (có thể rỗng)
     * @return những câu đạt yêu cầu; câu không đạt không có trong kết quả
     */
    private Map<String, String> translate(Map<String, String> texts, Map<String, String> mustRewrite,
            String targetLocale, Map<String, Object> dataModel) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("targetLocale", targetLocale);
        input.put("texts", texts);
        input.put("mustRewrite", mustRewrite);
        input.put("products", AgentRules.productNames(dataModel));
        ModelReply reply = model.call(library.localizePrompt(), model.json(input), 1800, 0F, "LOCALIZE");
        JsonNode out = model.parseJson(reply.text());
        Map<String, String> accepted = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : texts.entrySet()) {
            if (out == null || !out.path(entry.getKey()).isString()) continue;
            String value = out.path(entry.getKey()).asString().trim();
            if (value.isEmpty() || !AgentRules.numbers(entry.getValue()).containsAll(AgentRules.numbers(value))
                    || !validator.textProblems(value).isEmpty()) continue;
            accepted.put(entry.getKey(), value);
        }
        boolean all = accepted.size() == texts.size();
        model.record(reply, all ? "SUCCEEDED" : "FAILED", all ? null : "LOCALIZE_PARTIAL");
        return accepted;
    }

    /**
     * Data model ở ngôn ngữ khác: nạp lại đúng các phần tử đang hiển thị (cùng thứ tự). Thiếu phần tử nào (vừa ngừng
     * bán) thì trả null để FE giữ data model cũ thay vì lệch chỉ số /list/N.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> otherDataModel(Map<String, Object> dataModel, String locale, String query) {
        // 1. Lấy id các phần tử của từng danh sách đang hiển thị.
        Map<String, List<String>> selected = new LinkedHashMap<>();
        Set<String> paths = new HashSet<>(A2uiValidator.PRODUCT_LISTS);
        paths.addAll(RELOCALIZABLE);
        for (String path : paths) {
            Object value = dataModel;
            for (String segment : path.substring(1).split("/")) {
                value = value instanceof Map<?, ?> map ? map.get(segment) : null;
            }
            if (!(value instanceof List<?> rows) || rows.isEmpty()) continue;
            List<String> ids = new ArrayList<>();
            for (Object row : rows) {
                if (!(row instanceof Map<?, ?> map)) continue;
                Object id = map.get("productId") != null ? map.get("productId") : map.get("id") != null ? map.get("id")
                        : map.get("code");
                if (id != null) ids.add(String.valueOf(id));
            }
            if (ids.size() == rows.size()) selected.put(path, ids);
        }
        if (selected.isEmpty()) return null;

        // 2. Nạp lại theo ngôn ngữ mới; thiếu phần tử nào thì bỏ cả bản dịch dữ liệu.
        PageDataTool.Relocalized fresh = pageData.relocalize(selected, locale, query == null ? "" : query);
        for (Map.Entry<String, List<String>> entry : selected.entrySet()) {
            List<Integer> kept = fresh.kept().get(entry.getKey());
            if (kept == null || kept.size() != entry.getValue().size()) return null;
        }

        // 3. Ghép vào data model cũ (giữ query, resultCount và các phần không nạp lại).
        Map<String, Object> merged = new LinkedHashMap<>(dataModel);
        fresh.data().dataModel().forEach((key, value) -> {
            if ("query".equals(key) || "resultCount".equals(key)) return;
            if ("products".equals(key) && !selected.containsKey("/products")) return;
            if ("home".equals(key) && merged.get("home") instanceof Map<?, ?> home && value instanceof Map<?, ?> fresher) {
                Map<String, Object> combined = new LinkedHashMap<>((Map<String, Object>) home);
                combined.putAll((Map<String, Object>) fresher);
                merged.put("home", combined);
            } else {
                merged.put(key, value);
            }
        });
        return merged;
    }
}
