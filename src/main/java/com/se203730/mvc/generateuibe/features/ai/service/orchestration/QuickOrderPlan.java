package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tính danh sách có thể đặt từ dữ liệu catalog. Không gọi AI, DB hay thay đổi giỏ.
 * FE mới biết khách đã có bao nhiêu hàng trong giỏ và có thêm được hay không.
 */
record QuickOrderPlan(String message, List<Map<String, Object>> items, List<Map<String, Object>> alternatives) {
    /** Một dòng đặt nhanh đã chọn sản phẩm (null = không tìm thấy), kèm kết quả tìm kiếm khác để gợi ý thay thế. */
    record Picked(String subject, Map<String, Object> product, BigDecimal quantity,
            List<Map<String, Object>> found, boolean allStock) {
    }

    static QuickOrderPlan prepare(List<Picked> picked, boolean en) {
        List<Map<String, Object>> items = new ArrayList<>();
        List<Map<String, Object>> alternatives = new ArrayList<>();
        Set<Object> chosen = new HashSet<>();
        List<String> lines = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (Picked item : picked) {
            Map<String, Object> product = item.product();
            List<Map<String, Object>> found = item.found();
            if (product == null) {
                problems.add(en ? "I couldn't find a product for \"" + item.subject() + "\"."
                        : "Mình chưa tìm thấy sản phẩm cho “" + item.subject() + "”.");
                continue;
            }
            if (!Boolean.TRUE.equals(product.get("priceAvailable"))) {
                problems.add(en ? product.get("name") + " has no price yet, so it can't be ordered."
                        : product.get("name") + " hiện chưa có giá bán nên chưa đặt được.");
                continue;
            }
            BigDecimal moq = AgentRules.decimal(product.get("minOrderQuantity"), BigDecimal.ONE);
            BigDecimal step = AgentRules.decimal(product.get("quantityStep"), BigDecimal.ONE);
            if (step.signum() <= 0) step = BigDecimal.ONE;
            BigDecimal stock = AgentRules.decimal(product.get("availableQuantity"), null);
            String name = String.valueOf(product.get("name"));
            String unit = AgentRules.unitLabel(String.valueOf(product.get("unitCode")), en);
            if (stock == null || stock.compareTo(moq) < 0) {
                problems.add(en ? name + " is out of stock right now." : name + " hiện đã hết hàng.");
                continue;
            }
            BigDecimal requested = item.quantity() == null ? moq : item.quantity();
            BigDecimal quantity = allowedQuantity(requested, moq, step, stock, item.allStock());
            String note = quantityNote(item, quantity, moq, step, stock, unit, en);
            chosen.add(product.get("productId"));
            items.add(Map.of("product", product, "quantity", quantity));
            lines.add("- " + name + ": " + AgentRules.plain(quantity) + " " + unit + (note == null ? "" : " (" + note + ")"));
            found.stream().filter(row -> row != product && Boolean.TRUE.equals(row.get("priceAvailable")))
                    .limit(2).forEach(alternatives::add);
        }

        alternatives.removeIf(row -> chosen.contains(row.get("productId")));
        return new QuickOrderPlan(summary(lines, problems, en), items, alternatives.stream().limit(6).toList());
    }

    private static String summary(List<String> lines, List<String> problems, boolean en) {
        StringBuilder text = new StringBuilder();
        if (!lines.isEmpty()) {
            text.append(en ? "Requested quantities after checking stock:\n" : "Số lượng sau khi kiểm tra tồn kho:\n")
                    .append(String.join("\n", lines));
        }
        if (!problems.isEmpty()) {
            if (!text.isEmpty()) text.append("\n\n");
            text.append(String.join("\n", problems));
            if (lines.isEmpty()) text.append(en ? " Could you tell me the exact product name?"
                    : " Bạn cho mình tên sản phẩm cụ thể hơn nhé.");
        }
        return text.toString();
    }

    // Ví dụ: tối thiểu 5, bước 2, còn 10. Các mức hợp lệ là 5, 7, 9.
    private static BigDecimal allowedQuantity(BigDecimal requested, BigDecimal moq, BigDecimal step,
            BigDecimal stock, boolean allStock) {
        BigDecimal max = onGrid(stock, moq, step, RoundingMode.FLOOR);
        if (allStock) return max;
        return onGrid(requested, moq, step, RoundingMode.CEILING).min(max);
    }

    private static String quantityNote(Picked item, BigDecimal quantity, BigDecimal moq, BigDecimal step,
            BigDecimal stock, String unit, boolean en) {
        BigDecimal requested = item.quantity();
        if (item.allStock()) {
                return en ? "all " + AgentRules.plain(stock) + " " + unit + " currently in stock"
                        + (quantity.compareTo(stock) < 0 ? ", rounded down to steps of " + AgentRules.plain(step) : "")
                        : "toàn bộ " + AgentRules.plain(stock) + " " + unit + " đang có trong kho"
                        + (quantity.compareTo(stock) < 0 ? ", làm tròn xuống theo bước " + AgentRules.plain(step) : "");
        }
        if (requested == null) return en ? "minimum order" : "mức đặt tối thiểu";
        if (requested.compareTo(quantity) > 0) {
            return en ? "available for this order: " + AgentRules.plain(quantity)
                    : "kho chỉ đủ đặt " + AgentRules.plain(quantity);
        }
        if (requested.compareTo(moq) < 0) {
            return en ? "minimum order: " + AgentRules.plain(moq) + " " + unit
                    : "đặt tối thiểu " + AgentRules.plain(moq) + " " + unit;
        }
        if (quantity.compareTo(requested) != 0) {
                return en ? "rounded to the order rule: minimum " + AgentRules.plain(moq) + ", steps of " + AgentRules.plain(step)
                        : "làm tròn theo quy định đặt: tối thiểu " + AgentRules.plain(moq) + ", mỗi bước " + AgentRules.plain(step);
            }
        return null;
    }

    /** Số lượng hợp lệ gần nhất trên lưới MOQ, MOQ + bước, MOQ + 2 bước… (CEILING: không ít hơn yêu cầu). */
    private static BigDecimal onGrid(BigDecimal value, BigDecimal moq,
            BigDecimal step, RoundingMode mode) {
        if (value.compareTo(moq) <= 0) return moq;
        BigDecimal steps = value.subtract(moq).divide(step, 0, mode);
        return moq.add(steps.multiply(step)).stripTrailingZeros();
    }
}
