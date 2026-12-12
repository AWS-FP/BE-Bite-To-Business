package com.se203730.mvc.generateuibe.features.logistics.service;

import com.se203730.mvc.generateuibe.common.exception.BusinessException;
import com.se203730.mvc.generateuibe.features.logistics.dto.CreateWarehouseProductRequest.Tier;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WarehouseProductServiceTest {
    private static final BigDecimal MOQ = new BigDecimal("5.000");
    private static final BigDecimal PRICE = BigDecimal.TEN;

    private void validate(Tier... tiers) {
        WarehouseProductService.validateTiers(List.of(tiers), MOQ, PRICE);
    }

    @Test void allowsNoWholesaleOrFirstTierExactlyAtMoq() {
        validate();
        validate(new Tier(BigDecimal.valueOf(5), null, PRICE));
        validate(new Tier(BigDecimal.TEN, null, BigDecimal.ONE),
                new Tier(BigDecimal.valueOf(5), BigDecimal.valueOf(9), PRICE));
    }

    @Test void rejectsTiersBelowOrAboveMoqAndOverlaps() {
        for (long start : new long[]{1, 6}) {
            assertThrows(BusinessException.class, () -> validate(new Tier(BigDecimal.valueOf(start), null, PRICE)));
        }
        assertThrows(BusinessException.class, () -> validate(new Tier(MOQ, BigDecimal.TEN, PRICE),
                new Tier(BigDecimal.TEN, null, BigDecimal.ONE)));
    }
}
