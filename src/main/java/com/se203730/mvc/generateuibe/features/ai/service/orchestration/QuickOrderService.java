package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.event;
import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.AgUiEvents.sendText;

import com.se203730.mvc.generateuibe.features.ai.repository.BrandInsightRepository.BrandRow;
import com.se203730.mvc.generateuibe.features.ai.service.orchestration.QuickOrderPlan.Picked;
import com.se203730.mvc.generateuibe.features.ai.service.tools.BrandInsightTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.PageDataTool;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Đặt hàng nhanh qua khung chat (chỉ Customer đã đăng nhập).
 *
 * <p>Ba kiểu câu được hỗ trợ:</p>
 * <ul>
 *   <li>Theo tên món: "đặt 20 thùng coca zero và 10 gói mì".</li>
 *   <li>Cả thương hiệu: "đặt tất cả sản phẩm Aquavina".</li>
 *   <li>Danh sách yêu thích: "thêm hết món yêu thích vào giỏ".</li>
 * </ul>
 *
 * <p>BE không sửa giỏ hàng (giỏ nằm ở trình duyệt). BE chỉ chọn đúng sản phẩm, làm tròn số lượng theo MOQ,
 * bước tăng và tồn kho ({@link QuickOrderPlan}), rồi gửi CUSTOM {@code quick_order} để FE thêm vào giỏ và mở
 * trang giỏ hàng. BE kiểm tra lại khi khách lập báo giá.</p>
 */
@Service
class QuickOrderService {
    /** "Tất cả sản phẩm (của thương hiệu) X", "hết các món của X", "everything from X". */
    private static final Pattern ALL_PRODUCTS = Pattern.compile(
            "\\b(tat ca|het|toan bo|all|every|everything)\\b[a-z ]{0,20}?\\b(san pham|mon|mat hang|loai|hang|products?|items?)\\b"
                    + "|\\beverything\\b|\\bca (thuong hieu|hang)\\b|\\bwhole brand\\b");
    private static final int BRAND_ORDER_MAX_ITEMS = 20;

    private final ProductFinder finder;
    private final BrandInsightTool brandInsight;
    private final PageDataTool pageData;
    private final PageWidgets widgets;

    QuickOrderService(ProductFinder finder, BrandInsightTool brandInsight, PageDataTool pageData, PageWidgets widgets) {
        this.finder = finder;
        this.brandInsight = brandInsight;
        this.pageData = pageData;
        this.widgets = widgets;
    }

    /**
     * Xử lý câu nếu đó là yêu cầu đặt nhanh.
     *
     * @param named thương hiệu được nhắc tới trong câu (có thể rỗng)
     * @return true nếu đã trả lời; false nếu câu không phải đặt nhanh (nơi gọi xử lý tiếp như bình thường)
     */
    boolean handle(UUID customerId, Intent intent, String latest, String locale, List<BrandRow> named,
            EventSink sink) throws IOException {
        // Khi còn thiếu thông tin, chỉ hỏi lại. Không tự chọn một sản phẩm thay khách.
        if (intent.needsClarification()) {
            if (!AgentRules.wantsQuickOrder(intent)) return false;
            String question = intent.question();
            if (question == null || question.isBlank()) {
                question = "en".equals(locale) ? "Which product and quantity would you like?"
                        : "Bạn muốn thêm sản phẩm nào và số lượng bao nhiêu?";
            }
            sendText(sink, question);
            return true;
        }
        if (AgentRules.wantsFavoritesOrder(intent, latest)) {
            favoritesOrder(customerId, intent, latest, locale, sink);
            return true;
        }
        if (wantsBrandOrder(intent, latest, named)) {
            brandOrder(named, intent, latest, locale, sink);
            return true;
        }
        boolean orderAllStock = AgentRules.wantsAllStock(intent, latest)
                && AgentRules.ORDER_VERB.matcher(AgentRules.normalized(latest)).find();
        if (!AgentRules.wantsQuickOrder(intent) && !orderAllStock) return false;
        return namedOrder(intent, latest, locale, sink);
    }

    /**
     * Đặt theo tên món. Mỗi tên lấy sản phẩm đầu tiên có giá (không lấy trùng một sản phẩm cho hai tên).
     *
     * @return false nếu câu không nêu được sản phẩm nào
     */
    private boolean namedOrder(Intent intent, String latest, String locale, EventSink sink) throws IOException {
        List<WantedItem> wanted = AgentRules.wantedItems(intent);
        if (wanted.isEmpty()) return false;
        boolean allStock = AgentRules.wantsAllStock(intent, latest);
        List<Picked> picked = new ArrayList<>();
        Set<Object> seen = new HashSet<>();
        for (WantedItem item : wanted) {
            List<Map<String, Object>> found = AgentRules.rows(finder.find(intent, List.of(item.subject()), null, "", locale, 4));
            Map<String, Object> product = found.stream()
                    .filter(row -> Boolean.TRUE.equals(row.get("priceAvailable")) && !seen.contains(row.get("productId")))
                    .findFirst().orElse(null);
            if (product != null) seen.add(product.get("productId"));
            picked.add(new Picked(item.subject(), product, item.quantity(), found, allStock));
        }
        addToCart(picked, "en".equals(locale), sink);
        return true;
    }

    /** Câu nhắc tới thương hiệu + "tất cả sản phẩm" + động từ đặt hàng. */
    private boolean wantsBrandOrder(Intent intent, String latest, List<BrandRow> named) {
        String text = AgentRules.normalized(latest);
        boolean wholeBrand = "whole_brand".equals(AgentRules.slot(intent, "order_scope")) || ALL_PRODUCTS.matcher(text).find();
        return !named.isEmpty() && wholeBrand
                && (AgentRules.wantsQuickOrder(intent) || AgentRules.ORDER_VERB.matcher(text).find());
    }

    /** Mọi sản phẩm đang bán của thương hiệu, mỗi món theo số lượng khách nói hoặc MOQ. */
    private void brandOrder(List<BrandRow> named, Intent intent, String latest, String locale, EventSink sink)
            throws IOException {
        boolean en = "en".equals(locale);
        boolean allStock = AgentRules.wantsAllStock(intent, latest);
        BigDecimal quantity = allStock ? null : AgentRules.eachQuantity(intent, latest);
        List<Picked> picked = new ArrayList<>();
        List<String> empty = new ArrayList<>();
        for (BrandRow brand : named) {
            List<Map<String, Object>> rows = brandInsight.productsOf(brand.id(), locale, BRAND_ORDER_MAX_ITEMS);
            if (rows.isEmpty()) empty.add(brand.name());
            rows.forEach(row -> picked.add(new Picked(String.valueOf(row.get("name")), row, quantity, List.of(), allStock)));
        }
        if (picked.isEmpty()) {
            sendText(sink, en ? String.join(", ", empty) + " has no products on sale right now."
                    : String.join(", ", empty) + " hiện chưa có sản phẩm nào đang bán.");
            return;
        }
        addToCart(picked, en, sink);
    }

    /** Các món khách đã bấm yêu thích. */
    private void favoritesOrder(UUID customerId, Intent intent, String latest, String locale, EventSink sink)
            throws IOException {
        boolean en = "en".equals(locale);
        List<Map<String, Object>> favorites = pageData.favoriteProducts(customerId, locale,
                AgentRules.QUICK_ORDER_MAX_ITEMS);
        if (favorites.isEmpty()) {
            sendText(sink, en
                    ? "You don't have any favorite products yet. Tap the heart on a product to save it, then ask me again."
                    : "Bạn chưa có sản phẩm yêu thích nào. Bấm biểu tượng trái tim trên sản phẩm để lưu, rồi nhắn lại mình nhé.");
            return;
        }
        boolean allStock = AgentRules.wantsAllStock(intent, latest);
        BigDecimal quantity = allStock ? null : AgentRules.eachQuantity(intent, latest);
        List<Picked> picked = favorites.stream()
                .map(row -> new Picked(String.valueOf(row.get("name")), row, quantity,
                        List.<Map<String, Object>>of(), allStock))
                .toList();
        addToCart(picked, en, sink);
    }

    /**
     * Gửi kết quả: câu tóm tắt, CUSTOM quick_order (FE thêm vào giỏ, mở trang giỏ) và khối "lựa chọn tương tự"
     * gắn lên trang giỏ hàng nếu có.
     */
    private void addToCart(List<Picked> picked, boolean en, EventSink sink) throws IOException {
        QuickOrderPlan plan = QuickOrderPlan.prepare(picked, en);
        sendText(sink, plan.message());
        if (plan.items().isEmpty()) return;

        sink.send(event("CUSTOM", "name", "quick_order", "value", Map.of("items", plan.items(), "open", "cart")));
        if (!plan.alternatives().isEmpty()) {
            widgets.sendProducts(sink, "cart", plan.alternatives(),
                    en ? "Similar options" : "Lựa chọn tương tự",
                    en ? "Prefer another version? Swap in one of these."
                            : "Muốn đổi loại khác? Bạn thêm nhanh một trong mấy món này.");
        }
    }
}
