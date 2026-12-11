package com.se203730.mvc.generateuibe.features.ai.service.tools;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thông tin mua hàng tính sẵn từ dữ liệu có thật của một sản phẩm (dòng /products của ProductSearchTool):
 * giá đang áp dụng, tiết kiệm theo bậc giá sỉ, giá theo kg, tồn kho đủ cho bao nhiêu lần đặt tối thiểu.
 *
 * <p>Backend tính để model chỉ việc đọc lại: mọi con số model nói ra đều có trong nguồn (AnswerComposer
 * kiểm tra điều đó). Số tiền làm tròn tới đồng, phần trăm làm tròn tới số nguyên.
 */
public final class ProductInsights {
    private ProductInsights() {
    }

    public static Map<String, Object> of(Map<String, Object> row) {
        Map<String, Object> insights = new LinkedHashMap<>();
        BigDecimal unitPrice = effectivePrice(row);
        if (unitPrice != null) insights.put("unitPrice", whole(unitPrice));

        List<Map<String, Object>> tiers = tierSavings(row.get("priceTiers"), unitPrice);
        if (!tiers.isEmpty()) insights.put("bulkTiers", tiers);

        BigDecimal netWeightKg = netWeightKg(row);
        // Bán theo KG thì giá đã là giá/kg; khối lượng tịnh lúc đó chỉ là quy cách gói, không dùng để chia.
        if (unitPrice != null && netWeightKg != null && !"KG".equals(row.get("unitCode"))) {
            insights.put("pricePerKg", whole(unitPrice.divide(netWeightKg, 0, RoundingMode.HALF_UP)));
        }

        BigDecimal available = number(row.get("availableQuantity"));
        BigDecimal moq = number(row.get("minOrderQuantity"));
        if (available != null && moq != null && moq.signum() > 0) {
            insights.put("minimumOrdersInStock", available.divide(moq, 0, RoundingMode.DOWN).longValue());
        }
        return insights;
    }

    /**
     * Giá khách trả cho 1 đơn vị: giá khuyến mãi khi đang áp dụng và thấp hơn giá niêm yết, không thì giá niêm yết.
     * Giống trang chi tiết: khuyến mãi không cộng dồn với giá sỉ.
     */
    static BigDecimal effectivePrice(Map<String, Object> row) {
        BigDecimal list = number(row.get("listPrice"));
        BigDecimal sale = number(row.get("salePrice"));
        if (Boolean.TRUE.equals(row.get("saleActive")) && sale != null && (list == null || sale.compareTo(list) < 0)) {
            return sale;
        }
        return list;
    }

    /** Mỗi bậc giá sỉ rẻ hơn giá đang áp dụng: từ bao nhiêu đơn vị, giá mỗi đơn vị, tiết kiệm bao nhiêu. */
    private static List<Map<String, Object>> tierSavings(Object value, BigDecimal unitPrice) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (!(value instanceof List<?> tiers) || unitPrice == null || unitPrice.signum() <= 0) return result;
        for (Object item : tiers) {
            if (!(item instanceof Map<?, ?> tier)) continue;
            BigDecimal price = number(tier.get("unitPrice"));
            BigDecimal from = number(tier.get("minQuantity"));
            if (price == null || from == null || price.compareTo(unitPrice) >= 0) continue;
            BigDecimal saved = unitPrice.subtract(price);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("fromQuantity", from.stripTrailingZeros().toPlainString());
            row.put("unitPrice", whole(price));
            row.put("savedPerUnit", whole(saved));
            row.put("savedPercent", saved.multiply(BigDecimal.valueOf(100))
                    .divide(unitPrice, 0, RoundingMode.HALF_UP).longValue());
            result.add(row);
        }
        return result;
    }

    private static BigDecimal netWeightKg(Map<String, Object> row) {
        Object facts = row.get("facts");
        BigDecimal weight = facts instanceof Map<?, ?> map ? number(map.get("netWeightKg")) : null;
        return weight != null && weight.signum() > 0 ? weight : null;
    }

    private static long whole(BigDecimal value) {
        return value.setScale(0, RoundingMode.HALF_UP).longValue();
    }

    private static BigDecimal number(Object value) {
        if (value instanceof BigDecimal number) return number;
        if (value instanceof Number number) return new BigDecimal(number.toString());
        return null;
    }
}
