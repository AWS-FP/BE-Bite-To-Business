package com.se203730.mvc.generateuibe.features.ai.service.context;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/** Exact short social messages; mixed product questions continue through the shopping pipeline. */
public final class AssistantConversation {
    private static final Set<String> GREETINGS = Set.of(
            "chao", "chao ban", "xin chao", "xin chao ban", "hi", "hello", "hey", "alo",
            "chao shop", "chao em", "xin chao shop", "hello shop", "hi shop", "co ai khong", "ban oi", "shop oi",
            "chao buoi sang", "chao buoi chieu", "chao buoi toi", "good morning", "good afternoon", "good evening",
            "hi there", "hello there", "co ai o day khong", "alo alo");
    private static final Set<String> THANKS = Set.of(
            "cam on", "cam on ban", "cam on nhe", "cam on nhieu", "cam on ban nhe", "thanks",
            "thank you", "thank you very much", "ok cam on", "cam on nha", "thank", "tks", "thanks a lot", "ok thanks");
    private static final Set<String> GOODBYES = Set.of("tam biet", "bye", "goodbye", "hen gap lai", "bye bye", "see you", "chao tam biet");
    private static final Set<String> HELP = Set.of(
            "ban la ai", "ban la ai vay", "ban lam duoc gi", "ban co the giup gi", "giup minh voi",
            "giup tui voi", "help", "what can you do", "who are you", "ban giup duoc gi",
            "ban lam gi duoc", "huong dan", "huong dan mua hang", "lam sao de mua", "how do i order");

    // Từ đệm/xưng hô hay đi kèm câu xã giao ("hello bạn", "chào bạn nha", "cảm ơn shop nhiều nhé").
    private static final Set<String> FILLERS = Set.of(
            "ban", "shop", "em", "anh", "chi", "minh", "ad", "admin", "bot", "tro", "ly", "nha", "nhe", "nhen",
            "nghen", "a", "oi", "ne", "ha", "voi", "nhieu", "lam", "there", "you", "all", "everyone", "so", "much");

    private AssistantConversation() {}

    /** Bỏ từ đệm ở cả hai đầu câu; câu chỉ còn lõi xã giao thì vẫn nhận ra. */
    private static String core(String text) {
        java.util.List<String> words = new java.util.ArrayList<>(java.util.List.of(text.split(" ")));
        while (!words.isEmpty() && FILLERS.contains(words.get(words.size() - 1))) words.remove(words.size() - 1);
        while (words.size() > 1 && FILLERS.contains(words.get(0))) words.remove(0);
        return String.join(" ", words);
    }

    private static boolean matches(Set<String> phrases, String text, String core) {
        return phrases.contains(text) || (!core.isEmpty() && phrases.contains(core));
    }

    public static String reply(String message, String locale) {
        if (message == null || message.isBlank()) return null;
        String text = Normalizer.normalize(message.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[^a-z0-9 ]", " ")
                .replaceAll("\\s+", " ").trim();
        boolean en = "en".equals(locale);
        String core = core(text);
        if (matches(GREETINGS, text, core))
            return en?"Hi! I'm the Bite to Business shopping assistant. What would you like to find today? I can help with products, prices, availability and comparisons.":"Chào bạn! Mình là trợ lý mua hàng của Bite to Business. Bạn đang cần tìm sản phẩm gì? Mình có thể giúp xem giá, tồn kho và so sánh sản phẩm nhé.";
        if (matches(THANKS, text, core))
            return en?"You're welcome! Let me know if you'd like to find or compare anything else.":"Không có gì nha! Nếu cần tìm hay so sánh thêm sản phẩm, bạn cứ nhắn mình nhé.";
        if (matches(GOODBYES, text, core))
            return en?"Goodbye! I'm here whenever you need help shopping.":"Tạm biệt bạn! Khi nào cần tìm sản phẩm, mình luôn sẵn sàng hỗ trợ nhé.";
        if (matches(HELP, text, core))
            return en?"I can help you find products, check prices and stock, compare product details, and understand shopping on Bite to Business. What do you need?":"Mình có thể giúp bạn tìm sản phẩm, xem giá và tồn kho, so sánh thông tin sản phẩm hoặc giải đáp cách mua hàng trên Bite to Business. Bạn cần mình hỗ trợ việc gì?";
        return null;
    }
}
