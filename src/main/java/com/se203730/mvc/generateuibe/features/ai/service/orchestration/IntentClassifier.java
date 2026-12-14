package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.admin.entity.UserProfile;
import com.se203730.mvc.generateuibe.features.admin.entity.UserSearchHistory;
import com.se203730.mvc.generateuibe.features.admin.repository.UserProfileRepository;
import com.se203730.mvc.generateuibe.features.admin.repository.UserSearchHistoryRepository;
import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient.ModelReply;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.AgentState;
import com.se203730.mvc.generateuibe.features.ai.service.context.AiPromptLibrary;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService.UiProfile;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Bước 1 của pipeline: hỏi model câu của khách thuộc ý định nào (prompts/intent.md, temperature 0).
 *
 * <p>Kết quả gồm mã ý định và các thông tin trích ra (tên món có dấu, danh sách tên, kiểu hiển thị…).
 * Model trả JSON hỏng thì thử lại một lần; vẫn hỏng hoặc câu ngoài phạm vi mua sắm thì trả về ý định rỗng
 * để nơi gọi trả lời bằng chữ, không làm vỡ request.</p>
 */
@Service
@Slf4j
class IntentClassifier {
    private final ModelGateway model;
    private final AiPromptLibrary library;
    private final UserProfileRepository customers;
    private final UserSearchHistoryRepository searches;
    private final ObjectMapper mapper;

    IntentClassifier(ModelGateway model, AiPromptLibrary library, UserProfileRepository customers,
            UserSearchHistoryRepository searches, ObjectMapper mapper) {
        this.model = model;
        this.library = library;
        this.customers = customers;
        this.searches = searches;
        this.mapper = mapper;
    }

    /**
     * @param history lịch sử hội thoại ngắn (vài lượt gần nhất)
     * @param context bối cảnh mua sắm của khách đăng nhập (xem {@link #shoppingContext}); rỗng với khách vãng lai
     */
    Intent classify(String history, String latest, AgentState state, Map<String, Object> context) {
        String system = library.systemPrompt() + "\n\n" + library.intentPrompt() + """

                Phân loại latest_message trước. Chỉ dùng conversation và last_query để hiểu câu nối tiếp
                như 'loại nào rẻ hơn'. Không lặp ý định cũ, không lấy tên món từ lịch sử khi khách đổi chủ đề.
                Nếu câu mới không liên quan mua thực phẩm, trả {"scope":"OUT_OF_SCOPE","intents":[]}.
                Không dùng các từ chung như 'cách', 'làm sao', 'how' làm tên sản phẩm.
                """;
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("latest_message", latest);
        input.put("conversation", history);
        if (state != null && state.lastQuery() != null) input.put("last_query", state.lastQuery());
        input.put("shopping_context", context);
        // Câu nhiều ý sinh nhiều "requests" nên cần đủ token; JSON hỏng (thường do bị cắt) thì thử lại một lần.
        ModelReply reply = model.call(system, model.json(input), 1800, 0F, "INTENT");
        JsonNode json = model.parseJson(reply.text());
        if (json == null || !json.path("intents").isArray() || !json.path("scope").isString()) {
            model.record(reply, "FAILED", "INTENT_PARSE");
            reply = model.call(system, model.json(input) + "\n\nChỉ trả đúng một JSON hợp lệ, ngắn gọn, tối đa 6 requests.",
                    1800, 0F, "INTENT");
            json = model.parseJson(reply.text());
        }
        if (json == null || !json.path("intents").isArray() || !json.path("scope").isString()) {
            model.record(reply, "FAILED", "INTENT_PARSE");
            throw new IllegalStateException("Invalid intent response");
        }
        if ("OUT_OF_SCOPE".equals(json.path("scope").asString())) {
            model.record(reply, "SUCCEEDED", null);
            return new Intent(List.of(), mapper.createObjectNode(), mapper.createArrayNode(), false, null);
        }
        Intent intent = IntentParser.parse(json, mapper);
        if (!"SHOPPING".equals(json.path("scope").asString()) || intent.intents().isEmpty()) {
            model.record(reply, "FAILED", "INTENT_UNKNOWN");
            throw new IllegalStateException("Unknown shopping intent");
        }
        model.record(reply, "SUCCEEDED", null);
        return intent;
    }

    /**
     * Bối cảnh giúp model hiểu câu ngắn của khách: loại khách (nhà hàng, quán cà phê…), 5 từ khóa tìm gần nhất
     * và hồ sơ thói quen giao diện. Lỗi đọc DB thì bỏ qua phần đó.
     */
    Map<String, Object> shoppingContext(UUID customerId, UiProfile profile) {
        Map<String, Object> context = new LinkedHashMap<>();
        try {
            customers.findById(customerId).map(UserProfile::getCustomerType)
                    .ifPresent(type -> context.put("customer_type", type.name()));
            List<String> recent = searches.findTop5ByUserIdOrderBySearchedAtDescIdDesc(customerId).stream()
                    .map(UserSearchHistory::getKeyword).toList();
            if (!recent.isEmpty()) context.put("recent_searches", recent);
        } catch (DataAccessException exception) {
            log.warn("Customer shopping context unavailable: {}", exception.getClass().getSimpleName());
        }
        if (profile.personalized()) context.put("ui_profile", profile.toPrompt(Map.of()));
        return context;
    }
}
