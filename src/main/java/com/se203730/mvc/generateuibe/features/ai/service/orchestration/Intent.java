package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Kết quả bước 1 (nhận diện ý định) cho một câu của khách.
 *
 * @param intents            mã ý định, ví dụ SEARCH_PRODUCT, COMPARE_PRODUCTS (xem {@link IntentCodes})
 * @param slots              thông tin trích từ câu: product_name, product_names, target_view, quantity…
 * @param requests           từng yêu cầu nhỏ khi khách hỏi nhiều ý trong một câu (tối đa 6)
 * @param needsClarification model thấy câu còn thiếu thông tin, cần hỏi lại khách
 * @param question           câu hỏi lại gợi ý (có thể null)
 */
record Intent(List<String> intents, JsonNode slots, JsonNode requests, boolean needsClarification, String question) {
}
