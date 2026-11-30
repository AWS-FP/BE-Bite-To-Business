package com.se203730.mvc.generateuibe.features.ai.service.tools;

import com.se203730.mvc.generateuibe.features.ai.repository.ProductShelfLifeRepository;
import com.se203730.mvc.generateuibe.features.ai.repository.ProductShelfLifeRepository.Lot;
import com.se203730.mvc.generateuibe.features.ai.repository.ProductShelfLifeRepository.ShelfLife;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tính hạn còn lại của hàng đang bán: hạn của lô = ngày sản xuất + hạn sử dụng theo nhãn
 * (ví dụ sản xuất 10/01, hạn 3 tháng → hết hạn 10/04; hôm nay 10/02 thì còn 2 tháng).
 * Lô được giao trước là lô nhập sớm nhất còn trong kho, nên báo theo hạn sớm nhất.
 */
@Component
public class ShelfLifeTool {
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Sản phẩm cũ chỉ có dòng chữ, ví dụ "Hạn sử dụng: 12 tháng kể từ ngày sản xuất". */
    private static final Pattern TEXT_DURATION = Pattern.compile("han su dung:\\s*(\\d{1,4})\\s*(ngay|thang|nam)\\b");

    private final ProductShelfLifeRepository repository;

    public ShelfLifeTool(ProductShelfLifeRepository repository) {
        this.repository = repository;
    }

    record Duration(int value, ChronoUnit unit) {
        LocalDate expiry(LocalDate manufacturedOn) {
            return manufacturedOn.plus(value, unit);
        }
    }

    /** Thông tin hạn theo productId; sản phẩm không có hạn sử dụng thì không có trong kết quả. */
    public Map<UUID, Map<String, Object>> describe(Collection<UUID> productIds, boolean english) {
        Map<UUID, Map<String, Object>> result = new HashMap<>();
        if (productIds.isEmpty()) {
            return result;
        }
        Map<UUID, List<Lot>> lots = new HashMap<>();
        repository.lotsOnHand(productIds).forEach(lot -> lots.computeIfAbsent(lot.productId(), id -> new ArrayList<>())
                .add(lot));
        LocalDate today = LocalDate.now(VIETNAM);
        for (ShelfLife shelfLife : repository.shelfLives(productIds)) {
            Duration duration = duration(shelfLife);
            if (duration == null) {
                continue;
            }
            result.put(shelfLife.productId(), describe(duration, lots.getOrDefault(shelfLife.productId(), List.of()),
                    today, english));
        }
        return result;
    }

    private static Map<String, Object> describe(Duration duration, List<Lot> lots, LocalDate today, boolean english) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("shelfLifeDuration", durationText(duration, english));
        List<Lot> dated = lots.stream().filter(lot -> lot.manufacturedOn() != null).toList();
        info.put("lotsInStock", lots.size());
        info.put("undatedLots", lots.size() - dated.size());
        if (dated.isEmpty()) {
            info.put("status", lots.isEmpty() ? "NO_STOCK" : "NO_MANUFACTURE_DATE");
            return info;
        }
        Lot next = dated.stream().min(Comparator.comparing(lot -> duration.expiry(lot.manufacturedOn()))).orElseThrow();
        LocalDate expiry = duration.expiry(next.manufacturedOn());
        long daysLeft = ChronoUnit.DAYS.between(today, expiry);
        info.put("status", daysLeft < 0 ? "EXPIRED" : "OK");
        info.put("manufacturedOn", next.manufacturedOn().format(DATE));
        info.put("expiresOn", expiry.format(DATE));
        info.put("daysLeft", daysLeft);
        info.put("remaining", remainingText(today, expiry, english));
        LocalDate latest = dated.stream().map(lot -> duration.expiry(lot.manufacturedOn())).max(LocalDate::compareTo)
                .orElse(expiry);
        if (!latest.equals(expiry)) {
            info.put("latestExpiresOn", latest.format(DATE));
        }
        return info;
    }

    static Duration duration(ShelfLife shelfLife) {
        if (shelfLife.value() != null && shelfLife.unit() != null) {
            return new Duration(shelfLife.value(), unit(shelfLife.unit()));
        }
        if (shelfLife.storageVi() == null) {
            return null;
        }
        String folded = Normalizer.normalize(shelfLife.storageVi().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
        Matcher matcher = TEXT_DURATION.matcher(folded);
        if (!matcher.find()) {
            return null;
        }
        int value = Integer.parseInt(matcher.group(1));
        if (value <= 0) {
            return null;
        }
        return new Duration(value, switch (matcher.group(2)) {
            case "ngay" -> ChronoUnit.DAYS;
            case "thang" -> ChronoUnit.MONTHS;
            default -> ChronoUnit.YEARS;
        });
    }

    private static ChronoUnit unit(String code) {
        return switch (code) {
            case "DAY" -> ChronoUnit.DAYS;
            case "MONTH" -> ChronoUnit.MONTHS;
            default -> ChronoUnit.YEARS;
        };
    }

    private static String durationText(Duration duration, boolean english) {
        int value = duration.value();
        if (english) {
            String word = switch (duration.unit()) {
                case DAYS -> "day";
                case MONTHS -> "month";
                default -> "year";
            };
            return value + " " + word + (value == 1 ? "" : "s") + " from the manufacturing date";
        }
        String word = switch (duration.unit()) {
            case DAYS -> "ngày";
            case MONTHS -> "tháng";
            default -> "năm";
        };
        return value + " " + word + " kể từ ngày sản xuất";
    }

    /** "2 tháng", "1 năm 3 tháng 5 ngày", "hết hạn trong hôm nay", "đã quá hạn 4 ngày". */
    static String remainingText(LocalDate today, LocalDate expiry, boolean english) {
        if (expiry.equals(today)) {
            return english ? "expires today" : "hết hạn trong hôm nay";
        }
        if (expiry.isBefore(today)) {
            long days = ChronoUnit.DAYS.between(expiry, today);
            return english ? "expired " + days + " day" + (days == 1 ? "" : "s") + " ago" : "đã quá hạn " + days + " ngày";
        }
        Period period = Period.between(today, expiry);
        List<String> parts = new ArrayList<>();
        add(parts, period.getYears(), english ? "year" : "năm", english);
        add(parts, period.getMonths(), english ? "month" : "tháng", english);
        add(parts, period.getDays(), english ? "day" : "ngày", english);
        return String.join(" ", parts);
    }

    private static void add(List<String> parts, int value, String word, boolean english) {
        if (value > 0) {
            parts.add(value + " " + word + (english && value != 1 ? "s" : ""));
        }
    }
}
