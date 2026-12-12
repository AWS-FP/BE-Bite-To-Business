package com.se203730.mvc.generateuibe.features.ai.service.tools;

import com.se203730.mvc.generateuibe.common.exception.BusinessException;
import com.se203730.mvc.generateuibe.features.ai.service.context.UiProfileService.UiProfile;
import com.se203730.mvc.generateuibe.features.ai.service.tools.ProductSearchTool.SearchResult;
import com.se203730.mvc.generateuibe.features.ai.service.a2ui.A2uiValidator;
import com.se203730.mvc.generateuibe.features.customer.dto.response.FavoriteProductResponse;
import com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageCategoryResponse;
import com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageComboResponse;
import com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageProductResponse;
import com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageResponse;
import com.se203730.mvc.generateuibe.features.customer.service.FavoriteService;
import com.se203730.mvc.generateuibe.features.customer.service.HomePageService;
import com.se203730.mvc.generateuibe.features.ecommerce.dto.response.ProductPricingResponse;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductPricingService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Tool dữ liệu cho chế độ dựng trang: gom kết quả tìm kiếm, các khối trang chủ, danh mục và yêu thích
 * (chỉ của chính Customer đang đăng nhập) từ service có sẵn. Data model có đủ giá/tồn để renderer bind;
 * summary gửi cho model chỉ có số phần tử và tên.
 */
@Component
@Slf4j
public class PageDataTool {
    private static final int LIST_LIMIT = 8;

    private final ProductSearchTool search;
    private final HomePageService home;
    private final FavoriteService favorites;
    private final ProductPricingService pricing;
    private final ReorderTool reorder;

    public PageDataTool(ProductSearchTool search, HomePageService home, FavoriteService favorites,
            ProductPricingService pricing, ReorderTool reorder) {
        this.search = search;
        this.home = home;
        this.favorites = favorites;
        this.pricing = pricing;
        this.reorder = reorder;
    }

    /**
     * @param productNames tên sản phẩm theo ID trong các danh sách cá nhân, để tóm tắt hồ sơ thói quen cho prompt
     */
    public record PageData(Map<String, Object> dataModel, Map<String, Object> summary, Map<String, Integer> lists,
            String query, String sort, Map<UUID, String> productNames) {
    }

    /**
     * Kết quả khôi phục: dữ liệu theo ngôn ngữ mới và, với mỗi danh sách, vị trí cũ của các phần tử còn lại
     * (kept.get(path).get(i) = chỉ số cũ của phần tử mới thứ i) để sửa các binding /path/N trong bố cục.
     */
    public record Relocalized(PageData data, Map<String, List<Integer>> kept) {
    }

    /** Keep the exact selected IDs/order when changing language; never rerun recommendation selection. */
    public Relocalized relocalize(Map<String, List<String>> selected, String locale, String query) {
        Map<String, Object> model = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Object> publicPage = null;
        Map<String, List<Integer>> kept = new LinkedHashMap<>();
        for (var entry : selected.entrySet()) {
            String path = entry.getKey();
            List<?> rows;
            if (A2uiValidator.PRODUCT_LISTS.contains(path)) {
                rows = search.byIds(entry.getValue().stream().map(UUID::fromString).toList(), locale);
            } else {
                if (!Set.of("/categories", "/home/combos", "/home/banners", "/home/promotions").contains(path))
                    throw new IllegalArgumentException("Unsupported page data source");
                if (publicPage == null) publicPage = build(search.empty(), locale, null, UiProfile.empty()).dataModel();
                Object source = publicPage;
                for (String segment : path.substring(1).split("/")) source = ((Map<?, ?>) source).get(segment);
                Map<String, Object> byId = new LinkedHashMap<>();
                if (source instanceof List<?> list) for (Object value : list) {
                    if (value instanceof Map<?, ?> row) {
                        // FE lưu productId (combo) hoặc id/code; nhận cả ba để khôi phục không lệch.
                        for (String key : List.of("productId", "id", "code"))
                            if (row.get(key) != null) byId.putIfAbsent(String.valueOf(row.get(key)), value);
                    }
                }
                rows = entry.getValue().stream().filter(byId::containsKey).map(byId::get).toList();
            }
            // Sản phẩm ngừng bán/bị gỡ: chỉ bỏ phần tử đó, giữ thứ tự còn lại; bố cục được sửa binding ở nơi gọi.
            List<Integer> keptIndexes = new ArrayList<>();
            List<Object> keptRows = new ArrayList<>();
            for (int i = 0; i < entry.getValue().size(); i++) {
                Object row = rowFor(rows, entry.getValue().get(i));
                if (row != null) {
                    keptIndexes.add(i);
                    keptRows.add(row);
                }
            }
            rows = keptRows;
            kept.put(path, keptIndexes);
            counts.put(path, rows.size());
            if (path.startsWith("/home/")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> homeModel = (Map<String, Object>) model.computeIfAbsent("home", ignored -> new LinkedHashMap<>());
                homeModel.put(path.substring(6), rows);
            } else model.put(path.substring(1), rows);
        }
        model.putIfAbsent("products", List.of());
        model.put("query", Map.of("text", query, "sort", "relevance"));
        model.put("resultCount", counts.getOrDefault("/products", 0));
        return new Relocalized(new PageData(model, Map.of(), counts, query, "relevance", Map.of()), kept);
    }

    /** Dòng ứng với id đã lưu (productId, id hoặc code), hoặc null nếu không còn. */
    private static Object rowFor(List<?> rows, String id) {
        for (Object value : rows) {
            if (value instanceof Map<?, ?> row) {
                for (String key : List.of("productId", "id", "code"))
                    if (row.get(key) != null && id.equals(String.valueOf(row.get(key)))) return value;
            }
        }
        return null;
    }

    /**
     * @param customerId Customer đang đăng nhập (null với Guest) — chỉ dùng để đọc dữ liệu của chính họ
     * @param profile    hồ sơ thói quen (có thể rỗng); quyết định danh sách "xem gần đây" và "dành cho bạn"
     */
    public PageData build(List<String> keywords, String sort, String locale, UUID customerId, UiProfile profile) {
        SearchResult found = keywords.isEmpty() && !"newest".equals(sort)
                ? search.empty()
                : search.search(keywords, sort, keywords.isEmpty() ? LIST_LIMIT : 12, locale);
        return build(found, locale, customerId, profile);
    }

    /**
     * Như trên nhưng nhận sẵn kết quả /products (ví dụ tìm theo thuộc tính: xuất xứ, bảo quản, dinh dưỡng,
     * hoặc kết quả đã kèm facts khi khách hỏi thông tin sản phẩm).
     */
    public PageData build(SearchResult found, String locale, UUID customerId, UiProfile profile) {
        boolean en = "en".equals(locale);
        Map<String, Object> dataModel = new LinkedHashMap<>();
        Map<String, Object> summary = new LinkedHashMap<>();
        Map<String, Integer> lists = new LinkedHashMap<>();

        dataModel.putAll(found.dataModel());
        summary.put("query", found.dataModel().get("query"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> products = (List<Map<String, Object>>) found.dataModel().get("products");
        putList("/products", products, summary, lists);

        Map<String, Object> homeModel = new LinkedHashMap<>();
        try {
            HomePageResponse page = home.home();
            homeModel.put("featured", products(page.featuredProducts(), en));
            homeModel.put("bestSelling", products(page.bestSellingProducts(), en));
            homeModel.put("deepDiscount", products(page.deepDiscountProducts(), en));
            homeModel.put("topRated", products(page.topRatedProducts(), en));
            homeModel.put("flashSale", products(page.flashSaleProducts(), en));
            homeModel.put("combos", combos(page.combos(), en));
            homeModel.put("promotions", page.activePromotions().stream().map(promotion -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", promotion.id().toString());
                row.put("name", en && promotion.nameEn() != null ? promotion.nameEn() : promotion.nameVi());
                row.put("content", en && promotion.contentEn() != null ? promotion.contentEn() : promotion.contentVi());
                row.put("startsAt", promotion.startsAt());
                row.put("endsAt", promotion.endsAt());
                return row;
            }).toList());
            homeModel.put("banners", page.banners().stream().map(banner -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", banner.id().toString());
                row.put("title", en && banner.titleEn() != null ? banner.titleEn() : banner.titleVi());
                row.put("description", en && banner.descriptionEn() != null ? banner.descriptionEn() : banner.descriptionVi());
                row.put("imageUrl", banner.imageUrl());
                row.put("targetUrl", banner.targetUrl());
                return row;
            }).toList());
        } catch (RuntimeException exception) {
            log.warn("Home data unavailable for AI page: {}", exception.getClass().getSimpleName());
        }
        dataModel.put("home", homeModel);
        for (String key : List.of("featured", "bestSelling", "deepDiscount", "topRated", "flashSale", "combos",
                "promotions", "banners")) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) homeModel.getOrDefault(key, List.of());
            putList("/home/" + key, rows, summary, lists);
        }

        List<Map<String, Object>> categories = new ArrayList<>();
        try {
            for (HomePageCategoryResponse category : home.categories()) {
                if (category.parentId() == null) {
                    categories.add(category(category, en));
                }
            }
        } catch (RuntimeException exception) {
            log.warn("Categories unavailable for AI page: {}", exception.getClass().getSimpleName());
        }
        dataModel.put("categories", categories);
        putList("/categories", categories, summary, lists);

        List<Map<String, Object>> favoriteRows = customerId == null ? List.of() : favorites(customerId, en);
        dataModel.put("favorites", favoriteRows);
        putList("/favorites", favoriteRows, summary, lists);

        // Danh sách cá nhân: xem gần đây (lịch sử thật), dành cho bạn (chỉ khi đủ bằng chứng), mua lại (Customer).
        Map<UUID, String> names = new LinkedHashMap<>();
        List<Map<String, Object>> recent = search.byIds(profile.recentlyViewed(), locale);
        List<UUID> forYouIds = profile.personalized()
                ? profile.interested().stream().filter(id -> !profile.avoided().contains(id)).toList()
                : List.of();
        List<Map<String, Object>> forYou = search.byIds(forYouIds, locale);
        List<Map<String, Object>> reorderRows = reorder.reorderItems(customerId, locale);
        dataModel.put("recentlyViewed", recent);
        dataModel.put("forYou", forYou);
        dataModel.put("reorder", reorderRows);
        putList("/recentlyViewed", recent, summary, lists);
        putList("/forYou", forYou, summary, lists);
        putList("/reorder", reorderRows, summary, lists);
        for (List<Map<String, Object>> rows : List.of(recent, forYou, reorderRows)) {
            rows.forEach(row -> names.put(UUID.fromString((String) row.get("productId")), (String) row.get("name")));
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> query = (Map<String, Object>) found.dataModel().get("query");
        return new PageData(dataModel, summary, lists, found.query(), String.valueOf(query.get("sort")), names);
    }

    /**
     * Một danh sách riêng của khách cho khối nhỏ trên trang chủ (thẻ gọn lấy theo lô, không đọc trang chủ/danh mục):
     * reorder (mua lại), forYou (dành cho bạn, chỉ khi hồ sơ đủ bằng chứng), recentlyViewed, favorites.
     */
    public List<Map<String, Object>> personalList(String slot, UUID customerId, UiProfile profile, String locale) {
        return switch (slot) {
            case "reorder" -> reorder.reorderItems(customerId, locale, true);
            case "forYou" -> search.cards(profile.personalized()
                    ? profile.interested().stream().filter(id -> !profile.avoided().contains(id)).toList()
                    : List.of(), locale);
            case "recentlyViewed" -> search.cards(profile.recentlyViewed(), locale);
            case "favorites" -> customerId == null ? List.of() : favoriteCards(customerId, locale);
            default -> List.of();
        };
    }

    /** Yêu thích dạng thẻ gọn: lấy id rồi đọc giá theo lô (favorites() gọi giá từng món). */
    private List<Map<String, Object>> favoriteCards(UUID customerId, String locale) {
        try {
            List<UUID> ids = favorites.list(customerId, 0, LIST_LIMIT).content().stream()
                    .map(FavoriteProductResponse::productId).toList();
            return search.cards(ids, locale);
        } catch (RuntimeException exception) {
            log.warn("Favorites unavailable for home moments: {}", exception.getClass().getSimpleName());
            return List.of();
        }
    }

    private static void putList(String path, List<Map<String, Object>> rows, Map<String, Object> summary,
            Map<String, Integer> lists) {
        lists.put(path, rows.size());
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("count", rows.size());
        info.put("items", rows.stream().limit(12).map(row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.getOrDefault("name", row.get("title")));
            item.put("reviewCount", row.get("reviewCount"));
            item.put("averageRating", row.get("averageRating"));
            if (row.get("facts") instanceof Map<?, ?> facts) {
                Map<String, Object> details = new LinkedHashMap<>();
                for (String key : List.of("category", "description", "storage", "technical", "origin", "brand", "compliance", "originDetail", "nutritionBasis", "nutrition", "nutritionVerified", "notes")) {
                    Object value = facts.get(key);
                    if (value instanceof String text) value = text.substring(0, Math.min(text.length(), 500));
                    if (value != null) details.put(key, value);
                }
                if (facts.get("nutritionReference") instanceof Map<?, ?> reference) {
                    details.put("nutritionReference", "USDA: " + reference.get("food"));
                }
                item.put("facts", details);
            }
            if (row.containsKey("availableQuantity")) {
                Object available = row.get("availableQuantity");
                item.put("inStock", available instanceof Number number && number.doubleValue() > 0);
                item.put("onSale", Boolean.TRUE.equals(row.get("saleActive")));
            }
            return item;
        }).toList());
        summary.put(path, info);
    }

    private static List<Map<String, Object>> products(List<HomePageProductResponse> rows, boolean en) {
        return rows.stream().limit(LIST_LIMIT).map(product -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", product.productId().toString());
            item.put("sku", product.sku());
            item.put("name", en && product.nameEn() != null ? product.nameEn() : product.nameVi());
            item.put("spec", en && product.packageSpecEn() != null ? product.packageSpecEn() : product.packageSpecVi());
            item.put("origin", null);
            item.put("unitCode", product.unitCode());
            item.put("imageUrl", product.imageUrl());
            item.put("currency", "VND");
            item.put("priceAvailable", product.listPrice() != null);
            item.put("listPrice", product.listPrice());
            item.put("salePrice", product.salePrice());
            item.put("saleActive", product.salePrice() != null);
            item.put("saleEndsAt", product.promotionEndsAt());
            item.put("minOrderQuantity", product.minOrderQuantity());
            item.put("quantityStep", product.quantityStep());
            item.put("priceTiers", List.of());
            item.put("inventoryAvailable", product.availableQuantity() != null);
            item.put("availableQuantity", product.availableQuantity());
            item.put("averageRating", product.averageRating());
            item.put("reviewCount", product.reviewCount());
            return item;
        }).toList();
    }

    private static List<Map<String, Object>> combos(List<HomePageComboResponse> rows, boolean en) {
        return rows.stream().map(combo -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", combo.productId().toString());
            item.put("name", en && combo.nameEn() != null ? combo.nameEn() : combo.nameVi());
            item.put("imageUrl", combo.imageUrl());
            item.put("servingCount", combo.servingCount());
            item.put("listPrice", combo.listPrice());
            item.put("salePrice", combo.salePrice());
            item.put("saleActive", combo.salePrice() != null);
            item.put("availableQuantity", combo.availableQuantity());
            item.put("minOrderQuantity", combo.minOrderQuantity());
            item.put("quantityStep", combo.quantityStep());
            item.put("items", combo.items().stream().map(part -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", en && part.nameEn() != null ? part.nameEn() : part.nameVi());
                row.put("quantity", part.quantity());
                row.put("unitCode", part.unitCode());
                return row;
            }).toList());
            return item;
        }).toList();
    }

    private static Map<String, Object> category(HomePageCategoryResponse category, boolean en) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", category.id().toString());
        item.put("code", category.code());
        item.put("name", en && category.nameEn() != null ? category.nameEn() : category.nameVi());
        item.put("productCount", category.productCount());
        item.put("children", category.children() == null ? List.of() : category.children().stream().map(child -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", child.code());
            row.put("name", en && child.nameEn() != null ? child.nameEn() : child.nameVi());
            row.put("productCount", child.productCount());
            return row;
        }).toList());
        return item;
    }

    /** Sản phẩm yêu thích của chính khách (mới lưu trước), cùng dạng dòng với kết quả tìm kiếm. */
    public List<Map<String, Object>> favoriteProducts(UUID customerId, String locale, int limit) {
        return favorites(customerId, "en".equals(locale), limit);
    }

    private List<Map<String, Object>> favorites(UUID customerId, boolean en) {
        return favorites(customerId, en, LIST_LIMIT);
    }

    private List<Map<String, Object>> favorites(UUID customerId, boolean en, int limit) {
        List<Map<String, Object>> rows = new ArrayList<>();
        try {
            for (FavoriteProductResponse favorite : favorites.list(customerId, 0, limit).content()) {
                ProductPricingResponse price;
                try {
                    price = pricing.getPricing(favorite.productId());
                } catch (BusinessException exception) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("productId", favorite.productId().toString());
                item.put("sku", favorite.sku());
                item.put("name", en && favorite.nameEn() != null ? favorite.nameEn() : favorite.nameVi());
                item.put("spec", null);
                item.put("unitCode", price.unitCode());
                item.put("imageUrl", favorite.imageUrl());
                item.put("currency", price.currency());
                item.put("priceAvailable", price.priceAvailable());
                item.put("listPrice", price.listPrice());
                item.put("salePrice", price.salePrice());
                item.put("saleActive", price.saleActive());
                item.put("minOrderQuantity", price.minOrderQuantity());
                item.put("quantityStep", price.quantityStep());
                item.put("priceTiers", price.priceTiers().stream().map(tier -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("minQuantity", tier.minQuantity());
                    row.put("maxQuantity", tier.maxQuantity());
                    row.put("unitPrice", tier.unitPrice());
                    return row;
                }).toList());
                item.put("inventoryAvailable", price.inventoryAvailable());
                item.put("availableQuantity", price.availableQuantity());
                rows.add(item);
            }
        } catch (RuntimeException exception) {
            log.warn("Favorites unavailable for AI page: {}", exception.getClass().getSimpleName());
        }
        return rows;
    }
}
