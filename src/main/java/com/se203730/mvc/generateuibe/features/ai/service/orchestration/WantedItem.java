package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import java.math.BigDecimal;

/**
 * Một mặt hàng khách muốn đặt nhanh, ví dụ "20 thùng coca zero".
 *
 * @param subject  tên như khách nói
 * @param quantity số lượng; null nghĩa là đặt mức tối thiểu (MOQ)
 */
record WantedItem(String subject, BigDecimal quantity) {
}
