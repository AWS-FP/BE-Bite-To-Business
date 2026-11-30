package com.se203730.mvc.generateuibe.features.ai.service.tools;

import com.se203730.mvc.generateuibe.features.ai.repository.BrandInsightRepository;
import com.se203730.mvc.generateuibe.features.ai.repository.BrandInsightRepository.BrandRow;
import com.se203730.mvc.generateuibe.features.ai.repository.BrandInsightRepository.ProductStats;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Thương hiệu cho trợ lý AI: nhận ra tên thương hiệu trong câu khách, lấy sản phẩm đang bán của một thương hiệu
 * (đặt cả thương hiệu) và so sánh hai thương hiệu theo đúng ngữ cảnh:
 * <ul>
 *     <li>Cùng bán một loại hàng (cùng danh mục): so số món bán chạy, số đơn 90 ngày và đánh giá trong phần trùng.</li>
 *     <li>Chỉ cùng nhóm lớn (ví dụ cùng "Thịt" nhưng bò với heo): so ở mức nhóm và nói rõ không trùng loại.</li>
 *     <li>Không có hàng nào cạnh tranh nhau: không so, nêu mỗi bên bán gì.</li>
 * </ul>
 * Mọi con số lấy từ DB; không có dữ liệu thì nói chưa đủ dữ liệu, không suy đoán.
 */
@Component
public class BrandInsightTool {
    private static final long CACHE_MS = 5 * 60_000L;
    private static final int MIN_REVIEWS_FOR_VERDICT = 3;

    private final BrandInsightRepository repository;
    private final ProductSearchTool products;
    private volatile List<BrandRow> cachedBrands = List.of();
    private volatile long cachedAt;

    public BrandInsightTool(BrandInsightRepository repository, ProductSearchTool products) {
        this.repository = repository;
        this.products = products;
    }

    /** Thương hiệu được nhắc trong câu (khớp nguyên cụm, không dấu), theo thứ tự xuất hiện. */
    public List<BrandRow> mentioned(String text) {
        String haystack = " " + fold(text) + " ";
        List<Map.Entry<Integer, BrandRow>> hits = new ArrayList<>();
        // Tên dài khớp trước để "Vissan Premium" không bị tính thêm thành "Vissan".
        List<BrandRow> brands = brands().stream()
                .sorted(Comparator.comparingInt((BrandRow brand) -> fold(brand.name()).length()).reversed()).toList();
        for (BrandRow brand : brands) {
            String name = fold(brand.name());
            if (name.length() < 2) continue;
            int at = haystack.indexOf(" " + name + " ");
            if (at < 0) continue;
            haystack = haystack.substring(0, at + 1) + "#".repeat(name.length()) + haystack.substring(at + 1 + name.length());
            hits.add(Map.entry(at, brand));
        }
        return hits.stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
    }

    /** Sản phẩm đang bán của thương hiệu, cùng dạng dòng với kết quả tìm kiếm (giá/tồn mới nhất). */
    public List<Map<String, Object>> productsOf(UUID brandId, String locale, int limit) {
        return products.byIds(repository.publishedProductIds(brandId, limit), locale);
    }

    /** Câu trả lời so sánh hai thương hiệu theo ngữ cảnh (xem mô tả lớp). */
    public String compare(BrandRow first, BrandRow second, String locale) {
        boolean en = "en".equals(locale);
        List<ProductStats> a = repository.productStats(first.id());
        List<ProductStats> b = repository.productStats(second.id());
        if (a.isEmpty() || b.isEmpty()) {
            BrandRow empty = a.isEmpty() ? first : second;
            return en ? empty.name() + " has no products on sale at Bite to Business right now, so the two brands can't be compared."
                    : empty.name() + " hiện chưa có sản phẩm nào đang bán trên Bite to Business nên chưa so sánh được.";
        }
        Set<UUID> sharedLeaf = intersect(a, b, ProductStats::categoryId);
        if (!sharedLeaf.isEmpty()) {
            return comparison(first, second, filter(a, p -> sharedLeaf.contains(p.categoryId())),
                    filter(b, p -> sharedLeaf.contains(p.categoryId())), a, b, false, en);
        }
        Set<UUID> sharedRoot = intersect(a, b, ProductStats::rootId);
        if (!sharedRoot.isEmpty()) {
            return comparison(first, second, filter(a, p -> sharedRoot.contains(p.rootId())),
                    filter(b, p -> sharedRoot.contains(p.rootId())), a, b, true, en);
        }
        return en
                ? "I can't compare " + first.name() + " and " + second.name()
                        + " because they don't sell any products that compete with each other:\n"
                        + "- " + first.name() + " sells: " + categories(a, false, true) + "\n"
                        + "- " + second.name() + " sells: " + categories(b, false, true)
                        + "\n\nWould you like to see the products of one of them?"
                : "Mình không so sánh được " + first.name() + " và " + second.name()
                        + " vì hai thương hiệu không có sản phẩm nào cạnh tranh trực tiếp với nhau:\n"
                        + "- " + first.name() + " bán: " + categories(a, false, false) + "\n"
                        + "- " + second.name() + " bán: " + categories(b, false, false)
                        + "\n\nBạn muốn xem sản phẩm của thương hiệu nào không?";
    }

    private String comparison(BrandRow first, BrandRow second, List<ProductStats> a, List<ProductStats> b,
            List<ProductStats> allA, List<ProductStats> allB, boolean groupOnly, boolean en) {
        Side left = side(first, a);
        Side right = side(second, b);
        StringBuilder text = new StringBuilder();
        String shared = categories(a, groupOnly, en);
        if (en) {
            text.append("Comparing ").append(first.name()).append(" and ").append(second.name())
                    .append(" on what they both sell: ").append(shared).append(" (orders from the last 90 days).");
            if (groupOnly) text.append("\nThey sell different kinds within this group (").append(first.name()).append(": ")
                    .append(categories(a, false, true)).append("; ").append(second.name()).append(": ")
                    .append(categories(b, false, true)).append("), so this is a group-level comparison.");
        } else {
            text.append("So sánh ").append(first.name()).append(" và ").append(second.name())
                    .append(" ở nhóm hàng cả hai cùng bán: ").append(shared).append(" (số đơn 90 ngày gần nhất).");
            if (groupOnly) text.append("\nHai bên bán loại khác nhau trong nhóm này (").append(first.name()).append(": ")
                    .append(categories(a, false, false)).append("; ").append(second.name()).append(": ")
                    .append(categories(b, false, false)).append("), nên đây là so sánh chung theo nhóm.");
        }
        text.append("\n\n").append(line(left, en)).append("\n").append(line(right, en)).append("\n\n");
        text.append(salesVerdict(left, right, en)).append("\n").append(ratingVerdict(left, right, en));
        if (!groupOnly) {
            Map<UUID, List<ProductStats>> byCategory = new LinkedHashMap<>();
            a.forEach(p -> byCategory.computeIfAbsent(p.categoryId(), id -> new ArrayList<>()).add(p));
            b.forEach(p -> byCategory.computeIfAbsent(p.categoryId(), id -> new ArrayList<>()).add(p));
            if (byCategory.size() > 1) {
                text.append(en ? "\n\nBy category:" : "\n\nTheo từng loại:");
                byCategory.values().forEach(rows -> {
                    ProductStats any = rows.get(0);
                    Side l = side(first, filter(rows, p -> a.contains(p)));
                    Side r = side(second, filter(rows, p -> b.contains(p)));
                    text.append("\n- ").append(en ? any.categoryEn() : any.categoryVi()).append(": ")
                            .append(first.name()).append(" ").append(l.products).append(en ? " items, " : " món, ")
                            .append(l.orders).append(en ? " orders" : " đơn").append(" · ")
                            .append(second.name()).append(" ").append(r.products).append(en ? " items, " : " món, ")
                            .append(r.orders).append(en ? " orders" : " đơn");
                });
            }
        }
        String extraA = outside(allA, a, en);
        String extraB = outside(allB, b, en);
        if (!extraA.isEmpty() || !extraB.isEmpty()) {
            text.append(en ? "\n\nNot included (no competing product on the other side):" : "\n\nKhông tính vào so sánh (bên kia không bán loại này):");
            if (!extraA.isEmpty()) text.append("\n- ").append(first.name()).append(": ").append(extraA);
            if (!extraB.isEmpty()) text.append("\n- ").append(second.name()).append(": ").append(extraB);
        }
        return text.toString();
    }

    private record Side(String name, int products, long bestsellers, long orders, long reviews, BigDecimal rating) {
    }

    private static Side side(BrandRow brand, List<ProductStats> rows) {
        long reviews = rows.stream().mapToLong(ProductStats::reviews).sum();
        BigDecimal weighted = rows.stream().filter(p -> p.averageRating() != null)
                .map(p -> p.averageRating().multiply(BigDecimal.valueOf(p.reviews())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal rating = reviews == 0 ? null : weighted.divide(BigDecimal.valueOf(reviews), 1, RoundingMode.HALF_UP);
        return new Side(brand.name(), rows.size(), rows.stream().filter(ProductStats::bestseller).count(),
                rows.stream().mapToLong(ProductStats::orders).sum(), reviews, rating);
    }

    private static String line(Side side, boolean en) {
        String rating = side.rating == null ? (en ? "no reviews yet" : "chưa có đánh giá")
                : (en ? "rated " : "đánh giá ") + side.rating.toPlainString() + "/5 (" + side.reviews
                        + (en ? " reviews)" : " lượt)");
        return en
                ? "- " + side.name + ": " + side.products + " products · " + side.bestsellers + " in the site's top "
                        + BrandInsightRepository.BESTSELLER_RANK + " bestsellers · " + side.orders + " orders · " + rating
                : "- " + side.name + ": " + side.products + " sản phẩm · " + side.bestsellers + " món trong top "
                        + BrandInsightRepository.BESTSELLER_RANK + " bán chạy của web · " + side.orders + " đơn · " + rating;
    }

    private static String salesVerdict(Side a, Side b, boolean en) {
        if (a.orders == 0 && b.orders == 0) {
            return en ? "- Bestsellers: neither brand has orders in this group in the last 90 days, so there is no sales leader yet."
                    : "- Bán chạy: cả hai chưa có đơn nào ở nhóm này trong 90 ngày, nên chưa xác định được bên bán chạy hơn.";
        }
        int byBest = Long.compare(a.bestsellers, b.bestsellers);
        int winner = byBest != 0 ? byBest : Long.compare(a.orders, b.orders);
        if (winner == 0) {
            return en ? "- Bestsellers: about even (" + a.orders + " vs " + b.orders + " orders)."
                    : "- Bán chạy: ngang nhau (" + a.orders + " so với " + b.orders + " đơn).";
        }
        Side lead = winner > 0 ? a : b;
        Side other = winner > 0 ? b : a;
        return en ? "- Sells better: " + lead.name + " (" + lead.bestsellers + " bestseller(s), " + lead.orders
                        + " orders vs " + other.orders + ")."
                : "- Bán chạy hơn: " + lead.name + " (" + lead.bestsellers + " món bán chạy, " + lead.orders
                        + " đơn so với " + other.orders + ").";
    }

    private static String ratingVerdict(Side a, Side b, boolean en) {
        boolean aEnough = a.reviews >= MIN_REVIEWS_FOR_VERDICT;
        boolean bEnough = b.reviews >= MIN_REVIEWS_FOR_VERDICT;
        if (!aEnough && !bEnough) {
            return en ? "- Ratings: not enough reviews yet (at least " + MIN_REVIEWS_FOR_VERDICT + " per brand) to say which is rated better."
                    : "- Đánh giá: chưa đủ lượt đánh giá (cần ít nhất " + MIN_REVIEWS_FOR_VERDICT + " mỗi bên) để kết luận bên nào tốt hơn.";
        }
        if (aEnough != bEnough) {
            Side rated = aEnough ? a : b;
            Side other = aEnough ? b : a;
            return en ? "- Ratings: only " + rated.name + " has enough reviews (" + rated.rating.toPlainString() + "/5); "
                            + other.name + " has " + other.reviews + "."
                    : "- Đánh giá: chỉ " + rated.name + " có đủ lượt đánh giá (" + rated.rating.toPlainString() + "/5); "
                            + other.name + " mới có " + other.reviews + " lượt.";
        }
        int compared = a.rating.compareTo(b.rating);
        if (compared == 0) {
            return en ? "- Ratings: even at " + a.rating.toPlainString() + "/5." : "- Đánh giá: ngang nhau, " + a.rating.toPlainString() + "/5.";
        }
        Side lead = compared > 0 ? a : b;
        Side other = compared > 0 ? b : a;
        return en ? "- Rated better: " + lead.name + " (" + lead.rating.toPlainString() + "/5 vs " + other.rating.toPlainString() + ")."
                : "- Được đánh giá tốt hơn: " + lead.name + " (" + lead.rating.toPlainString() + "/5 so với "
                        + other.rating.toPlainString() + ").";
    }

    private static String outside(List<ProductStats> all, List<ProductStats> compared, boolean en) {
        List<ProductStats> rest = filter(all, p -> !compared.contains(p));
        return rest.isEmpty() ? "" : categories(rest, false, en);
    }

    private static String categories(List<ProductStats> rows, boolean root, boolean en) {
        Set<String> names = new LinkedHashSet<>();
        for (ProductStats row : rows) {
            names.add(root ? (en ? row.rootEn() : row.rootVi()) : (en ? row.categoryEn() : row.categoryVi()));
        }
        return String.join(", ", names);
    }

    private static Set<UUID> intersect(List<ProductStats> a, List<ProductStats> b, Function<ProductStats, UUID> key) {
        Set<UUID> left = a.stream().map(key).collect(Collectors.toSet());
        return b.stream().map(key).filter(left::contains).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static List<ProductStats> filter(List<ProductStats> rows, Predicate<ProductStats> keep) {
        return rows.stream().filter(keep).toList();
    }

    private List<BrandRow> brands() {
        long now = System.currentTimeMillis();
        if (cachedBrands.isEmpty() || now - cachedAt > CACHE_MS) {
            cachedBrands = repository.brands();
            cachedAt = now;
        }
        return cachedBrands;
    }

    private static String fold(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[^a-z0-9]+", " ").trim();
    }
}
