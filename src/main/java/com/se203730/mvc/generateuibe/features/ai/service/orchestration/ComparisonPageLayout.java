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
 *
 * <p>Thứ tự các khối trên trang:</p>
 * <ol>
 *   <li>Đầu trang: "So sánh A và B".</li>
 *   <li>Nhận xét nhanh: đoạn so sánh bằng chữ, cùng cách trợ lý chat trả lời (chỉ có khi soạn được).</li>
 *   <li>Dinh dưỡng: chỉ khi khách hỏi về dinh dưỡng.</li>
 *   <li>Từng sản phẩm: thẻ đặt cạnh nhau (ProductCompareCards).</li>
 *   <li>Giá và quy cách: bảng so sánh (ProductTable).</li>
 *   <li>Biểu đồ giá: khi có từ 2 sản phẩm có giá.</li>
 * </ol>
 *
 * <p>Lớp này chỉ tạo danh sách component (Map) theo catalog A2UI, không gọi DB hay AI. Nơi gọi tự kiểm tra
 * bằng A2uiValidator trước khi gửi xuống FE.</p>
 */
final class ComparisonPageLayout {

    private ComparisonPageLayout() {
    }

    /** Path trong data model chứa đoạn nhận xét (nơi gọi đặt chữ vào đây; xem A2uiValidator.BINDABLE). */
    static final String VERDICT_PATH = "/comparison/verdict";

    /**
     * @param products   dòng sản phẩm của /products (đã lấy từ DB, đúng thứ tự hiển thị)
     * @param hasVerdict data model có đoạn nhận xét ở {@link #VERDICT_PATH} không
     * @param nutrition  khách có hỏi về dinh dưỡng không
     * @param en         true nếu trang tiếng Anh
     * @return danh sách component, phần tử đầu là root (Column)
     */
    static List<Map<String, Object>> components(List<Map<String, Object>> products, boolean hasVerdict,
            boolean nutrition, boolean en) {
        Map<String, Object> list = Map.of("path", "/products");
        List<Map<String, Object>> components = new ArrayList<>();
        // Id các khối con của root, theo thứ tự hiển thị.
        List<String> blocks = new ArrayList<>();

        // 1. Đầu trang.
        blocks.add("header");
        components.add(Map.of("id", "header", "component", "PageHeader", "variant", "hero",
                "eyebrow", en ? "Quick compare" : "So sánh nhanh",
                "title", title(products, en),
                "subtitle", en ? "Price, pack size and stock side by side so you can choose faster."
                        : "Giá, quy cách và tồn kho đặt cạnh nhau để bạn chọn nhanh hơn."));

        // 2. Nhận xét nhanh (chữ), giống câu trả lời so sánh của trợ lý chat. Chữ nằm trong data model,
        //    component chỉ trỏ tới (bind) chứ không chép chữ vào layout.
        if (hasVerdict) {
            blocks.add("verdict-section");
            components.add(Map.of("id", "verdict-section", "component", "Section", "variant", "highlight",
                    "title", en ? "At a glance" : "Nhận xét nhanh", "child", "verdict"));
            components.add(Map.of("id", "verdict", "component", "Text", "variant", "body",
                    "text", Map.of("path", VERDICT_PATH)));
        }

        // 3. Dinh dưỡng: đặt trước bảng giá vì đó là điều khách hỏi.
        if (nutrition) {
            blocks.add("nutrition-section");
            components.add(Map.of("id", "nutrition-section", "component", "Section",
                    "title", en ? "Nutrition" : "Dinh dưỡng", "child", "nutrition"));
            components.add(Map.of("id", "nutrition", "component", "NutritionTable", "items", list,
                    "maxItems", Math.max(1, Math.min(products.size(), 6))));
        }

        // 4. Thẻ từng sản phẩm: ảnh, giá thật, bậc giá, tồn kho, thêm giỏ, yêu thích.
        blocks.add("cards-section");
        components.add(Map.of("id", "cards-section", "component", "Section",
                "title", en ? "Each product" : "Từng sản phẩm", "child", "cards"));
        components.add(Map.of("id", "cards", "component", "ProductCompareCards", "items", list,
                "maxItems", Math.max(1, Math.min(products.size(), 4)), "showPriceTiers", true));

        // 5. Bảng so sánh giá và quy cách.
        blocks.add("table-section");
        components.add(Map.of("id", "table-section", "component", "Section", "variant", "card",
                "title", en ? "Price and pack size" : "Giá và quy cách",
                "description", en ? "Prices are per selling unit; different pack sizes are not converted."
                        : "Giá tính theo đơn vị bán; quy cách khác nhau chưa được quy đổi.",
                "child", "table"));
        components.add(Map.of("id", "table", "component", "ProductTable", "items", list,
                "columns", List.of("image", "name", "spec", "price", "priceTiers", "moq", "stock")));

        // 6. Biểu đồ giá: cần ít nhất 2 sản phẩm có giá thì mới có gì để so.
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

    /** "So sánh A và B" (tối đa 3 tên); tiêu đề chung nếu chưa có tên nào. */
    static String title(List<Map<String, Object>> products, boolean en) {
        List<String> names = products.stream().map(row -> row.get("name")).filter(name -> name != null)
                .map(String::valueOf).limit(3).toList();
        if (names.isEmpty()) return en ? "Product comparison" : "So sánh sản phẩm";
        String joined = names.size() == 1 ? names.get(0)
                : String.join(", ", names.subList(0, names.size() - 1)) + (en ? " and " : " và ")
                        + names.get(names.size() - 1);
        String title = (en ? "Compare " : "So sánh ") + joined;
        return title.length() > 160 ? title.substring(0, 157) + "..." : title;
    }
}
