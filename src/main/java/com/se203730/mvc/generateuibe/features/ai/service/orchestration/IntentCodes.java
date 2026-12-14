package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import java.util.Map;
import java.util.Set;

/**
 * Các nhóm mã ý định mà bước nhận diện (prompts/intent.md) có thể trả về.
 * Nhóm quyết định câu được trả lời theo cách nào (xem {@link Route} và {@link AgentRules#route}).
 */
final class IntentCodes {
    private IntentCodes() {
    }

    /** Ý định cần dựng khối sản phẩm (danh sách, bảng, thẻ…). */
    static final Set<String> UI_INTENTS = Set.of("SHOW_BEST_SELLERS", "SEARCH_PRODUCT", "FILTER_PRODUCTS", "ASK_PRODUCT_INFO",
            "CHECK_TIER_PRICE", "CHECK_STOCK_AVAILABILITY", "CHECK_MOQ_AND_SPEC", "COMPARE_PRODUCTS",
            "CHANGE_UI_PREFERENCE", "ADD_TO_CART", "RECOMMEND_SUBSTITUTE", "RECOMMEND_BUNDLE");

    /** Ý định chỉ cần mở một trang có sẵn: mã ý định → trang (cart, orders, profile). */
    static final Map<String, String> NAVIGATE_PAGES = Map.ofEntries(
            Map.entry("VIEW_CART", "cart"), Map.entry("MODIFY_CART", "cart"),
            Map.entry("UPDATE_CART_QUANTITY", "cart"), Map.entry("CALCULATE_CART_TOTAL", "cart"),
            Map.entry("APPLY_COUPON", "cart"), Map.entry("CREATE_RFQ", "cart"), Map.entry("MANAGE_PACKAGE", "cart"),
            Map.entry("PREVIEW_PACKAGE_SPLIT", "cart"), Map.entry("INITIATE_PAYMENT", "orders"),
            Map.entry("TRACK_ORDER", "orders"), Map.entry("TRACK_ORDER_PACKAGES", "orders"),
            Map.entry("SEARCH_ORDER_HISTORY", "orders"), Map.entry("REQUEST_EINVOICE", "orders"),
            Map.entry("REPORT_DELIVERY_ISSUE", "orders"), Map.entry("UPDATE_BILLING_INFO", "profile"),
            Map.entry("MANAGE_BRANCH_ADDRESS", "profile"), Map.entry("UPDATE_DELIVERY_NOTES", "profile"));

    /** Việc trợ lý chưa hỗ trợ: trả lời "chưa làm được" thay vì đoán. */
    static final Set<String> UNSUPPORTED_INTENTS = Set.of("CANCEL_ORDER", "CANCEL_RFQ",
            "UPDATE_DELIVERY_SLOT", "UPDATE_ORDER_ADDRESS", "CHECK_CREDIT_LIMIT", "CHECKOUT_WITH_CREDIT",
            "CHECK_LOYALTY_TIER", "SETUP_RECURRING_ORDER", "REORDER_PAST_ORDER", "REORDER_WITH_MODIFICATION");

    /** Câu hỏi chính sách/dịch vụ: trả lời bằng chữ từ business-context. */
    static final Set<String> POLICY_INTENTS = Set.of("INQUIRE_POLICY", "CHECK_RFQ_STATUS",
            "ESTIMATE_SHIPPING_FEE", "CHECK_MOV_AND_SHIPPING", "CHECK_SHELF_LIFE", "GET_COMPLIANCE_DOCS",
            "CHECK_PROMOTIONS");

    /** Câu hỏi về sản phẩm cần trả lời bằng dữ liệu thật (mô tả, bảo quản, chứng từ…) kèm khối sản phẩm. */
    static final Set<String> GROUNDED_INTENTS = Set.of("ASK_PRODUCT_INFO", "RECOMMEND_SUBSTITUTE",
            "RECOMMEND_BUNDLE", "CHECK_SHELF_LIFE", "GET_COMPLIANCE_DOCS");

    /** Câu hỏi về đơn/giao hàng của chính khách: trả lời từ đơn thật (OrderStatusTool). */
    static final Set<String> ORDER_INTENTS = Set.of("TRACK_ORDER", "TRACK_ORDER_PACKAGES", "SEARCH_ORDER_HISTORY",
            "INITIATE_PAYMENT", "REPORT_DELIVERY_ISSUE");
}
