package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient;
import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient.ModelReply;
import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService.UiProfile;
import com.se203730.mvc.generateuibe.features.ai.service.tools.PageDataTool;
import java.io.IOException;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Các khối nhỏ "đồng hành" trên trang chủ (mode = moments), thay cho một khối lớn chờ model dựng cả trang.
 *
 * <ol>
 *   <li>Dữ liệu trước: đọc song song các danh sách riêng của khách (mua lại, dành cho bạn, vừa xem, yêu thích);
 *       danh sách nào xong trước gửi trước thành một surface A2UI dựng sẵn (không gọi model) trong CUSTOM
 *       {@code home_moment}.</li>
 *   <li>Lời dẫn sau: một lượt model ngắn viết tiêu đề + một câu cho từng khối, gửi trong CUSTOM
 *       {@code moment_captions}. Câu nào không đạt (quá dài, có số không có trong dữ liệu, nhắc AI…) thì FE dùng câu
 *       mặc định đi kèm ở bước 1.</li>
 * </ol>
 * Không có danh sách nào thì không gọi model và không gửi khối nào.
 */
@Service
@Slf4j
public class HomeMomentsService {
    /** Thứ tự khối trên trang chủ; FE đặt mỗi slot ở một vị trí riêng giữa các section. */
    static final List<String> SLOTS = List.of("reorder", "forYou", "recentlyViewed", "favorites");
    /**
     * Đọc 4 danh sách cùng lúc thay vì lần lượt, vì phần lớn thời gian là chờ DB trả kết quả.
     * Virtual thread là luồng "nhẹ" của Java 21+: tạo rất rẻ, phù hợp cho việc chờ I/O như thế này.
     */
    private static final ExecutorService LOADERS = Executors.newVirtualThreadPerTaskExecutor();

    private record Slot(String slot, List<Map<String, Object>> rows) {
    }
    private static final int TITLE_MAX = 48;
    private static final int LINE_MAX = 130;
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** So trên chữ đã bỏ dấu: nhắc AI/hệ thống/thói quen hoặc khuyến mãi. */
    private static final Pattern FORBIDDEN = Pattern.compile(
            "\\b(ai|tri tue nhan tao|he thong|thuat toan|thoi quen|du lieu|artificial|algorithm|system|data|habit"
                    + "|price|discount|sale|khuyen mai|moi ve|ban chay|latest|new arrivals?|best.?sell\\w*)\\b");
    /** So trên chữ giữ dấu ("giá"/"giảm" khác "gia vị"/"gia đình"). */
    private static final Pattern PRICE = Pattern.compile("(?iu)(giá|giảm|%|\\d\\s*(đ|vnd|k)\\b)");

    private static final String SYSTEM = """
            Bạn viết lời dẫn ngắn cho các khối sản phẩm trên trang chủ cửa hàng nguyên liệu F&B Bite to Business,
            giọng thân thiện như nhân viên quen đang đi cùng khách. Chỉ trả về một JSON object, không markdown.
            Khóa là đúng các slot được cho; mỗi giá trị là {"title": "...", "line": "..."}.
            - title: 2–6 từ, không dấu chấm cuối. line: một câu trọn vẹn, tối đa 16 từ, không dùng "..." hay liệt kê
              quá 2 món.
            - Có thể nhắc tên 1 sản phẩm trong danh sách của chính slot đó (rút gọn được), không bịa món khác.
            - Không ghi giá, phần trăm, khuyến mãi, số lượng hay ngày nếu không có nguyên văn trong dữ liệu.
            - Không nhắc AI, hệ thống, dữ liệu, thuật toán hay thói quen; không hứa hẹn về chất lượng hay sức khỏe.
            - Không gọi là hàng mới về, bán chạy hay nổi bật (không có dữ liệu đó).
            - reorder: mời đặt lại món đã mua; forYou: gợi ý món có thể cần; recentlyViewed: quay lại món đang cân nhắc;
              favorites: món khách đã lưu.
            - Viết bằng ngôn ngữ ở <locale> (vi: tiếng Việt có dấu; en: English).
            """;

    private final BedrockClient bedrock;
    private final AiPromptLibrary library;
    private final A2uiValidator validator;
    private final PageDataTool pageData;
    private final ModelUsageRecorder usage;
    private final ObjectMapper mapper;

    public HomeMomentsService(BedrockClient bedrock, AiPromptLibrary library, A2uiValidator validator,
            PageDataTool pageData, ModelUsageRecorder usage, ObjectMapper mapper) {
        this.bedrock = bedrock;
        this.library = library;
        this.validator = validator;
        this.pageData = pageData;
        this.usage = usage;
        this.mapper = mapper;
    }

    public void run(UUID customerId, UiProfile profile, String locale, EventSink sink) throws IOException {
        long started = System.nanoTime();
        // Bốn danh sách đọc song song; khối nào có dữ liệu trước gửi trước (CUSTOM home_moment), không chờ cả bốn.
        // CompletionService trả kết quả theo thứ tự việc nào XONG trước (take()), không theo thứ tự đã submit.
        CompletionService<Slot> loading = new ExecutorCompletionService<>(LOADERS);
        for (String slot : SLOTS) {
            loading.submit(() -> {
                try {
                    return new Slot(slot, pageData.personalList(slot, customerId, profile, locale));
                } catch (RuntimeException exception) {
                    log.warn("Home moment {} unavailable: {}", slot, exception.getClass().getSimpleName());
                    return new Slot(slot, List.of());
                }
            });
        }
        Map<String, List<Map<String, Object>>> shown = new LinkedHashMap<>();
        Set<Object> seen = new HashSet<>();
        for (int i = 0; i < SLOTS.size(); i++) {
            Slot loaded;
            try {
                loaded = loading.take().get();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException exception) {
                continue;
            }
            // Bỏ món đã có ở khối gửi trước để các khối không lặp nhau.
            List<Map<String, Object>> rows = loaded.rows().stream()
                    .filter(row -> seen.add(row.get("productId"))).toList();
            if (rows.isEmpty()) continue;
            Map<String, Object> moment = moment(loaded.slot(), rows, locale);
            if (moment == null) continue;
            sink.send(event("CUSTOM", "name", "home_moment", "value", moment));
            shown.put(loaded.slot(), rows);
            log.debug("Home moment {} sent after {} ms", loaded.slot(), (System.nanoTime() - started) / 1_000_000);
        }
        if (shown.isEmpty()) return;
        Map<String, Map<String, String>> captions = captions(shown, locale);
        if (!captions.isEmpty()) sink.send(event("CUSTOM", "name", "moment_captions", "value", captions));
    }

    /** Surface dựng sẵn cho một danh sách; validate như trang AI, lỗi thì bỏ khối đó. */
    private Map<String, Object> moment(String slot, List<Map<String, Object>> rows, String locale) {
        String path = "/" + slot;
        Map<String, Object> items = Map.of("path", path);
        Map<String, Object> list = switch (slot) {
            case "reorder" -> Map.of("id", "list", "component", "ReorderList", "items", items, "maxItems", 4);
            case "forYou" -> rows.size() >= 3
                    ? Map.of("id", "list", "component", "BentoGrid", "items", items, "maxItems", 5, "showAddToCart", true)
                    : carousel(items);
            case "recentlyViewed" -> rows.size() >= 3
                    ? Map.of("id", "list", "component", "ProductMarquee", "items", items, "maxItems", 10, "speed", "slow")
                    : carousel(items);
            default -> carousel(items);
        };
        List<Map<String, Object>> components = List.of(
                Map.of("id", "root", "component", "Column", "children", List.of("list")), list);
        // Khớp surface.idPattern của catalog: ^(chat|page)-[a-z0-9-]{1,40}$
        String surfaceId = "page-moment-" + slot.toLowerCase(Locale.ROOT) + "-" + UUID.randomUUID().toString().substring(0, 8);
        ObjectNode layout = mapper.createObjectNode();
        layout.put("version", "v0.9");
        ObjectNode update = layout.putObject("updateComponents");
        update.put("surfaceId", surfaceId);
        update.set("components", mapper.valueToTree(components));
        List<String> errors = validator.validate(layout, Map.of(path, rows.size()), true);
        if (!errors.isEmpty()) {
            log.info("Home moment {} rejected: {}", slot, errors);
            return null;
        }
        Map<String, Object> create = Map.of("version", "v0.9", "createSurface",
                Map.of("surfaceId", surfaceId, "catalogId", library.contract().path("catalogId").asString()));
        Map<String, Object> data = Map.of("version", "v0.9", "updateDataModel",
                Map.of("surfaceId", surfaceId, "path", "/", "value", Map.of(slot, rows)));
        Map<String, Object> moment = new LinkedHashMap<>();
        moment.put("slot", slot);
        moment.put("fallback", fallback(slot, locale));
        moment.put("messages", List.of(create, data, layout));
        return moment;
    }

    private static Map<String, Object> carousel(Map<String, Object> items) {
        return Map.of("id", "list", "component", "ProductCarousel", "items", items, "maxItems", 8);
    }

    /** Lời dẫn mặc định khi model chưa trả lời, lỗi hoặc viết không đạt. */
    static Map<String, String> fallback(String slot, String locale) {
        boolean en = "en".equals(locale);
        return switch (slot) {
            case "reorder" -> en
                    ? Map.of("title", "Quick reorder", "line", "Restock what you usually buy in one tap.")
                    : Map.of("title", "Mua lại nhanh", "line", "Đặt lại những món bạn hay lấy, chỉ một chạm.");
            case "forYou" -> en
                    ? Map.of("title", "You might need these", "line", "A few picks that suit your kitchen.")
                    : Map.of("title", "Có thể bạn sẽ cần", "line", "Vài món hợp với gian bếp của bạn.");
            case "recentlyViewed" -> en
                    ? Map.of("title", "Recently viewed", "line", "Pick up where you left off.")
                    : Map.of("title", "Bạn vừa xem", "line", "Quay lại những món bạn đang cân nhắc.");
            default -> en
                    ? Map.of("title", "Your saved items", "line", "Everything you marked as a favorite.")
                    : Map.of("title", "Món bạn đã lưu", "line", "Những món bạn đã đánh dấu yêu thích.");
        };
    }

    /** Một lượt model cho mọi khối; chỉ giữ câu đạt kiểm tra. Lỗi model thì trả rỗng (FE dùng câu mặc định). */
    private Map<String, Map<String, String>> captions(Map<String, List<Map<String, Object>>> shown, String locale) {
        Map<String, Object> input = new LinkedHashMap<>();
        shown.forEach((slot, rows) -> input.put(slot, rows.stream().limit(5).map(row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.get("name"));
            if (row.get("lastQuantity") != null) item.put("lastQuantity", row.get("lastQuantity"));
            return item;
        }).toList()));
        String source = json(input);
        String user = "<locale>" + locale + "</locale>\n<slots>\n" + source + "\n</slots>";
        ModelUsageRecorder.stage("MOMENTS");
        ModelReply reply;
        try {
            reply = bedrock.converse(SYSTEM, user, 400, 0.6F);
        } catch (RuntimeException exception) {
            usage.record(null, "FAILED", "MOMENTS_" + exception.getClass().getSimpleName());
            log.info("Home moment captions unavailable: {}", exception.getClass().getSimpleName());
            return Map.of();
        }
        JsonNode parsed = parse(reply.text());
        Map<String, Map<String, String>> captions = new LinkedHashMap<>();
        if (parsed != null) {
            for (String slot : shown.keySet()) {
                String title = parsed.path(slot).path("title").asString("").trim();
                String line = parsed.path(slot).path("line").asString("").trim();
                if (acceptable(title, TITLE_MAX, source) && acceptable(line, LINE_MAX, source))
                    captions.put(slot, Map.of("title", title, "line", line));
            }
        }
        usage.record(reply, captions.isEmpty() ? "FAILED" : "SUCCEEDED",
                captions.isEmpty() ? "MOMENTS_INVALID" : null);
        return captions;
    }

    /** Ngắn, không rỗng, không nhắc AI/giá/khuyến mãi, mọi con số phải có nguyên văn trong dữ liệu đưa cho model. */
    static boolean acceptable(String text, int max, String source) {
        if (text.isBlank() || text.length() > max || text.contains("\n") || text.contains("...")
                || text.contains("…")) return false;
        if (FORBIDDEN.matcher(fold(text)).find() || PRICE.matcher(text).find()) return false;
        Matcher number = NUMBER.matcher(text);
        while (number.find()) if (!source.contains(number.group())) return false;
        return true;
    }

    private static String fold(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('đ', 'd')
                .replace('Đ', 'D').toLowerCase(Locale.ROOT);
    }

    private JsonNode parse(String text) {
        if (text == null) return null;
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            return mapper.readTree(text.substring(start, end + 1));
        } catch (JacksonException exception) {
            return null;
        }
    }

    private String json(Object value) {
        return mapper.writeValueAsString(value);
    }

    private static Map<String, Object> event(String type, Object... pairs) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        for (int i = 0; i < pairs.length; i += 2) event.put((String) pairs[i], pairs[i + 1]);
        return event;
    }
}
