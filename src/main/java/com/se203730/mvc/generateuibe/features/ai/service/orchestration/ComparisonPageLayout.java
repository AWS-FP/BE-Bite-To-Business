package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bố cục cố định cho trang so sánh sản phẩm (trang /ai khi khách hỏi "so sánh A và B").
 *
 * <p>Vì sao không để AI tự xếp bố cục cho trang này: model thường chỉ trả về tiêu đề + một bảng, hay sai
 * id và phải gọi lại (mất ~30 giây). Trang so sánh luôn cần cùng các khối, nên dựng thẳng từ dữ liệu:
 * nhanh, ổn định và đủ chức năng (thẻ có ảnh, giá theo bậc, nút thêm giỏ, nút yêu thích).</p>
 * <p>Lớp này chỉ tạo danh sách component (Map) theo catalog A2UI, không gọi DB hay AI. Nơi gọi tự kiểm tra
 * bằng A2uiValidator trước khi gửi xuống FE.</p>
 */
final class ComparisonPageLayout {

    private ComparisonPageLayout() {
    }

    /**
     * @param products   dòng sản phẩm của /products (đã lấy từ DB, đúng thứ tự hiển thị)
     * @param nutrition  khách có hỏi về dinh dưỡng không
     * @param en         true nếu trang tiếng Anh
     * @return danh sách component, phần tử đầu là root (Column)
     */
    static List<Map<String, Object>> components(List<Map<String, Object>> products,
            boolean nutrition, boolean en) {
        Map<String, Object> list = Map.of("path", "/products");
        List<Map<String, Object>> components = new ArrayList<>();
        // Id các khối con của root, theo thứ tự hiển thị.
        List<String> blocks = new ArrayList<>();

        // Đầu trang.
        blocks.add("header");
        components.add(Map.of("id", "header", "component", "PageHeader", "variant", "hero",
                "eyebrow", en ? "Quick compare" : "So sánh nhanh",
                "title", title(products, en),
                "subtitle", en ? "Price, pack size and stock side by side so you can choose faster."
                        : "Giá, quy cách và tồn kho đặt cạnh nhau để bạn chọn nhanh hơn."));

        // Dinh dưỡng: đặt trước bảng giá vì đó là điều khách hỏi.
        if (nutrition) {
            blocks.add("nutrition-section");
            components.add(Map.of("id", "nutrition-section", "component", "Section",
                    "title", en ? "Nutrition" : "Dinh dưỡng", "child", "nutrition"));
            components.add(Map.of("id", "nutrition", "component", "NutritionTable", "items", list,
                    "maxItems", Math.max(1, Math.min(products.size(), 6))));
        }

        // Bảng so sánh giá và quy cách.
        blocks.add("table-section");
        components.add(Map.of("id", "table-section", "component", "Section", "variant", "card",
                "title", en ? "Price and pack size" : "Giá và quy cách",
                "description", en ? "Prices are per selling unit; different pack sizes are not converted."
                        : "Giá tính theo đơn vị bán; quy cách khác nhau chưa được quy đổi.",
                "child", "table"));
        components.add(Map.of("id", "table", "component", "ProductTable", "items", list,
                "columns", List.of("image", "name", "spec", "price", "priceTiers", "moq", "stock")));

        // Thẻ từng sản phẩm: ảnh, giá thật, bậc giá, tồn kho, thêm giỏ, yêu thích.
        blocks.add("cards-section");
        components.add(Map.of("id", "cards-section", "component", "Section",
                "title", en ? "Each product" : "Từng sản phẩm", "child", "cards"));
        components.add(Map.of("id", "cards", "component", "ProductCompareCards", "items", list,
                "maxItems", Math.max(1, Math.min(products.size(), 4)), "showPriceTiers", true));

        // Biểu đồ giá: cần ít nhất 2 sản phẩm có giá thì mới có gì để so.
        long priced = products.stream().filter(row -> Boolean.TRUE.equals(row.get("priceAvailable"))).count();
        if (priced >= 2) {
            blocks.add("chart-section");
            components.add(Map.of("id", "chart-section", "component", "Section",
                    "title", en ? "Price per selling unit" : "Giá theo đơn vị bán", "child", "chart"));
            components.add(Map.of("id", "chart", "component", "ProductPriceChart", "items", list,
                    "metric", "price", "maxItems", (int) Math.min(products.size(), 8)));
        }

        components.add(0, Map.of("id", "root", "component", "Column", "children", blocks));
        return components;
    }

    static String title(List<Map<String, Object>> products, boolean en) {
        List<String> names = products.stream().map(row -> row.get("name")).filter(name -> name != null)
                .map(String::valueOf).limit(3).toList();
        if (names.isEmpty()) return en ? "Product comparison" : "So sánh sản phẩm";
        String joined = names.size() == 1 ? names.get(0)
                : String.join(", ", names.subList(0, names.size() - 1)) + (en ? " and " : " và ")
                        + names.get(names.size() - 1);
        String title = (en ? "Compare " : "So sánh ") + joined;
        if (products.size() > 3 || title.length() > 72) {
            return en ? "Compare " + products.size() + " products" : "So sánh " + products.size() + " sản phẩm";
        }
        return title;
    }
}
