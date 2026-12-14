package com.se203730.mvc.generateuibe.features.ai.service.tools;

import com.se203730.mvc.generateuibe.common.exception.BusinessException;
import com.se203730.mvc.generateuibe.features.ecommerce.dto.response.ProductDetailResponse;
import com.se203730.mvc.generateuibe.features.ecommerce.dto.response.ProductSummaryResponse;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductService;
import com.se203730.mvc.generateuibe.features.ecommerce.dto.response.ProductPricingResponse;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductPricingService;
import com.se203730.mvc.generateuibe.features.ecommerce.dto.response.ProductDetailsResponse;
import com.se203730.mvc.generateuibe.features.ecommerce.repository.ProductAttributeSearchRepository.Match;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductKnowledgeService;
import com.se203730.mvc.generateuibe.features.ecommerce.service.ProductKnowledgeService.AttributeQuery;
import com.se203730.mvc.generateuibe.features.customer.service.ReviewService;
import com.se203730.mvc.generateuibe.features.customer.service.HomePageService;
import com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageCategoryResponse;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Tool đọc dữ liệu cho Generate UI: chỉ gọi service catalog/pricing công khai (cùng dữ liệu Guest xem được).
 * Data model có giá/tồn để renderer bind; summary gửi cho model không có giá hay số tồn.
 */
@Component
public class ProductSearchTool {
    /** relevance (mặc định khi có từ khóa) dùng xếp hạng Smart Search V50/V51 của catalog. */
    public static final Set<String> SORTS = Set.of("relevance", "name_asc", "name_desc", "newest", "oldest", "price_asc", "most_reviewed");
    private static final int MAX_PRODUCTS = 20;

    private final ProductService products;
    private final ProductPricingService pricing;
    private final ProductKnowledgeService knowledge;
    private final ReviewService reviews;
    private final HomePageService home;
    private final ShelfLifeTool shelfLives;
    private final com.se203730.mvc.generateuibe.features.ecommerce.repository.ProductRepository productRows;

    public ProductSearchTool(ProductService products, ProductPricingService pricing,
            ProductKnowledgeService knowledge, ReviewService reviews, HomePageService home,
            ShelfLifeTool shelfLives,
            com.se203730.mvc.generateuibe.features.ecommerce.repository.ProductRepository productRows) {
        this.productRows = productRows;
        this.products = products;
        this.pricing = pricing;
        this.knowledge = knowledge;
        this.reviews = reviews;
        this.home = home;
        this.shelfLives = shelfLives;
    }

    public record SearchResult(Map<String, Object> dataModel, Map<String, Object> summary, int resultCount,
            String query) {
    }

    /** Cùng xếp hạng với trang chủ: số lượng bán trong đơn hoàn tất 30 ngày qua. */
    public SearchResult bestSellers(String locale) {
        List<UUID> ids = home.bestSellingProducts(4).stream().map(row -> row.productId()).toList();
        return result(cards(ids, locale), "en".equals(locale) ? "Best sellers" : "Sản phẩm bán chạy", "relevance");
    }

    /** Tìm theo từ khóa và gộp kết quả không trùng. */
    public SearchResult search(List<String> keywords, String sort, int size, String locale) {
        boolean hasTerms = keywords.stream().anyMatch(term -> term != null && !term.isBlank());
        String safeSort = sort != null && SORTS.contains(sort) ? sort : hasTerms ? "relevance" : "name_asc";
        int limit = Math.max(1, Math.min(size, MAX_PRODUCTS));
        List<String> terms = keywords.stream()
                .filter(term -> term != null && !term.isBlank())
                .map(ProductSearchTool::searchTerm)
                .distinct()
                .toList();
        if (Set.of("price_asc", "most_reviewed").contains(safeSort)) {
            List<com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageProductResponse> ranked = new ArrayList<>();
            for (String term : terms.isEmpty() ? List.of("") : terms) {
                ranked.addAll(home.rankedProducts(matchingCategories(term), term, safeSort, limit));
            }
            if ("price_asc".equals(safeSort)) {
                ranked.sort(java.util.Comparator.comparing(row -> row.salePrice() == null ? row.listPrice() : row.salePrice(),
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())));
            } else {
                ranked.sort(java.util.Comparator.comparingLong(com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageProductResponse::reviewCount).reversed());
            }
            List<Map<String, Object>> rankedRows = new ArrayList<>(byIds(ranked.stream()
                    .map(com.se203730.mvc.generateuibe.features.customer.dto.response.HomePageProductResponse::productId).distinct().limit(limit).toList(), locale));
            if ("price_asc".equals(safeSort)) {
                rankedRows.sort(java.util.Comparator.comparing(row -> (BigDecimal) (Boolean.TRUE.equals(row.get("saleActive"))
                        ? row.get("salePrice") : row.get("listPrice")), java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())));
            } else {
                rankedRows.sort(java.util.Comparator.comparingLong((Map<String, Object> row) -> ((Number) row.getOrDefault("reviewCount", 0)).longValue()).reversed());
            }
            return result(rankedRows.stream().limit(limit).toList(), terms.isEmpty() ? null : String.join(", ", terms), safeSort);
        }
        Map<UUID, ProductSummaryResponse> found = new LinkedHashMap<>();
        if (terms.isEmpty()) {
            products.getAll(null, null, null, safeSort, 0, limit).items()
                    .forEach(item -> found.putIfAbsent(item.id(), item));
        } else {
            int perTerm = terms.size() == 1 ? limit : Math.max(3, limit / terms.size());
            for (String term : terms) {
                List<UUID> categories = matchingCategories(term);
                if (categories.isEmpty()) {
                    products.getAll(term, null, null, safeSort, 0, perTerm).items()
                            .forEach(item -> found.putIfAbsent(item.id(), item));
                } else {
                    for (UUID category : categories) products.getAll(null, category, null, safeSort, 0, perTerm).items()
                            .forEach(item -> found.putIfAbsent(item.id(), item));
                }
            }
        }
        boolean english = "en".equals(locale);
        List<Map<String, Object>> items = new ArrayList<>();
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (ProductSummaryResponse product : found.values()) {
            if (items.size() >= limit) {
                break;
            }
            ProductPricingResponse price;
            try {
                price = pricing.getPricing(product.id());
            } catch (BusinessException exception) {
                continue;
            }
            String name = english && product.nameEn() != null ? product.nameEn() : product.nameVi();
            String spec = english && product.packageSpecEn() != null ? product.packageSpecEn() : product.packageSpecVi();
            BigDecimal available = price.availableQuantity();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", product.id().toString());
            item.put("sku", product.sku());
            item.put("name", name);
            item.put("spec", spec);
            item.put("origin", product.origin());
            item.put("unitCode", product.unitCode());
            item.put("imageUrl", product.imageUrl());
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
            item.put("availableQuantity", available);

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("index", items.size());
            summary.put("name", name);
            summary.put("priceAvailable", price.priceAvailable());
            summary.put("inStock", available != null && available.signum() > 0);
            summary.put("hasPriceTiers", price.priceTiers().size() > 1);
            items.add(item);
            summaries.add(summary);
        }
        addRatings(items);
        for (int i = 0; i < items.size(); i++) {
            summaries.get(i).put("averageRating", items.get(i).get("averageRating"));
            summaries.get(i).put("reviewCount", items.get(i).get("reviewCount"));
        }
        String queryText = terms.isEmpty() ? null : String.join(", ", terms);
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("text", queryText);
        query.put("sort", safeSort);

        Map<String, Object> dataModel = new LinkedHashMap<>();
        dataModel.put("query", query);
        dataModel.put("resultCount", items.size());
        dataModel.put("products", items);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("resultCount", items.size());
        summary.put("query", query);
        summary.put("products", summaries);
        return new SearchResult(dataModel, summary, items.size(), queryText);
    }

    private List<UUID> matchingCategories(String term) {
        String key = categoryKey(term);
        if (key.isEmpty()) return List.of();
        List<HomePageCategoryResponse> categories = home.categories().stream()
                .flatMap(category -> java.util.stream.Stream.concat(java.util.stream.Stream.of(category), category.children().stream()))
                .distinct().toList();
        List<UUID> exact = categories.stream().filter(category -> key.equals(categoryKey(category.nameVi()))
                || key.equals(categoryKey(category.nameEn()))).map(HomePageCategoryResponse::id).distinct().toList();
        if (!exact.isEmpty()) return exact;
        return categories.stream().filter(category -> category.parentId() == null)
                .filter(category -> categoryKey(category.nameVi()).startsWith(key + " ")
                        || categoryKey(category.nameEn()).startsWith(key + " "))
                .map(HomePageCategoryResponse::id).distinct().toList();
    }

    private static String categoryKey(String text) {
        return normalizedWords(text == null ? "" : text).replaceAll("\\b(va|and|mon|cac|loai)\\b", " ")
                .replaceAll("\\s+", " ").trim();
    }

    /** Vietnamese fruit classifiers are not part of a product name; keep the category "trái cây". */
    public static String searchTerm(String text) {
        String term = text.trim().replaceAll("\\s+", " ");
        String key = normalizedWords(term);
        if (key.matches("^(trai|qua) .+") && !key.matches("^(trai|qua) cay(?: .*)?")) {
            term = term.substring(term.indexOf(' ') + 1);
        }
        return term.length() > 100 ? term.substring(0, 100).trim() : term;
    }

    /**
     * Dựng thẻ sản phẩm (cùng hình dạng với /products) cho danh sách ID cho trước, giữ nguyên thứ tự.
     * Dùng cho "xem gần đây" và "mua lại": ID đến từ lịch sử của chính khách, còn giá/tồn luôn lấy mới
     * từ ProductService/ProductPricingService. Sản phẩm đã ngừng bán hoặc lỗi thì bỏ qua.
     */
    /**
     * Thẻ sản phẩm gọn (tên, quy cách, ảnh, giá, tồn kho) cho nhiều id trong vài câu SQL, giữ thứ tự id; bỏ món
     * không còn bán. Không kèm facts/đánh giá như {@link #byIds}: dùng cho dải sản phẩm cần hiện nhanh (khối trang chủ).
     * byIds gọi chi tiết + giá từng món (~1 giây/món với DB ở xa), cards chỉ ~vài trăm ms cho cả danh sách.
     */
    public List<Map<String, Object>> cards(List<UUID> ids, String locale) {
        List<UUID> wanted = ids.stream().distinct().limit(MAX_PRODUCTS).toList();
        if (wanted.isEmpty()) return List.of();
        boolean english = "en".equals(locale);
        Map<UUID, com.se203730.mvc.generateuibe.features.ecommerce.entity.Product> byId = new LinkedHashMap<>();
        productRows.findAllById(wanted).forEach(product -> byId.put(product.getId(), product));
        List<Map<String, Object>> items = new ArrayList<>();
        for (ProductPricingResponse price : pricing.getPricingBatch(wanted)) {
            var product = byId.get(price.productId());
            if (product == null) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", product.getId().toString());
            item.put("sku", product.getSku());
            item.put("name", english && product.getNameEn() != null ? product.getNameEn() : product.getNameVi());
            item.put("spec", english && product.getPackageSpecEn() != null ? product.getPackageSpecEn()
                    : product.getPackageSpecVi());
            item.put("origin", product.getOrigin());
            item.put("unitCode", price.unitCode());
            item.put("imageUrl", product.getImageUrl());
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
            items.add(item);
        }
        return items;
    }

    public List<Map<String, Object>> byIds(List<UUID> ids, String locale) {
        boolean english = "en".equals(locale);
        List<Map<String, Object>> items = new ArrayList<>();
        for (UUID id : ids.stream().distinct().limit(MAX_PRODUCTS).toList()) {
            ProductDetailResponse product;
            ProductPricingResponse price;
            try {
                product = products.getById(id);
                price = pricing.getPricing(id);
            } catch (BusinessException exception) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", product.id().toString());
            item.put("sku", product.sku());
            item.put("name", english && product.nameEn() != null ? product.nameEn() : product.nameVi());
            item.put("spec", english && product.packageSpecEn() != null ? product.packageSpecEn()
                    : product.packageSpecVi());
            item.put("origin", product.origin());
            item.put("unitCode", product.unitCode());
            item.put("imageUrl", product.imageUrl());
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
            item.put("facts", facts(product, english));
            items.add(item);
        }
        Map<UUID, com.se203730.mvc.generateuibe.features.ecommerce.repository.ProductAttributeSearchRepository.Evidence> evidence = new LinkedHashMap<>();
        List<UUID> itemIds = items.stream().map(row -> UUID.fromString((String) row.get("productId"))).toList();
        knowledge.evidence(itemIds).forEach(row -> evidence.put(row.productId(), row));
        Map<UUID, Map<String, Object>> expiry = shelfLives.describe(itemIds, english);
        Map<UUID, Map<String, Object>> references = nutritionReferences(itemIds, english);
        for (Map<String, Object> item : items) {
            @SuppressWarnings("unchecked")
            Map<String, Object> facts = (Map<String, Object>) item.get("facts");
            var record = evidence.get(UUID.fromString((String) item.get("productId")));
            boolean verified = record != null && record.nutritionVerified();
            facts.put("nutritionVerified", verified);
            facts.put("notes", record == null ? (english ? "Product details have not been verified against a source." : "Chi tiết sản phẩm chưa được đối chiếu nguồn.")
                    : pick(english, record.notesVi(), record.notesEn()));
            if (!verified) facts.put("nutrition", List.of());
            // Số liệu tham khảo theo loại thực phẩm (USDA), tách khỏi nhãn SKU để widget/AI ghi rõ nguồn.
            Map<String, Object> reference = references.get(UUID.fromString((String) item.get("productId")));
            if (reference != null) facts.put("nutritionReference", reference);
            // Hạn còn lại của lô đang bán (ngày sản xuất lúc nhập kho + hạn sử dụng theo nhãn).
            facts.put("expiry", expiry.get(UUID.fromString((String) item.get("productId"))));
        }
        addRatings(items);
        return items;
    }

    private Map<UUID, Map<String, Object>> nutritionReferences(List<UUID> ids, boolean english) {
        Map<UUID, Map<String, Object>> result = new LinkedHashMap<>();
        for (var row : knowledge.nutritionReferences(ids)) {
            Map<String, Object> reference = result.computeIfAbsent(row.productId(), ignored -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("source", row.source());
                value.put("fdcId", row.fdcId());
                value.put("food", english ? row.foodEn() : row.foodVi());
                value.put("url", row.url());
                value.put("basis", row.basis());
                String note = english ? row.noteEn() : row.noteVi();
                if (note != null) value.put("note", note);
                value.put("nutrients", new ArrayList<Map<String, Object>>());
                return value;
            });
            Map<String, Object> nutrient = new LinkedHashMap<>();
            nutrient.put("nutrient", english ? row.nutrientEn() : row.nutrientVi());
            nutrient.put("amount", row.amount().stripTrailingZeros().toPlainString() + " " + row.unit());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> nutrients = (List<Map<String, Object>>) reference.get("nutrients");
            nutrients.add(nutrient);
        }
        return result;
    }

    public SearchResult searchNutrition(String request, List<String> keywords, String locale) {
        NutritionCriteria criteria = NutritionCriteria.parse(request);
        Map<UUID, Map<String, Double>> amounts = new LinkedHashMap<>();
        // Nhãn đã đối chiếu trước, rồi số liệu tham khảo USDA cho sản phẩm chưa có nhãn đã đối chiếu.
        var facts = new ArrayList<>(knowledge.verifiedNutrition());
        facts.addAll(knowledge.referenceNutrition());
        for (var fact : facts) {
            if (!NutritionCriteria.per100g(fact.basis())) continue;
            Double value = NutritionCriteria.grams(fact.amount());
            if (value == null) continue;
            String nutrient = NutritionCriteria.nutrient(fact.nutrientEn());
            if ("other".equals(nutrient)) nutrient = NutritionCriteria.nutrient(fact.nutrient());
            amounts.computeIfAbsent(fact.productId(), ignored -> new LinkedHashMap<>()).put(nutrient, value);
        }
        Set<UUID> named = keywords.isEmpty() ? null : ((List<Map<String, Object>>) search(keywords, "relevance", 20, locale)
                .dataModel().get("products")).stream().map(row -> UUID.fromString((String) row.get("productId"))).collect(java.util.stream.Collectors.toSet());
        List<UUID> ids = amounts.entrySet().stream()
                .filter(entry -> named == null || named.contains(entry.getKey()))
                .filter(entry -> criteria.matches(entry.getValue().get("protein"), entry.getValue().get("fiber")))
                .sorted(java.util.Comparator.<Map.Entry<UUID, Map<String, Double>>>comparingDouble(entry ->
                        (criteria.protein() ? entry.getValue().getOrDefault("protein", 0D) : 0D)
                        + (criteria.fiber() ? entry.getValue().getOrDefault("fiber", 0D) : 0D)).reversed())
                .limit(MAX_PRODUCTS).map(Map.Entry::getKey).toList();
        return result(byIds(ids, locale), request, "relevance");
    }

    private void addRatings(List<Map<String, Object>> items) {
        List<UUID> ids = items.stream().map(row -> UUID.fromString((String) row.get("productId"))).toList();
        Map<UUID, Map<String, Object>> byId = new LinkedHashMap<>();
        items.forEach(row -> byId.put(UUID.fromString((String) row.get("productId")), row));
        reviews.summaries(ids).forEach(summary -> {
            Map<String, Object> row = byId.get(summary.productId());
            row.put("averageRating", summary.averageRating());
            row.put("reviewCount", summary.reviewCount());
        });
    }

    /**
     * Sản phẩm tương tự một món: cùng danh mục với món đó, rồi các món tên gần giống — KHÔNG gồm chính món đó
     * (tìm theo đúng tên thì kết quả đầu luôn là chính nó).
     */
    @SuppressWarnings("unchecked")
    public SearchResult similar(String subject, String locale, int size) {
        int limit = Math.max(1, Math.min(size, MAX_PRODUCTS));
        List<Map<String, Object>> found = (List<Map<String, Object>>) withFacts(
                search(List.of(subject), "relevance", 5, locale), locale, 5).dataModel().get("products");
        if (found.isEmpty()) return result(List.of(), subject, "relevance");
        String wanted = normalizedWords(subject);
        Map<String, Object> self = found.stream().filter(row -> {
            String name = normalizedWords(String.valueOf(row.get("name")));
            return name.equals(wanted) || name.contains(wanted) || wanted.contains(name);
        }).findFirst().orElse(found.get(0));
        Object selfId = self.get("productId");
        List<String> terms = new ArrayList<>();
        if (self.get("facts") instanceof Map<?, ?> facts && facts.get("category") instanceof String category
                && !category.isBlank()) terms.add(category);
        List<Map<String, Object>> pool = new ArrayList<>();
        if (!terms.isEmpty()) {
            pool.addAll((List<Map<String, Object>>) search(terms, "relevance", limit + 4, locale).dataModel().get("products"));
        }
        pool.addAll(found);
        Map<Object, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> row : pool) {
            Object id = row.get("productId");
            if (id != null && !id.equals(selfId)) byId.putIfAbsent(id, row);
        }
        return result(byId.values().stream().limit(limit).toList(), subject, "relevance");
    }

    public SearchResult recommendationCandidates(String locale) {
        return result(byIds(knowledge.recommendationCandidates(MAX_PRODUCTS), locale), null, "relevance");
    }

    /** Selection IDs must come from the retrieved catalog, retaining its facts, prices and ratings. */
    public SearchResult select(SearchResult candidates, List<String> ids, String queryText) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) candidates.dataModel().get("products");
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        rows.forEach(row -> byId.put((String) row.get("productId"), row));
        List<Map<String, Object>> selected = ids.stream().distinct().filter(byId::containsKey)
                .limit(8).map(byId::get).toList();
        return result(selected, queryText, "relevance");
    }

    /**
     * Tìm theo thông tin mô tả trong DB (xuất xứ, bảo quản, thành phần, dinh dưỡng, VSATTP) qua
     * ProductKnowledgeService, rồi dựng thẻ sản phẩm kèm {@code facts} và {@code matchedOn} (nhóm điều kiện khớp).
     * Data model có cùng hình dạng với /products nên mọi widget sản phẩm đều bind được.
     */
    public SearchResult searchByAttributes(AttributeQuery query, String locale, int size) {
        List<Match> matches = knowledge.search(query, Math.max(1, Math.min(size, MAX_PRODUCTS)));
        Map<UUID, List<String>> matchedOn = new LinkedHashMap<>();
        for (Match match : matches) {
            List<String> on = new ArrayList<>();
            if (match.origin()) on.add("origin");
            if (match.storage()) on.add("storage");
            if (match.contains()) on.add("contains");
            if (match.nutrient()) on.add("nutrient");
            if (match.compliance()) on.add("compliance");
            matchedOn.put(match.productId(), on);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : byIds(new ArrayList<>(matchedOn.keySet()), locale)) {
            Map<String, Object> item = new LinkedHashMap<>(row);
            item.put("matchedOn", matchedOn.get(UUID.fromString((String) row.get("productId"))));
            items.add(item);
        }
        return result(items, describe(query), "relevance");
    }

    /**
     * Bổ sung facts cho kết quả tìm theo tên khi khách hỏi thông tin của một sản phẩm cụ thể
     * ("ba chỉ bò bảo quản thế nào?"). Chỉ làm giàu tối đa {@code limit} sản phẩm đầu để giới hạn số truy vấn.
     */
    public SearchResult withFacts(SearchResult result, String locale, int limit) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> current = (List<Map<String, Object>>) result.dataModel().get("products");
        List<UUID> ids = current.stream().limit(limit).map(row -> UUID.fromString((String) row.get("productId")))
                .toList();
        if (ids.isEmpty()) {
            return result;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> query = (Map<String, Object>) result.dataModel().get("query");
        Map<String, Map<String, Object>> enriched = new LinkedHashMap<>();
        byIds(ids, locale).forEach(row -> enriched.put((String) row.get("productId"), row));
        return result(current.stream().map(row -> enriched.getOrDefault((String) row.get("productId"), row)).toList(),
                result.query(), String.valueOf(query.get("sort")));
    }

    /**
     * Áp các điều kiện khách nêu lên kết quả tìm được:
     * <ul>
     *   <li>{@code excludes} (dị ứng, kiêng): loại hẳn sản phẩm có từ đó trong tên, quy cách, danh mục, mô tả
     *       hoặc thông số. Sản phẩm không có mô tả/thông số được đánh dấu {@code ingredientsUnknown};</li>
     *   <li>{@code preferTierDiscount}: món có giá theo bậc số lượng lên trước;</li>
     *   <li>{@code lowBudget}: giá thấp lên trước (sau tiêu chí giá bậc nếu có cả hai).</li>
     * </ul>
     */
    public SearchResult applyNeeds(SearchResult result, List<String> excludes, boolean lowBudget,
            boolean preferTierDiscount, String locale) {
        boolean exclude = excludes != null && !excludes.isEmpty();
        if (result.resultCount() == 0 || !exclude && !lowBudget && !preferTierDiscount) {
            return result;
        }
        // Cần mô tả/thông số để biết thành phần, nên lấy facts trước khi lọc.
        SearchResult source = exclude ? withFacts(result, locale, MAX_PRODUCTS) : result;
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = new ArrayList<>((List<Map<String, Object>>) source.dataModel().get("products"));
        if (exclude) {
            List<Map<String, Object>> kept = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                if (mentionsAny(productText(row), excludes)) continue;
                Map<String, Object> copy = new LinkedHashMap<>(row);
                @SuppressWarnings("unchecked")
                Map<String, Object> facts = (Map<String, Object>) row.getOrDefault("facts", Map.of());
                copy.put("ingredientsUnknown", facts.get("description") == null && facts.get("technical") == null);
                kept.add(copy);
            }
            rows = kept;
        }
        java.util.Comparator<Map<String, Object>> order = (a, b) -> 0;
        if (preferTierDiscount) {
            order = order.thenComparing(row -> !(row.get("priceTiers") instanceof List<?> tiers && tiers.size() > 1));
        }
        if (lowBudget) {
            order = order.thenComparing(ProductSearchTool::effectivePrice,
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));
        }
        rows.sort(order);
        @SuppressWarnings("unchecked")
        Map<String, Object> query = (Map<String, Object>) result.dataModel().get("query");
        SearchResult filtered = result(rows, result.query(), String.valueOf(query.get("sort")));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> summaries = (List<Map<String, Object>>) filtered.summary().get("products");
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).containsKey("ingredientsUnknown")) {
                summaries.get(i).put("ingredientsUnknown", rows.get(i).get("ingredientsUnknown"));
            }
        }
        if (exclude) filtered.summary().put("excluded", excludes);
        return filtered;
    }

    /** Giá khách trả cho 1 đơn vị: giá khuyến mãi nếu đang áp dụng, không thì giá niêm yết. */
    private static BigDecimal effectivePrice(Map<String, Object> row) {
        Object price = Boolean.TRUE.equals(row.get("saleActive")) ? row.get("salePrice") : row.get("listPrice");
        return price instanceof BigDecimal number ? number : null;
    }

    /** Ghép các chữ có thể nói lên thành phần của sản phẩm. */
    private static String productText(Map<String, Object> row) {
        @SuppressWarnings("unchecked")
        Map<String, Object> facts = (Map<String, Object>) row.getOrDefault("facts", Map.of());
        List<Object> parts = List.of(String.valueOf(row.get("name")), String.valueOf(row.get("spec")),
                String.valueOf(facts.get("category")), String.valueOf(facts.get("description")),
                String.valueOf(facts.get("technical")));
        return parts.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(" "));
    }

    /**
     * Có nhắc tới một trong các từ không. So nguyên chữ có dấu (để "lợn" không trùng "lon" nước); từ không dấu
     * như "heo", "pork" thì so cả bản đã bỏ dấu — với dị ứng, loại dư an toàn hơn sót.
     */
    static boolean mentionsAny(String text, List<String> words) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        String plain = normalizedWords(text);
        for (String word : words) {
            if (word == null || word.isBlank()) continue;
            String target = word.toLowerCase(java.util.Locale.ROOT).trim();
            java.util.regex.Pattern exact = java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}])" + java.util.regex.Pattern.quote(target) + "(?![\\p{L}\\p{N}])");
            if (exact.matcher(lower).find()) return true;
            if (target.equals(normalizedWords(target))
                    && java.util.regex.Pattern.compile("\\b" + java.util.regex.Pattern.quote(target) + "\\b").matcher(plain).find()) return true;
        }
        return false;
    }

    /** Chọn một sản phẩm khớp tên cho mỗi đối tượng được so sánh, giữ đúng thứ tự yêu cầu. */
    public SearchResult compareRepresentatives(List<String> terms, String sort, String locale) {
        return compareRepresentatives(terms, sort, locale, false);
    }

    /**
     * nutrition=true: mỗi tên món ưu tiên sản phẩm có số liệu dinh dưỡng dùng được (nhãn đã đối chiếu hoặc
     * tham khảo USDA), vd. "trứng vịt" chọn trứng vịt tươi thay vì trứng bắc thảo chưa có số liệu.
     */
    public SearchResult compareRepresentatives(List<String> terms, String sort, String locale, boolean nutrition) {
        List<UUID> ids = new ArrayList<>();
        for (String term : terms.stream().filter(value -> value != null && !value.isBlank()).distinct().limit(8).toList()) {
            SearchResult found = search(List.of(term), sort, 12, locale);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) found.dataModel().get("products");
            String[] words = normalizedWords(term).split(" ");
            String distinctive = words[words.length - 1];
            List<UUID> candidates = rows.stream()
                    .filter(row -> java.util.Arrays.asList(normalizedWords(String.valueOf(row.get("name"))).split(" "))
                            .contains(distinctive))
                    .map(row -> UUID.fromString((String) row.get("productId")))
                    .filter(id -> !ids.contains(id)).toList();
            if (nutrition && candidates.size() > 1) {
                Set<UUID> withData = new java.util.HashSet<>();
                knowledge.nutritionReferences(candidates).forEach(row -> withData.add(row.productId()));
                knowledge.evidence(candidates).stream().filter(row -> row.nutritionVerified())
                        .forEach(row -> withData.add(row.productId()));
                candidates = java.util.stream.Stream.concat(candidates.stream().filter(withData::contains),
                        candidates.stream().filter(id -> !withData.contains(id))).toList();
            }
            candidates.stream().findFirst().ifPresent(ids::add);
        }
        return result(byIds(ids, locale), String.join(", ", terms), sort == null ? "relevance" : sort);
    }

    private static String normalizedWords(String text) {
        return java.text.Normalizer.normalize(text.toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[^a-z0-9]+", " ").trim();
    }
    /** Dựng data model + summary từ danh sách thẻ; summary có thêm tóm tắt facts (không có văn bản dài, không giá). */
    private SearchResult result(List<Map<String, Object>> items, String queryText, String sort) {
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (Map<String, Object> item : items) {
            Object available = item.get("availableQuantity");
            @SuppressWarnings("unchecked")
            Map<String, Object> facts = (Map<String, Object>) item.getOrDefault("facts", Map.of());
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("index", summaries.size());
            summary.put("name", item.get("name"));
            summary.put("reviewCount", item.get("reviewCount"));
            summary.put("averageRating", item.get("averageRating"));
            summary.put("priceAvailable", item.get("priceAvailable"));
            summary.put("inStock", available instanceof BigDecimal number && number.signum() > 0);
            summary.put("hasPriceTiers", item.get("priceTiers") instanceof List<?> tiers && tiers.size() > 1);
            summary.put("origin", facts.get("origin"));
            summary.put("hasStorageGuide", facts.get("storage") != null);
            summary.put("shelfLife", facts.get("shelfLife"));
            if (facts.get("expiry") instanceof Map<?, ?> expiry) {
                // status: OK | EXPIRED | NO_STOCK | NO_MANUFACTURE_DATE; remaining đã tính sẵn theo ngày hôm nay.
                summary.put("expiryStatus", expiry.get("status"));
                summary.put("manufacturedOn", expiry.get("manufacturedOn"));
                summary.put("expiresOn", expiry.get("expiresOn"));
                summary.put("shelfLifeRemaining", expiry.get("remaining"));
                summary.put("daysLeft", expiry.get("daysLeft"));
            }
            summary.put("hasNutrition", facts.get("nutrition") instanceof List<?> rows && !rows.isEmpty());
            summary.put("hasReferenceNutrition", facts.get("nutritionReference") != null);
            summary.put("hasOriginStory", facts.get("originDetail") != null);
            if (item.containsKey("matchedOn")) {
                summary.put("matchedOn", item.get("matchedOn"));
            }
            summaries.add(summary);
        }
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("text", queryText);
        query.put("sort", sort);
        Map<String, Object> dataModel = new LinkedHashMap<>();
        dataModel.put("query", query);
        dataModel.put("resultCount", items.size());
        dataModel.put("products", items);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("resultCount", items.size());
        summary.put("query", query);
        summary.put("products", summaries);
        return new SearchResult(dataModel, summary, items.size(), queryText);
    }

    /** Thông tin mô tả của sản phẩm cho widget ProductFacts; văn bản lấy nguyên từ DB theo ngôn ngữ. */
    private static Map<String, Object> facts(ProductDetailResponse product, boolean english) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("origin", product.origin());
        facts.put("brand", product.brandName());
        facts.put("category", english && product.categoryNameEn() != null ? product.categoryNameEn()
                : product.categoryNameVi());
        facts.put("distributor", product.distributorName());
        facts.put("description", english && product.descriptionEn() != null ? product.descriptionEn()
                : product.descriptionVi());
        ProductDetailsResponse details = product.details();
        if (details != null) {
            facts.put("netWeightKg", details.netWeightKg());
            String storage = pick(english, details.kitchenStorageContentVi(), details.kitchenStorageContentEn());
            facts.put("storage", storage);
            facts.put("shelfLife", shelfLife(storage));
            facts.put("technical", pick(english, details.technicalContentVi(), details.technicalContentEn()));
            facts.put("originDetail", pick(english, details.originContentVi(), details.originContentEn()));
            facts.put("compliance", pick(english, details.complianceVatContentVi(), details.complianceVatContentEn()));
            facts.put("nutritionBasis", details.nutritionBasis());
            facts.put("nutrition", details.nutritionFacts() == null ? List.of()
                    : details.nutritionFacts().stream().map(fact -> {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("nutrient", english && fact.nutrientEn() != null ? fact.nutrientEn() : fact.nutrient());
                        row.put("amount", fact.amount());
                        return row;
                    }).toList());
        }
        return facts;
    }

    /**
     * Hạn sử dụng theo nhãn do bộ phận kho nhập: nằm ở dòng cuối của nội dung bảo quản, dạng
     * "Hạn sử dụng: 12 tháng kể từ ngày sản xuất" / "Shelf life: ..." (xem warehouseProductForm.ts bên FE).
     */
    static String shelfLife(String storage) {
        if (storage == null) {
            return null;
        }
        String[] lines = storage.split("\\R");
        String last = lines[lines.length - 1].trim();
        for (String label : List.of("Hạn sử dụng:", "Shelf life:")) {
            if (last.startsWith(label)) {
                String value = last.substring(label.length()).trim();
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    private static String pick(boolean english, String vi, String en) {
        String value = english && en != null && !en.isBlank() ? en : vi;
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Mô tả ngắn điều kiện tìm, dùng làm /query/text và câu trả lời ("xuất xứ: úc · bảo quản: đông lạnh"). */
    private static String describe(AttributeQuery query) {
        List<String> parts = new ArrayList<>();
        add(parts, "xuất xứ", query.origin());
        add(parts, "bảo quản", query.storage());
        add(parts, "thành phần", query.contains());
        add(parts, "dinh dưỡng", query.nutrient());
        add(parts, "chứng nhận", query.compliance());
        add(parts, "từ khóa", query.text());
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    private static void add(List<String> parts, String label, List<String> words) {
        if (words != null && words.stream().anyMatch(word -> word != null && !word.isBlank())) {
            parts.add(label + ": " + String.join(", ", words.stream().filter(word -> word != null && !word.isBlank())
                    .toList()));
        }
    }

    /** Data model rỗng khi chưa đủ thông tin để tìm (cần hỏi lại). */
    public SearchResult empty() {
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("text", null);
        query.put("sort", "name_asc");
        Map<String, Object> dataModel = new LinkedHashMap<>();
        dataModel.put("query", query);
        dataModel.put("resultCount", 0);
        dataModel.put("products", List.of());
        Map<String, Object> summary = new LinkedHashMap<>(dataModel);
        return new SearchResult(dataModel, summary, 0, null);
    }
}
