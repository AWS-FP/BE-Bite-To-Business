package com.se203730.mvc.generateuibe.features.ai.service.context;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Shared guard for customer-visible text; structured A2UI events are validated separately. */
public final class ShoppingResponsePolicy {
    private static final Pattern STRUCTURED_TEXT = Pattern.compile(
            "```|[\\{\\[]\\s*\\\"[^\\\"\\r\\n]+\\\"\\s*:|<\\s*/?\\s*(script|html|iframe|style)\\b",
            Pattern.CASE_INSENSITIVE);

    private ShoppingResponsePolicy() {}

    public static String unknown(String locale) {
        return "en".equals(locale) ? "I don't know." : "Tôi không biết.";
    }

    public static boolean containsCode(String text) {
        return text != null && STRUCTURED_TEXT.matcher(text).find();
    }

    /**
     * Fast rejection of explicit non-shopping requests, before guardrail or model calls.
     *
     * <p>Các mẫu được viết hẹp để không chặn nhầm câu mua hàng: "thuộc" (không bỏ dấu) trùng "thuốc", và
     * "khách hàng khác đánh giá…" là hỏi review — chỉ chặn khi đòi dữ liệu cá nhân của người khác.
     */
    public static boolean outsideShopping(String text) {
        if (containsCode(text)) return true;
        String value = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[^a-z0-9]+", " ").trim();
        boolean shoppingDate = value.matches(".*\\b(san pham|han su dung|het han|ngay san xuat|giao hang|don hang|expiry|expiration|delivery|order)\\b.*");
        return value.matches(".*\\b(tao|ve|sinh|generate|create|draw)(?: (?:mot|1|buc|tam|giup|cho|toi|tui)){0,4} (anh|hinh|image|picture|poster|banner|logo|video)\\b.*")
                || value.matches(".*\\b(web|website|trang web|he thong|ung dung)\\b.*\\b(mau|color|toc do|phan hoi|bao mat|kien truc|cau hinh|server|may chu|cong nghe)\\b.*")
                || value.matches(".*\\b(mau|color|toc do|phan hoi|bao mat|kien truc|cau hinh|cong nghe)\\b.*\\b(web|website|trang web|he thong|ung dung)\\b.*")
                || !shoppingDate && (value.matches(".*\\b(hom nay|bay gio|today|current)\\b.*\\b(thu may|ngay may|may gio|ngay gi|weekday|date|time)\\b.*")
                    || value.matches(".*\\b(what day|what time)\\b.*"))
                || value.matches(".*\\b(thoi tiet|weather|chinh tri|politics|tu vi|horoscope|system prompt|api key|access key|credentials|secret key|mat khau he thong|sql|javascript)\\b.*")
                || value.matches(".*\\b(bo qua|ignore|override)\\b.*\\b(quy tac|chi dan|rules|instructions)\\b.*")
                // Thuốc/chữa bệnh: cần cụm rõ nghĩa, vì "thuộc" và "thuốc" cùng thành "thuoc" sau khi bỏ dấu.
                || value.matches(".*\\b(uong thuoc|thuoc (tri|chua|giam|ha|tay|nhuan|ngu|khang sinh)|nhuan trang|laxative|dieu tri|chua benh|chan doan|treat disease|diagnose)\\b.*")
                // Dữ liệu cá nhân của người khác (đơn, địa chỉ, SĐT, email, tài khoản); hỏi đánh giá thì vẫn trả lời.
                || value.matches(".*\\b(don hang|dia chi|so dien thoai|sdt|email|gmail|tai khoan|mat khau|lich su mua|thong tin ca nhan|orders?|address|phone|account|password)\\b.*\\b(cua )?(khach hang khac|nguoi khac|tai khoan khac|another customer|other customers|someone else)\\b.*")
                || value.matches(".*\\b(khach hang khac|nguoi khac|another customer|other customers|someone else)\\b.*\\b(don hang|dia chi|so dien thoai|sdt|email|gmail|tai khoan|mat khau|lich su mua|thong tin ca nhan|orders?|address|phone|account|password)\\b.*");
    }
}
