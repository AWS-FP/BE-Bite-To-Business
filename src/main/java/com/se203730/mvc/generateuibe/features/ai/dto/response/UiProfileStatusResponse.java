package com.se203730.mvc.generateuibe.features.ai.dto.response;

import java.util.List;

/**
 * Trạng thái hồ sơ thói quen của Customer cho FE: đủ bằng chứng để AI tự dựng khối "Dành riêng cho bạn" chưa,
 * và vài gợi ý câu hỏi rút từ thói quen (tìm kiếm thường xuyên, sản phẩm quan tâm). Không chứa ID nội bộ hay giá.
 *
 * @param personalized     true khi đủ {@code minEvents} sự kiện — FE tự gọi AI dựng trang cá nhân hóa
 * @param evidenceEvents   số tương tác đã ghi trong 60 ngày
 * @param minEvents        ngưỡng tối thiểu để cá nhân hóa
 * @param preferredView    "table" | "grid" | null — kiểu hiển thị khách hay bấm hơn
 * @param interestedIn     tên các sản phẩm khách quan tâm nhất (đã theo locale)
 * @param suggestedPrompts câu gợi ý để mở trang AI ngay (không cần gõ)
 */
public record UiProfileStatusResponse(boolean personalized, long evidenceEvents, int minEvents, String preferredView,
        List<String> frequentSearches, List<String> interestedIn, List<String> suggestedPrompts) {
}
