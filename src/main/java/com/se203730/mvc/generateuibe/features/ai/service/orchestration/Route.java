package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

/** Cách trả lời một câu ở khung chat, chọn theo ý định (xem {@link AgentRules#route}). */
enum Route {
    /** Tìm, so sánh, xem giá… → trả lời kèm khối sản phẩm (A2UI). */
    GENERATE_UI,
    /** Giỏ hàng, đơn hàng, hồ sơ → nút mở trang có sẵn. */
    NAVIGATE,
    /** Chính sách, giao hàng, thanh toán… → câu trả lời bằng chữ. */
    ANSWER,
    /** Việc trợ lý chưa làm được (hủy đơn, đặt định kỳ…). */
    UNSUPPORTED
}
