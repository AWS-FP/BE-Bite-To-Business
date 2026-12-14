package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import java.io.IOException;
import java.util.Map;

/**
 * Nơi nhận các event AG-UI mà pipeline AI phát ra (tin nhắn chữ, khối giao diện, trạng thái…).
 * AgentService truyền vào một hàm ghi event ra luồng SSE gửi về trình duyệt.
 */
@FunctionalInterface
public interface EventSink {
    void send(Map<String, Object> event) throws IOException;
}
