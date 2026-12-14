package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient;
import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient.ModelReply;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Cửa duy nhất để các service AI gọi model Bedrock.
 *
 * <p>Mỗi lần gọi đều được ghi vào bảng ai_model_requests (token, thời gian, thành công hay lỗi) qua
 * {@link ModelUsageRecorder}, để biết một câu hỏi tốn bao nhiêu.</p>
 */
@Component
class ModelGateway {
    private final BedrockClient bedrock;
    private final ModelUsageRecorder usage;
    private final ObjectMapper mapper;

    ModelGateway(BedrockClient bedrock, ModelUsageRecorder usage, ObjectMapper mapper) {
        this.bedrock = bedrock;
        this.usage = usage;
        this.mapper = mapper;
    }

    /**
     * Gọi model một lượt. Lỗi thì ghi FAILED rồi ném tiếp để nơi gọi dùng phương án dự phòng.
     *
     * @param stage tên bước để thống kê: INTENT, UI, PAGE, LOCALIZE, RECOMMEND…
     */
    ModelReply call(String system, String user, int maxTokens, float temperature, String stage) {
        ModelUsageRecorder.stage(stage);
        try {
            return bedrock.converse(system, user, maxTokens, temperature);
        } catch (RuntimeException exception) {
            usage.record(null, "FAILED", stage + "_" + exception.getClass().getSimpleName());
            throw exception;
        }
    }

    /** Ghi kết quả của một lượt gọi (SUCCEEDED/FAILED + mã lỗi). Lỗi ghi log không làm hỏng request. */
    void record(ModelReply reply, String status, String errorCode) {
        usage.record(reply, status, errorCode);
    }

    /** Lấy JSON object đầu tiên trong câu trả lời của model (bỏ chữ thừa, markdown quanh nó); không đọc được thì null. */
    JsonNode parseJson(String text) {
        if (text == null) {
            return null;
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return mapper.readTree(text.substring(start, end + 1));
        } catch (JacksonException exception) {
            return null;
        }
    }

    /** Đổi object thành chuỗi JSON để đưa vào prompt. */
    String json(Object value) {
        return mapper.writeValueAsString(value);
    }
}
