package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static com.se203730.mvc.generateuibe.features.ai.service.orchestration.IntentCodes.*;

import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.AgentState;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.se203730.mvc.generateuibe.features.ai.dto.RunAgentInput.ChatMessage;
import com.se203730.mvc.generateuibe.features.ai.service.tools.PageDataTool;
import com.se203730.mvc.generateuibe.features.ai.service.tools.NutritionCriteria;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductKnowledgeService.AttributeQuery;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool.SearchResult;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import com.se203730.mvc.generateuibe.features.ai.service.context.ShoppingResponsePolicy;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Hàm thuần đọc ý định, từ khóa và số lượng trong câu của khách. Không gọi DB hay model. */
final class AgentRules {
    private AgentRules() {}

    // ---------- Hằng số và mẫu câu (so trên câu đã bỏ dấu, chữ thường; xem normalized) ----------

    /** Số lượt hội thoại gần nhất gửi kèm cho model. */
    static final int HISTORY_TURNS = 3;
    /** Đặt nhanh tối đa bao nhiêu mặt hàng trong một câu. */
    static final int QUICK_ORDER_MAX_ITEMS = 10;
    /** Danh sách riêng của khách; trang chủ đã có bán chạy, flash sale, danh mục, combo nên khối nhúng không lặp lại. */
    static final Set<String> PERSONAL_LISTS = Set.of("/forYou", "/recentlyViewed", "/reorder", "/favorites");
    /** Mã đơn vị bán → chữ tiếng Việt hiển thị cho khách. */
    static final Map<String, String> UNIT_VI = Map.ofEntries(Map.entry("KG", "kg"), Map.entry("BOTTLE", "chai"),
            Map.entry("PIECE", "cái"), Map.entry("PACK", "gói"), Map.entry("TRAY", "khay"), Map.entry("BOX", "hộp"),
            Map.entry("BAG", "túi"), Map.entry("CAN", "lon"), Map.entry("TIN", "hộp thiếc"), Map.entry("TUB", "hũ"),
            Map.entry("CASE", "thùng"), Map.entry("COMBO", "combo"));

    /** "Đặt hết số lượng hiện có", "lấy toàn bộ hàng còn trong kho", "all available stock". */
    static final Pattern ALL_STOCK = Pattern.compile(
            "\\b(het|toan bo|tat ca)\\b[a-z ]{0,25}?\\b(hien co|con lai|dang co|trong kho|ton kho|kho con)\\b"
                    + "|\\ball (the )?(available|remaining|in stock|stock)\\b|\\bentire stock\\b");
    /** Từ cho thấy khách muốn so sánh: "so sánh", "vs", "bên nào ngon hơn"… */
    static final Pattern COMPARE_CUE = Pattern.compile(
            "\\b(so sanh|so voi|vs|versus|compare|hay hon|tot hon|ngon hon|ben nao|hang nao|thuong hieu nao|which brand)\\b");
    /** Nhắc tới danh sách yêu thích của khách. */
    static final Pattern FAVORITES = Pattern.compile(
            "\\b(yeu thich|ua thich|da luu|tha tim|favou?rites?|wish ?list|saved)\\b");
    /** Động từ đặt hàng: "đặt", "mua", "thêm", "order"… */
    static final Pattern ORDER_VERB = Pattern.compile(
            "\\b(dat|mua|them|lay|cho vao gio|bo vao gio|order|buy|add|get)\\b");
    /** "Mỗi món 5 thùng", "each 10": số lượng áp cho từng món. */
    static final Pattern EACH_QUANTITY = Pattern.compile(
            "\\b(?:moi|each|per)\\b[^0-9]{0,40}?(\\d+)\\b");
    /** "Được yêu thích nhất", "most favorite": món bán chạy chung, không phải danh sách yêu thích của khách. */
    static final Pattern POPULAR = Pattern.compile(
            "\\b(yeu thich nhat|ua thich nhat|duoc \\w+ ?\\w* ?yeu thich|duoc yeu thich|most|popular|best)\\b");
    static final Pattern DIGITS = Pattern.compile("\\d+");

    /**
     * Lựa chọn hiển thị của phiên: điều khách vừa nói (slot) thắng trạng thái FE gửi lại.
     * Chỉ nhận view grid/table và density compact/comfortable; giá trị khác bị bỏ.
     */
    static Map<String, Object> preference(Intent intent, AgentState state) {
        Map<String, Object> preference = new LinkedHashMap<>();
        String view = slot(intent, "target_view");
        String density = slot(intent, "density");
        if (view.isBlank() && state != null && state.view() != null) view = state.view();
        if (density.isBlank() && state != null && state.density() != null) density = state.density();
        if (Set.of("grid", "table").contains(view)) preference.put("view", view);
        if (Set.of("compact", "comfortable").contains(density)) preference.put("density", density);
        return preference;
    }

    static String navigateText(String page, String locale) {
        boolean en = "en".equals(locale);
        return switch (page) {
            case "cart" -> en ? "You can review items, packages, coupons and totals on the cart page."
                    : "Bạn xem sản phẩm, chia gói giao, áp coupon và kiểm tra tổng tiền ở trang giỏ hàng.";
            case "orders" -> en ? "Your orders, package status and return requests are on the orders page."
                    : "Đơn hàng, trạng thái từng gói và yêu cầu trả hàng nằm ở trang đơn hàng của bạn.";
            case "profile" -> en ? "You can update your delivery address in your profile."
                    : "Bạn cập nhật địa chỉ giao hàng trong trang hồ sơ.";
            default -> en ? "You can browse all products in the catalog." : "Bạn xem toàn bộ sản phẩm ở trang danh mục.";
        };
    }

    /**
     * Chế độ chat: chọn cách xử lý theo intent. Có intent tìm/so sánh/xem giá → tạo UI; giỏ/đơn/hồ sơ → điều
     * hướng bằng câu cố định; chức năng chưa có → nói chưa hỗ trợ; còn lại → trả lời từ business context.
     */
    static Route route(Intent intent) {
        if (intent.intents().contains("CHECK_SHELF_LIFE") || intent.intents().contains("GET_COMPLIANCE_DOCS")) return Route.GENERATE_UI;
        if (intent.intents().stream().anyMatch(UI_INTENTS::contains)) {
            return Route.GENERATE_UI;
        }
        if (intent.intents().contains("CHECK_PROMOTIONS") && !slot(intent, "product_name").isBlank()) {
            return Route.GENERATE_UI;
        }
        if (intent.intents().stream().anyMatch(NAVIGATE_PAGES::containsKey)) {
            return Route.NAVIGATE;
        }
        if (intent.intents().stream().anyMatch(UNSUPPORTED_INTENTS::contains)) {
            return Route.UNSUPPORTED;
        }
        return Route.ANSWER;
    }

    static boolean wantsQuickOrder(Intent intent) {
        if (intent.intents().contains("ADD_TO_CART")) return true;
        return intent.intents().contains("CREATE_RFQ")
                && (!slot(intent, "product_name").isBlank() || intent.slots().path("product_names").size() > 0);
    }

    // "Thêm sữa và kiểm tra giá trứng": chỉ sữa được đưa vào giỏ.
    private static final Set<String> ORDER_ACTIONS = Set.of("ADD_TO_CART", "CREATE_RFQ");

    static List<WantedItem> wantedItems(Intent intent) {
        if (intent.needsClarification()) return List.of();
        List<WantedItem> items = new ArrayList<>();
        for (JsonNode part : intent.requests()) {
            if (!ORDER_ACTIONS.contains(part.path("intent").asString(""))) continue;
            String subject = part.path("subject").asString("").trim();
            if (subject.isBlank() || items.stream().anyMatch(item -> item.subject().equalsIgnoreCase(subject))) continue;
            JsonNode quantity = part.path("quantity");
            items.add(new WantedItem(subject, quantity.isNumber() && quantity.asDouble() > 0
                    ? quantity.decimalValue() : null));
        }
        if (intent.requests().isEmpty()) {
            List<String> names = new ArrayList<>(wordList(intent.slots().path("product_names")));
            if (names.isEmpty() && !slot(intent, "product_name").isBlank()) names.add(slot(intent, "product_name"));
            JsonNode quantity = intent.slots().path("quantity");
            for (String name : names) {
                items.add(new WantedItem(name, names.size() == 1 && quantity.isNumber() && quantity.asDouble() > 0
                        ? quantity.decimalValue() : null));
            }
        }
        return items.stream().limit(QUICK_ORDER_MAX_ITEMS).toList();
    }

    static boolean wantsComparison(Intent intent, String latest) {
        return intent.intents().contains("COMPARE_PRODUCTS") || COMPARE_CUE.matcher(normalized(latest)).find();
    }

    // Các hàm dưới đây đọc slot do model hiểu trước (khách nói kiểu nào cũng được),
    // regex chỉ là dự phòng khi model không trả slot.

    /** Khách muốn lấy hết số lượng còn trong kho: slot quantity_mode=all_available, hoặc câu khớp ALL_STOCK. */
    static boolean wantsAllStock(Intent intent, String latest) {
        return "all_available".equals(slot(intent, "quantity_mode")) || ALL_STOCK.matcher(normalized(latest)).find();
    }

    /** Khách muốn đặt các món trong danh sách yêu thích của mình: slot source=favorites, hoặc regex. */
    static boolean wantsFavoritesOrder(Intent intent, String latest) {
        String text = normalized(latest);
        boolean favorites = "favorites".equals(slot(intent, "source"))
                || FAVORITES.matcher(text).find() && !POPULAR.matcher(text).find();
        return favorites && (wantsQuickOrder(intent) || ORDER_VERB.matcher(text).find());
    }

    /** "Mỗi món 2": số lượng cho từng món; không nói thì dùng số lượng chung (nếu có), còn không thì MOQ. */
    static java.math.BigDecimal eachQuantity(Intent intent, String latest) {
        JsonNode perItem = intent.slots().path("each_quantity");
        if (perItem.isNumber() && perItem.asDouble() > 0) return perItem.decimalValue();
        Matcher each = EACH_QUANTITY.matcher(normalized(latest));
        if (each.find()) {
            java.math.BigDecimal value = new java.math.BigDecimal(each.group(1));
            if (value.signum() > 0) return value;
        }
        JsonNode quantity = intent.slots().path("quantity");
        return quantity.isNumber() && quantity.asDouble() > 0 ? quantity.decimalValue() : null;
    }

    static java.math.BigDecimal decimal(Object value, java.math.BigDecimal fallback) {
        if (value instanceof java.math.BigDecimal number) return number;
        if (value instanceof Number number) return new java.math.BigDecimal(number.toString());
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new java.math.BigDecimal(text);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    static String plain(java.math.BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    static String unitLabel(String code, boolean en) {
        return en ? code.toLowerCase(java.util.Locale.ROOT) : UNIT_VI.getOrDefault(code, code.toLowerCase(java.util.Locale.ROOT));
    }

    static Set<String> numbers(String text) {
        Set<String> values = new java.util.HashSet<>();
        Matcher matcher = DIGITS.matcher(text);
        while (matcher.find()) values.add(matcher.group());
        return values;
    }

    /** Tên sản phẩm đang hiển thị (ngữ cảnh cho bước dịch), tối đa 20. */
    /** Khách hỏi về dinh dưỡng (criteria hoặc info_topics có nutrition). */
    static boolean wantsNutrition(Intent intent) {
        return wordList(intent.slots().path("criteria")).contains("nutrition")
                || wordList(intent.slots().path("info_topics")).contains("nutrition");
    }

    static List<String> productNames(Map<String, Object> model) {
        List<String> names = new ArrayList<>();
        java.util.ArrayDeque<Object> stack = new java.util.ArrayDeque<>();
        stack.push(model);
        while (!stack.isEmpty() && names.size() < 20) {
            Object value = stack.pop();
            if (value instanceof Map<?, ?> map) {
                Object name = map.get("name");
                if (map.get("productId") != null && name != null && !names.contains(String.valueOf(name)))
                    names.add(String.valueOf(name));
                map.values().forEach(child -> {
                    if (child != null) stack.push(child);
                });
            } else if (value instanceof List<?> list) {
                list.forEach(child -> {
                    if (child != null) stack.push(child);
                });
            }
        }
        return names;
    }

    static PageDataTool.PageData homeOnly(PageDataTool.PageData data) {
        Map<String, Integer> lists = new LinkedHashMap<>();
        data.lists().forEach((path, count) -> {
            if (PERSONAL_LISTS.contains(path) && count > 0) lists.put(path, count);
        });
        Map<String, Object> summary = new LinkedHashMap<>();
        data.summary().forEach((key, value) -> {
            if (!key.startsWith("/") || lists.containsKey(key)) summary.put(key, value);
        });
        return new PageDataTool.PageData(data.dataModel(), summary, lists, data.query(), data.sort(), data.productNames());
    }

    /**
     * Câu cần câu trả lời văn bản thật sự (không chỉ "tìm thấy N sản phẩm"): hỏi thông tin/chính sách, nhiều ý,
     * nhờ khuyên chọn ("cái nào hợp … hơn", "có nên…") hoặc hỏi đánh giá của khách khác.
     */
    static boolean wantsGroundedAnswer(Intent intent, String latest) {
        if (intent.intents().stream().anyMatch(code -> GROUNDED_INTENTS.contains(code) || POLICY_INTENTS.contains(code)))
            return true;
        Set<String> distinct = new java.util.HashSet<>();
        intent.requests().forEach(part -> distinct.add(part.path("intent").asString("")));
        if (distinct.size() >= 2 || intent.slots().path("info_topics").size() > 0) return true;
        return wantsReviews(intent, latest) || normalized(latest).matches(
                ".*\\b(nen|phu hop|hop voi|tot hon|ngon hon|hon|khac nhau|khac gi|tai sao|vi sao|bao lau|the nao|nhu nao|"
                        + "co duoc khong|which|better|should|why|how long|difference|how to use|suggest dishes|cach dung|nau gi|che bien)\\b.*");
    }

    static boolean wantsReviews(Intent intent, String latest) {
        for (JsonNode topic : intent.slots().path("info_topics"))
            if (topic.asString("").startsWith("review")) return true;
        return normalized(latest).matches(".*\\b(danh gia|review|reviews|nhan xet|feedback|cham diem)\\b.*");
    }

    static List<Map<String, Object>> rows(SearchResult result) {
        Object rows = result.dataModel().get("products");
        return rows instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
    }

    static String normalized(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[^a-z0-9]+", " ").trim();
    }

    static boolean unrelatedQuestion(String latest) {
        String text = normalized(latest);
        return text.matches(".*\\b(cach (de )?co nguoi yeu|lam sao (de )?co nguoi yeu|cach tan gai|"
                + "how (do i|to|can i) (get|find) (a )?(girlfriend|boyfriend|date))\\b.*");
    }

    static boolean asksForBestSellers(String latest) {
        return normalized(latest).matches("(?:(?:cho|toi|tui|minh|xem|goi y|tim|top|cac|nhung|san pham|mon|nao|hang|"
                + "show|me|the|some|what|are|your|our|products|here) )*"
                + "(?:ban chay(?: nhat)?|best sellers?|best selling|most popular|famous)"
                + "(?: (?:products|items|now|on|the|website|site|shop|tren|web|cua|hien nay|la gi|nao|di|voi))*");
    }


    static boolean isGeneralBrowse(String latest) {
        return Set.of("goi y trang mua sam phu hop voi toi", "goi y cho toi", "goi y cho tui", "trang chu", "goi y mua sam",
                "show me products", "personalized homepage", "home", "browse products").contains(normalized(latest));
    }

    static String effectiveSort(Intent intent, String latest) {
        String text = normalized(latest);
        if (text.matches(".*\\b(re nhat|gia thap nhat|cheapest|lowest price)\\b.*")) return "price_asc";
        if (text.matches(".*\\b(nhieu.*(review|danh gia)|(review|danh gia).*nhieu|most reviewed)\\b.*")) return "most_reviewed";
        return slot(intent, "sort");
    }

    static List<String> infoTopics(Intent intent, String latest) {
        List<String> topics = new ArrayList<>();
        if (intent.intents().contains("CHECK_SHELF_LIFE")) {
            topics.add("storage");
            topics.add("technical");
        }
        if (intent.intents().contains("GET_COMPLIANCE_DOCS")) topics.add("compliance");
        if (NutritionCriteria.parse(latest).active()) topics.add("nutrition");
        intent.slots().path("info_topics").forEach(topic -> {
            if (Set.of("nutrition", "description", "storage", "origin", "technical", "compliance").contains(topic.asString()))
                topics.add(topic.asString());
        });
        String text = normalized(latest);
        if (text.matches(".*\\b(dinh duong|suc khoe|healthy|nutrition)\\b.*")) {
            topics.add("nutrition");
            topics.add("description");
        }
        if (!slot(intent, "purpose").isBlank() || !slot(intent, "recommendation_goal").isBlank()) topics.add("description");
        return topics.stream().distinct().toList();
    }

    /** Only broaden general healthy requests; never discard a specific dietary condition. */
    static boolean isBroadHealthyRequest(String text) {
        String normalized = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd')
                .replaceAll("[^a-z0-9]+", " ").trim();
        boolean healthIntent = normalized.matches(".*\\b(healthy|health|khoe|lanh manh|dinh duong)\\b.*");
        if (!healthIntent) return false;
        String remainder = normalized.replaceAll(
                "\\b(san|pham|thuc|an|do|mon|hang|loai|nao|co|khong|ko|khong|k|tot|cho|suc|khoe|healthy|health|lanh|manh|dinh|duong|tu|nhien|ban|tim|kiem|minh|toi|tui|gi|goi|y|muon|can|xin|xem|voi|nhe|a|duoc|of|food|foods|product|products|healthy|health|for|me|any|some|are|there|do|you|have|please|recommend|show)\\b", " ")
                .replaceAll("\\s+", "").trim();
        return remainder.isEmpty();
    }

    /** Đọc slot attributes của bước ý định; không có điều kiện thuộc tính nào thì trả null (tìm theo tên). */
    static AttributeQuery attributes(Intent intent, List<String> keywords) {
        JsonNode node = intent.slots().path("attributes");
        if (!node.isObject()) {
            return null;
        }
        AttributeQuery query = new AttributeQuery(words(node.path("origin")), words(node.path("storage")),
                words(node.path("contains")), words(node.path("nutrient")), words(node.path("compliance")),
                keywords.isEmpty() ? null : keywords);
        AttributeQuery onlyAttributes = new AttributeQuery(query.origin(), query.storage(), query.contains(),
                query.nutrient(), query.compliance(), null);
        return onlyAttributes.isEmpty() ? null : query;
    }

    /** Slot có thể là chuỗi hoặc mảng chuỗi; tối đa 6 từ, bỏ chuỗi rỗng. */
    static List<String> words(JsonNode node) {
        List<String> words = new ArrayList<>();
        if (node.isString() && !node.asString().isBlank()) {
            words.add(node.asString().trim());
        } else if (node.isArray()) {
            node.forEach(item -> {
                if (item.isString() && !item.asString().isBlank() && words.size() < 6) {
                    words.add(item.asString().trim());
                }
            });
        }
        return words.isEmpty() ? null : words;
    }

    /** Như {@link #words} nhưng slot trống trả danh sách rỗng (words trả null để AttributeQuery hiểu là "không lọc"). */
    static List<String> wordList(JsonNode node) {
        List<String> words = words(node);
        return words == null ? List.of() : words;
    }

    /** Câu chữ ngắn đi kèm khối UI trong chat; dựng cố định từ số kết quả, không để model viết số. */
    /** Từ khách kiêng/dị ứng (slot excludes), vd ["heo", "thịt heo", "pork"]. */
    static List<String> excludes(Intent intent) {
        List<String> words = words(intent.slots().path("excludes"));
        return words == null ? List.of() : words;
    }

    /** Khách nói chi phí eo hẹp, muốn giá mềm (slot budget=low). */
    static boolean lowBudget(Intent intent) {
        return "low".equals(slot(intent, "budget"));
    }

    /** Khách muốn mua nhiều để được giá sỉ / chiết khấu theo số lượng (slot prefer_tier_discount). */
    static boolean preferTierDiscount(Intent intent) {
        return intent.slots().path("prefer_tier_discount").asBoolean(false);
    }

    /** Câu nói thêm sau kết quả: đã loại món nào, món nào chưa rõ thành phần, đã ưu tiên gì. */
    /** Câu giải thích khi kết quả là phương án dự phòng (xem fallbackNote trong summary); rỗng nếu không có. */
    static String fallbackNote(SearchResult result) {
        Object note = result.summary().get("fallbackNote");
        return note instanceof String text ? text : "";
    }

    static String attributeFallbackNote(AttributeQuery attributes, List<String> keywords, String locale) {
        List<String> asked = new ArrayList<>();
        for (List<String> group : java.util.Arrays.asList(attributes.origin(), attributes.storage(),
                attributes.contains(), attributes.nutrient(), attributes.compliance())) {
            if (group != null && !group.isEmpty()) asked.add(group.get(0));
        }
        String what = String.join(", ", asked);
        String product = String.join(", ", keywords);
        return "en".equals(locale)
                ? "No " + product + " in the catalog has documented " + what + " yet, so I can't confirm that. "
                    + "Here are the " + product + " products available; check each product's details."
                : "Chưa có " + product + " nào ghi rõ thông tin " + what + " nên mình chưa xác nhận được. "
                    + "Đây là các " + product + " hiện có, bạn xem thông tin từng món nhé.";
    }

    static String recommendFallbackNote(String locale) {
        return "en".equals(locale)
                ? "I couldn't find an exact fit, so here are the closest products in the catalog."
                : "Mình chưa tìm được món khớp hẳn yêu cầu, đây là các món gần nhất trong danh mục.";
    }

    static String needsNote(SearchResult result, Intent intent, String locale) {
        boolean en = "en".equals(locale);
        List<String> notes = new ArrayList<>();
        List<String> excluded = excludes(intent);
        if (!excluded.isEmpty()) {
            String words = String.join(", ", excluded);
            notes.add(en ? "I left out products that mention " + words + "."
                    : "Mình đã bỏ các sản phẩm có ghi " + words + ".");
            Object rows = result.summary().get("products");
            long unknown = rows instanceof List<?> list ? list.stream()
                    .filter(row -> row instanceof Map<?, ?> map && Boolean.TRUE.equals(map.get("ingredientsUnknown")))
                    .count() : 0;
            if (unknown > 0) {
                notes.add(en ? unknown + " of them have no ingredient details yet, so please check the label before use."
                        : unknown + " sản phẩm chưa có thông tin thành phần, bạn kiểm tra nhãn trước khi dùng nhé.");
            }
        }
        if (preferTierDiscount(intent)) {
            notes.add(en ? "Products with bulk-price tiers are listed first."
                    : "Món có giá sỉ theo số lượng được xếp lên trước.");
        }
        if (lowBudget(intent)) {
            notes.add(en ? "Lower prices come first." : "Giá thấp được xếp lên trước.");
        }
        return String.join(" ", notes);
    }

    static String summaryText(SearchResult result, String question, String locale) {
        boolean en = "en".equals(locale);
        if (question != null && !question.isBlank()) {
            return question;
        }
        if (result.resultCount() == 0) {
            return en ? "I couldn't find a matching product." : "Mình chưa tìm thấy sản phẩm phù hợp.";
        }
        if (result.query() == null) {
            Object query = result.dataModel().get("query");
            Object sort = query instanceof Map<?, ?> params ? params.get("sort") : null;
            if ("price_asc".equals(sort)) return en ? "Products ordered by lowest price." : "Các sản phẩm được xếp theo giá thấp nhất.";
            if ("most_reviewed".equals(sort)) return en ? "Products with the most reviews." : "Các sản phẩm có nhiều lượt đánh giá nhất.";
            return en ? "Here are the latest products." : "Đây là các sản phẩm mới nhất.";
        }
        return en ? "Found " + result.resultCount() + " products for “" + result.query() + "”."
                : "Mình tìm thấy " + result.resultCount() + " sản phẩm cho “" + result.query() + "”.";
    }

    /** Chỉ lấy câu khách gần nhất. Không đưa lời quảng cáo, giá cũ hoặc lỗi của AI trở lại prompt. */
    static String history(List<ChatMessage> messages) {
        List<String> recent = new ArrayList<>();
        for (int i = messages.size() - 2; i >= 0 && recent.size() < HISTORY_TURNS; i--) {
            ChatMessage message = messages.get(i);
            if (!"user".equals(message.role()) || message.content() == null) continue;
            String content = message.content().trim();
            if (unrelatedQuestion(content) || ShoppingResponsePolicy.outsideShopping(content)
                    || asksForBestSellers(content)) break;
            if (!content.isBlank()) recent.add("user: " + content.substring(0, Math.min(content.length(), 300)));
        }
        java.util.Collections.reverse(recent);
        return String.join("\n", recent);
    }

    static String slot(Intent intent, String name) {
        JsonNode value = intent.slots().path(name);
        return value.isString() ? value.asString().trim() : "";
    }
}
