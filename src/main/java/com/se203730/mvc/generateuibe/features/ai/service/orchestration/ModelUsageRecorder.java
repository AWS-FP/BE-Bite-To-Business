package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient;
import com.se203730.mvc.generateuibe.features.ai.client.BedrockClient.ModelReply;
import com.se203730.mvc.generateuibe.features.ai.repository.AiModelRequestRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Ghi mỗi lần gọi model vào ai_model_requests, kèm lượt hỏi (run_id), cuộc trò chuyện (thread_id) và bước (stage).
 *
 * <p>Pipeline chạy trọn một lượt hỏi trên một luồng, nên run/thread/stage được giữ trong ThreadLocal:
 * {@link #begin} lúc bắt đầu lượt, {@link #stage} trước mỗi lần gọi model, {@link #end} trong finally.</p>
 *
 * <p>ThreadLocal là biến mà mỗi luồng có một bản riêng. Nhờ vậy nhiều khách hỏi cùng lúc (mỗi người một luồng)
 * không bị lẫn runId của nhau, và không phải truyền runId qua tham số của mọi hàm trong pipeline.
 * Bắt buộc gọi {@link #end} trong finally, nếu không luồng được dùng lại sẽ mang runId cũ.</p>
 * Lỗi ghi log không bao giờ làm hỏng câu trả lời cho khách.
 */
@Component
@Slf4j
public class ModelUsageRecorder {
    private record Context(String runId, String threadId, String stage) {
    }

    private static final ThreadLocal<Context> CONTEXT = new ThreadLocal<>();

    private final BedrockClient bedrock;
    private final AiModelRequestRepository modelRequests;

    public ModelUsageRecorder(BedrockClient bedrock, AiModelRequestRepository modelRequests) {
        this.bedrock = bedrock;
        this.modelRequests = modelRequests;
    }

    public static void begin(String runId, String threadId) {
        CONTEXT.set(new Context(cut(runId, 100), cut(threadId, 100), null));
    }

    /** Bước đang gọi model: INTENT, UI, PAGE, ANSWER, LOCALIZE, RECOMMEND. */
    public static void stage(String stage) {
        Context context = CONTEXT.get();
        CONTEXT.set(new Context(context == null ? null : context.runId(),
                context == null ? null : context.threadId(), cut(stage, 20)));
    }

    public static void end() {
        CONTEXT.remove();
    }

    public void record(ModelReply reply, String status, String errorCode) {
        save(status, errorCode, reply == null ? null : toLong(reply.inputTokens()),
                reply == null ? null : toLong(reply.outputTokens()), reply == null ? null : reply.durationMs(),
                reply == null ? null : toLong(reply.cacheReadTokens()),
                reply == null ? null : toLong(reply.cacheWriteTokens()));
    }

    private void save(String status, String errorCode, Long input, Long output, Long durationMs, Long cacheRead,
            Long cacheWrite) {
        Context context = CONTEXT.get();
        try {
            modelRequests.record(bedrock.modelId(), status, input, output, durationMs, cut(errorCode, 100),
                    context == null ? null : context.runId(), context == null ? null : context.threadId(),
                    context == null ? null : context.stage(), cacheRead, cacheWrite);
        } catch (RuntimeException exception) {
            log.warn("Could not record AI model request: {}", exception.getClass().getSimpleName());
        }
    }

    private static Long toLong(Integer value) {
        return value == null ? null : value.longValue();
    }

    private static String cut(String value, int max) {
        return value != null && value.length() > max ? value.substring(0, max) : value;
    }
}
