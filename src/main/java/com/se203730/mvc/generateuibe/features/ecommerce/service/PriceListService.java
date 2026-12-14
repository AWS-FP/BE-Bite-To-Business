package com.se203730.mvc.generateuibe.features.ecommerce.service;

import com.se203730.mvc.generateuibe.features.ecommerce.entity.Category;
import com.se203730.mvc.generateuibe.features.ecommerce.entity.Product;
import com.se203730.mvc.generateuibe.features.ecommerce.entity.ProductPrice;
import com.se203730.mvc.generateuibe.features.ecommerce.entity.ProductPriceTier;
import com.se203730.mvc.generateuibe.features.ecommerce.repository.CategoryRepository;
import com.se203730.mvc.generateuibe.features.ecommerce.repository.ProductPriceRepository;
import com.se203730.mvc.generateuibe.features.ecommerce.repository.ProductPriceTierRepository;
import com.se203730.mvc.generateuibe.features.ecommerce.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PriceListService {
    private final ProductRepository products;
    private final CategoryRepository categories;
    private final ProductPriceRepository prices;
    private final ProductPriceTierRepository tiers;
    private final PriceListPdfRenderer renderer;

    public record Item(Product product, String category, ProductPrice price, List<ProductPriceTier> tiers) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] generate() throws IOException {
        List<Product> visible = products.findByStatusOrderByNameViAscIdAsc("PUBLISHED");
        Map<UUID, Category> categoryMap = categories.findAll().stream()
            .collect(Collectors.toMap(Category::getId, c -> c));
        Map<UUID, ProductPrice> priceMap = new HashMap<>();
        Map<UUID, List<ProductPriceTier>> tierMap = new HashMap<>();
        // Bound the IN clauses so the export scales beyond a single catalog page.
        for (int offset = 0; offset < visible.size(); offset += 500) {
            List<UUID> ids = visible.subList(offset, Math.min(offset + 500, visible.size()))
                .stream().map(Product::getId).toList();
            prices.findAllById(ids).forEach(p -> priceMap.put(p.getProductId(), p));
            tiers.findByProductIdInOrderByMinQuantityAscIdAsc(ids).forEach(t ->
                tierMap.computeIfAbsent(t.getProductId(), ignored -> new ArrayList<>()).add(t));
        }
        List<Item> items = visible.stream().map(p -> new Item(p, categoryName(p.getCategoryId(), categoryMap),
            priceMap.get(p.getId()), tierMap.getOrDefault(p.getId(), List.of()))).toList();
        return renderer.render(items);
    }

    private String categoryName(UUID id, Map<UUID, Category> byId) {
        Category current = byId.get(id);
        if (current == null) return "Chưa phân loại";
        Set<UUID> seen = new HashSet<>();
        while (current.getParentId() != null && seen.add(current.getId())) {
            Category parent = byId.get(current.getParentId());
            if (parent == null || seen.contains(parent.getId())) break;
            current = parent;
        }
        return current.getNameVi();
    }
}
