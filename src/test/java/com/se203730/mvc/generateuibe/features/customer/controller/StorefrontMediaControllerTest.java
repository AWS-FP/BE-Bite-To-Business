package com.se203730.mvc.generateuibe.features.customer.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.mock.env.MockEnvironment;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StorefrontMediaControllerTest {
    @Test
    void returnsOnlyConfiguredCloudinaryEditorialSlots() throws Exception {
        var environment = new MockEnvironment()
            .withProperty("app.storefront.media.market", "btb/storefront/market")
            .withProperty("app.storefront.media.why-hero", "btb/storefront/market")
            .withProperty("app.storefront.media.model-hero", "btb/storefront/model-hero")
            .withProperty("app.storefront.media.warehouse", "https://example.com/image")
            .withProperty("app.storefront.media.unlisted", "btb/internal/photo");

        MockMvcBuilders.standaloneSetup(new StorefrontMediaController(environment, "btb-test"))
            .build()
            .perform(get("/api/homepage/storefront-media"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.market").value(
                "https://res.cloudinary.com/btb-test/image/upload/c_limit,w_1200,f_auto,q_auto/btb/storefront/market"))
            .andExpect(jsonPath("$.data.warehouse").doesNotExist())
            .andExpect(jsonPath("$.data.why-hero").doesNotExist())
            .andExpect(jsonPath("$.data.model-hero").value(
                "https://res.cloudinary.com/btb-test/image/upload/c_limit,w_1200,f_auto,q_auto/btb/storefront/model-hero"))
            .andExpect(jsonPath("$.data.kitchen").doesNotExist())
            .andExpect(jsonPath("$.data.unlisted").doesNotExist());
    }
}
