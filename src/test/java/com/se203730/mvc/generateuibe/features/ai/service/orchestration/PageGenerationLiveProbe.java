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
    private static final List<String> REQUESTS = List.of(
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
        for (String request : REQUESTS) {
            List<Map<String, Object>> events = new ArrayList<>();
            RunAgentInput input = new RunAgentInput(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                    List.of(new RunAgentInput.ChatMessage("user", request)),
                    new RunAgentInput.AgentState("vi", null, null, null, null, null, false, null, null, null),
                    "page");
            long started = System.currentTimeMillis();
            pipeline.run(input, null, events::add);
            Object snapshot = events.stream().filter(event -> "STATE_SNAPSHOT".equals(event.get("type")))
                    .reduce((first, second) -> second).map(event -> event.get("snapshot")).orElse(null);
            System.out.println("PROBE | " + request + " | " + (System.currentTimeMillis() - started) + "ms | "
                    + snapshot);
        }
    }
}
