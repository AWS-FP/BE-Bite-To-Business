package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Chạy thật với Bedrock + DB (profile local) để xem trang AI dựng có qua validator không.
 * Mặc định bị bỏ qua; bật bằng biến môi trường AI_LIVE=1. Tốn token thật, chỉ dùng khi điều tra lỗi trang.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "AI_LIVE", matches = "1")
class PageGenerationLiveProbe {
    /** Mặc định; đặt AI_LIVE_REQUESTS="câu 1|câu 2" để thử câu khác. */
    private static final List<String> DEFAULT_REQUESTS = List.of(
            "có ba chỉ bò không",
            "so sánh các loại whipping cream",
            "tìm nguyên liệu nấu lẩu thái cho quán",
            "nước ngọt nào đang giảm giá",
            "phô mai nào giàu canxi",
            "gợi ý đồ khô cho quán cà phê");

    @Autowired
    private GenerativeUiService pipeline;

    @Test
    void generatePages() throws Exception {
        String custom = System.getenv("AI_LIVE_REQUESTS");
        List<String> requests = custom == null || custom.isBlank() ? DEFAULT_REQUESTS : List.of(custom.split("\\|"));
        for (String request : requests) {
            List<Map<String, Object>> events = new ArrayList<>();
            RunAgentInput input = new RunAgentInput(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                    List.of(new RunAgentInput.ChatMessage("user", request)),
                    new RunAgentInput.AgentState("vi", null, null, null, null, null, false, null, null, null),
                    "page");
            long started = System.currentTimeMillis();
            pipeline.run(input, null, events::add);
            Object snapshot = events.stream().filter(event -> "STATE_SNAPSHOT".equals(event.get("type")))
                    .reduce((first, second) -> second).map(event -> event.get("snapshot")).orElse(null);
            events.stream().filter(event -> "TEXT_MESSAGE_CONTENT".equals(event.get("type")))
                    .forEach(event -> System.out.println("PROBE TEXT | " + event.get("delta")));
            System.out.println("PROBE | " + request + " | " + (System.currentTimeMillis() - started) + "ms | "
                    + snapshot);
            // Tóm tắt trang: loại widget, tiêu đề và sản phẩm (kèm có số liệu tham khảo USDA hay không).
            String all = events.toString();
            var components = java.util.regex.Pattern.compile("component=(\\w+)").matcher(all).results()
                    .map(match -> match.group(1)).toList();
            var titles = java.util.regex.Pattern.compile("title=([^,}]+)").matcher(all).results()
                    .map(match -> match.group(1)).distinct().toList();
            var products = java.util.regex.Pattern.compile("sku=([^,}]+), name=([^,}]+)").matcher(all).results()
                    .map(match -> match.group(2)).distinct().toList();
            var references = java.util.regex.Pattern.compile("nutritionReference=\\{source=[^,]+, fdcId=\\d+, food=([^,]+)")
                    .matcher(all).results().map(match -> match.group(1)).distinct().toList();
            System.out.println("PROBE PAGE | components=" + components + " | titles=" + titles);
            System.out.println("PROBE PAGE | products=" + products + " | usda=" + references);
        }
    }
}
