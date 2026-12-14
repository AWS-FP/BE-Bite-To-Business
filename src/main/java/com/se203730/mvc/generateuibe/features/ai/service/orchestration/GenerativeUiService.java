package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.event;
import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.sendSnapshot;
import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.sendText;

import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.AgentState;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.ChatMessage;
import com.se203730.mvc.generateuibe.features.ai.repository.BrandInsightRepository.BrandRow;
import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import com.se203730.mvc.generateuibe.features.ai.service.context.AssistantConversation;
import com.se203730.mvc.generateuibe.features.ai.service.context.ShoppingResponsePolicy;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService.UiProfile;
import com.se203730.mvc.generateuibe.features.ai.service.tools.BrandInsightTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.OrderStatusTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool.SearchResult;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Điểm vào của trợ lý AI cho Guest/Customer (gọi từ AgentService, endpoint POST /api/ai/agent).
 *
 * <p>Lớp này chỉ điều phối: đọc câu của khách, chọn luồng xử lý, rồi giao cho service chuyên trách.
 * Mọi kết quả được phát ra dưới dạng event AG-UI qua {@link EventSink}.</p>
 *
 * <pre>
 * Câu của khách
 *  ├─ mode=moments                → HomeMomentsService (khối nhỏ trang chủ)
 *  ├─ chào hỏi / ngoài mua sắm / bị guardrail chặn → trả lời ngay bằng chữ
 *  ├─ đổi ngôn ngữ trang /ai      → PageTranslator.restorePage
 *  ├─ Bước 1: IntentClassifier    → mã ý định + thông tin trích ra
 *  └─ Bước 2: theo ý định
 *       ├─ mode=page               → AiPageService (cả trang /ai)
 *       ├─ so sánh                 → mở trang so sánh (open_ai_page)
 *       ├─ đặt nhanh               → QuickOrderService
 *       ├─ tìm / xem giá …         → ChatUiService (chữ + khối sản phẩm)
 *       ├─ giỏ / đơn / hồ sơ       → nút mở trang (đơn hàng thì kèm thẻ đơn thật)
 *       └─ chính sách              → AnswerComposer (chữ từ business-context)
 * </pre>
 */
@Service
@Slf4j
public class GenerativeUiService {
    private final BedrockClient bedrock;
    private final AiPromptLibrary library;
    private final A2uiValidator validator;
    private final ProductSearchTool products;
    private final UiProfileService profiles;
    private final AnswerComposer answers;
    private final OrderStatusTool orders;
    private final BrandInsightTool brandInsight;
    private final HomeMomentsService moments;
    private final IntentClassifier classifier;
    private final ChatUiService chat;
    private final AiPageService pages;
    private final QuickOrderService quickOrders;
    private final PageTranslator translator;
    private final CurrentProductContext currentProduct;
    private final PageWidgets widgets;
    private final ObjectMapper mapper;
    private final A2uiLayouts layouts;

    public GenerativeUiService(BedrockClient bedrock, AiPromptLibrary library, A2uiValidator validator,
            ProductSearchTool products, UiProfileService profiles, AnswerComposer answers, OrderStatusTool orders,
            BrandInsightTool brandInsight, HomeMomentsService moments, IntentClassifier classifier,
            ChatUiService chat, AiPageService pages, QuickOrderService quickOrders, PageTranslator translator,
            CurrentProductContext currentProduct, PageWidgets widgets, ObjectMapper mapper) {
        this.bedrock = bedrock;
        this.library = library;
        this.validator = validator;
        this.products = products;
        this.profiles = profiles;
        this.answers = answers;
        this.orders = orders;
        this.brandInsight = brandInsight;
        this.moments = moments;
        this.classifier = classifier;
        this.chat = chat;
        this.pages = pages;
        this.quickOrders = quickOrders;
        this.translator = translator;
        this.currentProduct = currentProduct;
        this.widgets = widgets;
        this.mapper = mapper;
        this.layouts = new A2uiLayouts(mapper);
    }

    public void run(RunAgentInput input, EventSink sink) throws IOException {
        run(input, null, sink);
    }

    /**
     * @param customerId Customer đã đăng nhập (AgentService đã kiểm tra role), hoặc null với Guest.
     *                   Chỉ dùng để lấy dữ liệu của chính khách đó (yêu thích, đơn hàng, hồ sơ thói quen).
     */
    public void run(RunAgentInput input, UUID customerId, EventSink sink) throws IOException {
        // Mọi lần gọi model trong lượt này được ghi kèm runId/threadId để biết một câu hỏi tốn bao nhiêu token.
        ModelUsageRecorder.begin(input.runId(), input.threadId());
        try {
            runTurn(input, customerId, sink);
        } finally {
            ModelUsageRecorder.end();
        }
    }

    private void runTurn(RunAgentInput input, UUID customerId, EventSink sink) throws IOException {
        AgentState state = input.state();
        String locale = state != null && "en".equals(state.locale()) ? "en" : "vi";
        boolean pageMode = "page".equals(input.mode());
        List<ChatMessage> messages = input.messages();
        String latest = messages.get(messages.size() - 1).content().trim();
        String history = AgentRules.history(messages);
        boolean personalize = customerId != null && state != null && Boolean.TRUE.equals(state.personalizationEnabled());

        // Các khối nhỏ trên trang chủ: FE gửi câu cố định, không cần phân loại ý định.
        if ("moments".equals(input.mode())) {
            if (personalize) moments.run(customerId, profiles.profile(customerId, null), locale, sink);
            return;
        }

        // ---- Trả lời ngay, không cần gọi model ----
        // Câu xã giao (chào, cảm ơn, hỏi bot làm được gì).
        String socialReply = AssistantConversation.reply(latest, locale);
        if (socialReply != null) {
            sendText(sink, socialReply);
            return;
        }
        if (ShoppingResponsePolicy.outsideShopping(latest)) {
            refuse(sink, locale);
            return;
        }
        // Guardrail của Bedrock chỉ kiểm câu khách vừa gõ; bị chặn thì từ chối.
        if (bedrock.checkUserInput(latest).blocked()) {
            log.info("AI request blocked by guardrail");
            sendText(sink, ShoppingResponsePolicy.unknown(locale));
            sendSnapshot(sink, locale, state, List.of("BLOCKED"));
            return;
        }
        // Đổi ngôn ngữ trang /ai: dựng lại đúng trang cũ. Không dựng lại được thì đi tiếp để dựng trang mới.
        String catalogId = library.contract().path("catalogId").asString();
        if (pageMode && input.stablePage() != null
                && translator.restorePage(input.stablePage(), latest, locale, catalogId, sink)) {
            return;
        }

        // Câu lạc đề không phải từ khóa tìm kiếm. Không dùng lại sản phẩm hoặc lệnh đặt hàng cũ.
        if (AgentRules.unrelatedQuestion(latest) || AgentRules.asksForBestSellers(latest)) {
            showBestSellers(locale, AgentRules.unrelatedQuestion(latest), sink);
            return;
        }

        UiProfile profile = personalize ? profiles.profile(customerId, null) : UiProfile.empty();
        if (pageMode && state != null && "table".equals(state.view()) && state.lastQuery() != null && !state.lastQuery().isBlank()) {
            Intent compare = new Intent(List.of("COMPARE_PRODUCTS"), mapper.createObjectNode(), mapper.createArrayNode(),
                    false, null);
            pages.generate(compare, latest, state, locale, customerId, personalize, profile, sink);
            return;
        }
        // Câu duyệt chung ("gợi ý cho tôi", /ai mặc định) luôn dựng trang, không qua phân loại: kết quả phân loại
        // dao động (lúc ra trang, lúc ra câu chữ) khiến khối "Dành riêng cho bạn" lúc hiện lúc không.
        if (pageMode && AgentRules.isGeneralBrowse(latest)) {
            Intent browse = new Intent(List.of("SEARCH_PRODUCT"), mapper.createObjectNode(), mapper.createArrayNode(),
                    false, null);
            pages.generate(browse, latest, state, locale, customerId, personalize, profile, sink);
            return;
        }

        // ---- Bước 1: nhận diện ý định ----
        Map<String, Object> context = personalize ? classifier.shoppingContext(customerId, profile) : Map.of();
        Intent classified;
        try {
            classified = classifier.classify(history, latest, state, context);
        } catch (RuntimeException exception) {
            log.warn("Shopping intent unavailable: {}", exception.getClass().getSimpleName());
            refuse(sink, locale);
            return;
        }
        if (classified.intents().isEmpty()) {
            showBestSellers(locale, true, sink);
            return;
        }
        // Ở trang chi tiết sản phẩm, "món này" là sản phẩm đang xem.
        Map<String, Object> current = pageMode ? null : currentProduct.currentProduct(state, locale);
        Intent intent = currentProduct.asSimilarRequest(currentProduct.withCurrentProduct(classified, latest, current), latest);
        if (intent.intents().equals(List.of("SHOW_BEST_SELLERS"))) {
            showBestSellers(locale, false, sink);
            return;
        }
        if (intent.needsClarification()) {
            String question = intent.question();
            if (question == null || question.isBlank() || question.length() > 200 || ShoppingResponsePolicy.containsCode(question)) {
                question = "en".equals(locale) ? "Which product or quantity do you mean?" : "Bạn đang hỏi sản phẩm hoặc số lượng nào?";
            }
            sendText(sink, question);
            return;
        }
        Route route = AgentRules.route(intent);

        // ---- Bước 2: xử lý theo ý định ----
        if (pageMode && (route == Route.GENERATE_UI || intent.intents().contains("CHECK_PROMOTIONS"))) {
            log.info("AI page intent {}", intent.intents());
            pages.generate(intent, latest, state, locale, customerId, personalize, profile, sink);
            return;
        }
        // "So sánh Vissan với CP": hai thương hiệu → so theo phần hàng cạnh tranh nhau.
        List<BrandRow> named = brandInsight.mentioned(latest);
        if (!pageMode && named.size() >= 2 && AgentRules.wantsComparison(intent, latest)) {
            sendText(sink, brandInsight.compare(named.get(0), named.get(1), locale));
            return;
        }
        if (intent.intents().contains("COMPARE_PRODUCTS") || "table".equals(AgentRules.slot(intent, "target_view"))) {
            openComparison(intent, latest, state, locale, sink);
            return;
        }
        log.info("AI intent {} → {}", intent.intents(), route);
        if (!pageMode && customerId != null && quickOrders.handle(customerId, intent, latest, locale, named, sink)) {
            return;
        }
        if (route == Route.GENERATE_UI) {
            chat.reply(intent, latest, history, state, locale, profile, sink);
            currentProduct.sendProductPageWidget(intent, latest, current, locale, sink);
            return;
        }
        if (route == Route.NAVIGATE) {
            navigate(intent, latest, history, state, locale, customerId, sink);
        } else {
            // Chính sách/chức năng chưa có: soạn câu trả lời từ business-context; số liệu sai nguồn thì dùng đoạn
            // trích cố định.
            sendText(sink, answers.compose(latest, history, locale, List.of(), false)
                    .orElseGet(() -> policyExcerpt(intent, locale)));
        }
        sendSnapshot(sink, locale, state, intent.intents());
    }

    // Trang so sánh lấy giá thật một lần. Chat không cần tạo thêm bảng chữ.
    private void openComparison(Intent intent, String latest, AgentState state, String locale,
            EventSink sink) throws IOException {
        String subject = String.join(", ", AgentRules.wordList(intent.slots().path("product_names")));
        if (subject.isBlank()) subject = AgentRules.slot(intent, "product_name");
        if (subject.isBlank() && state != null && state.lastQuery() != null) subject = state.lastQuery();
        if (subject.isBlank()) {
            sendText(sink, "en".equals(locale) ? "Which products would you like to compare?"
                    : "Bạn muốn so sánh những sản phẩm nào?");
            return;
        }
        sendText(sink, "en".equals(locale) ? "Opening the comparison table." : "Mình mở bảng so sánh nhé.");
        sink.send(event("CUSTOM", "name", "open_ai_page", "value",
                Map.of("prompt", latest, "subject", subject, "view", "table")));
    }

    /**
     * Giỏ hàng, đơn hàng, hồ sơ: nút mở trang có sẵn. Câu hỏi về đơn/giao hàng thì trả lời từ đơn thật của chính
     * khách (chỉ đọc), kèm thẻ đơn. Giỏ hàng nằm ở trình duyệt nên BE không trả lời chi tiết giỏ.
     */
    private void navigate(Intent intent, String latest, String history, AgentState state, String locale,
            UUID customerId, EventSink sink) throws IOException {
        String page = intent.intents().stream().filter(IntentCodes.NAVIGATE_PAGES::containsKey)
                .map(IntentCodes.NAVIGATE_PAGES::get).findFirst().orElse("catalog");
        boolean orderQuestion = customerId != null && intent.intents().stream().anyMatch(IntentCodes.ORDER_INTENTS::contains);
        List<Map<String, Object>> orderRows = orderQuestion ? orders.recent(customerId, locale) : List.of();
        String reply = orderQuestion ? answers.compose(latest, history, locale, List.of(), false, orderRows).orElse(null) : null;
        sendText(sink, reply != null ? reply : AgentRules.navigateText(page, locale));
        if (orderQuestion) {
            sendOrders(orderRows, state, locale, sink);
        } else {
            sendChatSurface(products.empty().dataModel(), layouts.navigateLayout(page, locale), sink);
        }
    }

    /**
     * Đơn của khách dạng thẻ (OrderStatusList) trong khung chat, kèm nút mở trang Đơn hàng. Khách đang ở trang Đơn
     * hàng thì gắn thêm khối đó lên đầu trang (slot "orders").
     */
    private void sendOrders(List<Map<String, Object>> orderRows, AgentState state, String locale, EventSink sink)
            throws IOException {
        boolean en = "en".equals(locale);
        JsonNode openOrders = layouts.navigateLayout("orders", locale);
        if (orderRows.isEmpty()) {
            sendChatSurface(products.empty().dataModel(), openOrders, sink);
            return;
        }
        Map<String, Object> model = Map.of("orders", orderRows);
        Map<String, Integer> lists = Map.of("/orders", orderRows.size());
        JsonNode layout = layouts.updateComponents(null, List.of(
                Map.of("id", "root", "component", "Column", "children", List.of("orders", "open-btn")),
                Map.of("id", "orders", "component", "OrderStatusList", "items", Map.of("path", "/orders"), "maxItems", 3),
                Map.of("id", "open-btn", "component", "Button", "child", "open-label", "variant", "primary", "action",
                        Map.of("event", Map.of("name", "open_page", "context", Map.of("page", "orders")))),
                Map.of("id", "open-label", "component", "Text", "text", en ? "View my orders" : "Xem đơn hàng của tôi")));
        if (validator.validate(layout, lists, false).isEmpty()) {
            sendChatSurface(model, layout, sink);
        } else {
            sendChatSurface(products.empty().dataModel(), openOrders, sink);
        }
        if (state != null && "orders".equals(state.currentPage())) {
            widgets.send(sink, "orders", model, lists, List.of(
                    Map.of("id", "root", "component", "Column", "children", List.of("title", "orders")),
                    Map.of("id", "title", "component", "Text", "variant", "h4",
                            "text", en ? "Your latest orders at a glance" : "Tình trạng đơn gần đây của bạn"),
                    Map.of("id", "orders", "component", "OrderStatusList", "items", Map.of("path", "/orders"),
                            "maxItems", 5)));
        }
    }

    private void showBestSellers(String locale, boolean unrelated, EventSink sink) throws IOException {
        boolean en = "en".equals(locale);
        SearchResult best = products.bestSellers(locale);
        if (best.resultCount() == 0) {
            sendText(sink, en ? "No best sellers are available right now. What food are you looking for?"
                    : "Hiện chưa có danh sách bán chạy. Bạn muốn tìm thực phẩm nào?");
        } else {
            String intro = unrelated ? (en ? "I can help with food shopping. " : "Mình có thể hỗ trợ bạn mua thực phẩm. ") : "";
            sendText(sink, intro + (en ? "Here are some of our best sellers from the last 30 days."
                    : "Đây là một số sản phẩm bán chạy trong 30 ngày qua."));
            chat.sendDefaultList(best, sink);
        }
        sendSnapshot(sink, locale, null, List.of("BEST_SELLERS"));
    }

    private void refuse(EventSink sink, String locale) throws IOException {
        sendText(sink, ShoppingResponsePolicy.unknown(locale));
        sendSnapshot(sink, locale, null, List.of("OUT_OF_SCOPE"));
    }

    private void sendChatSurface(Map<String, Object> dataModel, JsonNode layout, EventSink sink) throws IOException {
        AgUiEvents.sendSurface(sink, library.contract().path("catalogId").asString(), AgUiEvents.newSurfaceId("chat"),
                dataModel, layout);
    }

    /**
     * Đoạn trích nguyên văn từ business-context theo chủ đề (dự phòng khi AI không soạn được câu trả lời).
     * Không bao giờ để model tự viết chính sách.
     */
    private String policyExcerpt(Intent intent, String locale) {
        if (intent.intents().stream().anyMatch(IntentCodes.UNSUPPORTED_INTENTS::contains)) {
            return ShoppingResponsePolicy.unknown(locale);
        }
        String topic = AgentRules.slot(intent, "topic");
        if (intent.intents().contains("ESTIMATE_SHIPPING_FEE") || intent.intents().contains("CHECK_MOV_AND_SHIPPING")) topic = "shipping";
        if (intent.intents().contains("CHECK_PROMOTIONS")) topic = "promotions";
        if (intent.intents().contains("CHECK_RFQ_STATUS")) topic = "ordering";
        // Số mục (## 1., ## 2. …) trong business-context.md.
        int section = switch (topic) {
            case "about" -> 1;
            case "registration" -> 2;
            case "pricing", "promotions" -> 3;
            case "coupons" -> 4;
            case "ordering", "shipping" -> 5;
            case "payment" -> 6;
            case "delivery" -> 7;
            case "returns", "refunds", "cancellation" -> 8;
            case "reviews", "product_requests" -> 9;
            default -> 0;
        };
        if (section == 0) return ShoppingResponsePolicy.unknown(locale);
        if ("vi".equals(locale)) return vietnamesePolicy(section);
        for (String part : library.businessContext().split("(?m)^## ")) {
            if (part.startsWith(section + ". ")) {
                int newline = part.indexOf('\n');
                return newline < 0 ? ShoppingResponsePolicy.unknown(locale)
                        : part.substring(newline + 1).replace("**", "").replace("`", "").trim();
            }
        }
        return ShoppingResponsePolicy.unknown(locale);
    }

    // Customer-facing fallback only. Never pass localized copy to the model.
    private static String vietnamesePolicy(int section) {
        return switch (section) {
            case 1 -> "Bite to Business bán trực tiếp thực phẩm và nguyên liệu cho hộ gia đình và doanh nghiệp.";
            case 2 -> "Đăng ký bằng Gmail. Sau khi hồ sơ được duyệt, bạn nhận OTP qua email để tạo mật khẩu.";
            case 3 -> "Giá hiển thị chưa gồm VAT. Bạn xem giá theo số lượng và khuyến mãi tại trang sản phẩm, rồi kiểm tra báo giá trong giỏ.";
            case 4 -> "Mỗi báo giá dùng tối đa một mã giảm tiền hàng và một mã giảm phí giao. Bạn xem mã khả dụng trong giỏ.";
            case 5 -> "Bên mình giao trong TP.HCM. Mỗi gói có địa chỉ riêng, miễn phí 5 km đầu, sau đó 5.000đ/km. Bạn chia đủ số lượng vào các gói rồi kiểm tra báo giá trong giỏ.";
            case 6 -> "Bạn thanh toán chuyển khoản qua mã QR SePay trong đơn hàng. Nếu đã chuyển mà chưa thấy xác nhận, hãy kiểm tra trạng thái đơn trước khi chuyển thêm.";
            case 7 -> "Bạn xem trạng thái từng gói tại mục Đơn hàng. Thời gian giao dự kiến có thể thay đổi.";
            case 8 -> "Bạn có thể hủy đơn chưa thanh toán. Với gói đã thanh toán và chưa có người nhận giao, bạn có thể yêu cầu hoàn tiền. Yêu cầu trả hàng cần gửi trong 24 giờ sau khi nhận gói.";
            case 9 -> "Bạn có thể đánh giá sản phẩm hoặc gửi yêu cầu thêm sản phẩm kèm tên, liên kết tham khảo và ghi chú.";
            default -> ShoppingResponsePolicy.unknown("vi");
        };
    }
}
