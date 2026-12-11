package com.se203730.mvc.generateuibe.features.customer.controller;

import com.se203730.mvc.generateuibe.common.api.ResponseObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@RestController
public class StorefrontMediaController {
    private static final List<String> SLOTS = List.of("market", "warehouse", "kitchen", "vegetables", "produce");
    private static final Pattern CLOUD_NAME = Pattern.compile("[a-zA-Z0-9_-]+");
    private static final Pattern PUBLIC_ID = Pattern.compile("[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-]+)*");

    private final Environment environment;
    private final String cloudName;

    public StorefrontMediaController(Environment environment, @Value("${app.cloudinary.cloud-name:}") String cloudName) {
        this.environment = environment;
        this.cloudName = cloudName.trim();
    }

    @GetMapping("/api/homepage/storefront-media")
    public ResponseEntity<ResponseObject<Map<String, String>>> media() {
        Map<String, String> assets = new LinkedHashMap<>();
        if (CLOUD_NAME.matcher(cloudName).matches()) {
            for (String slot : SLOTS) {
                String publicId = environment.getProperty("app.storefront.media." + slot, "").trim();
                if (PUBLIC_ID.matcher(publicId).matches()) {
                    assets.put(slot, "https://res.cloudinary.com/" + cloudName
                        + "/image/upload/c_limit,w_1200,f_auto,q_auto/" + publicId);
                }
            }
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
            .body(new ResponseObject<>(200, "Success", assets));
    }
}
