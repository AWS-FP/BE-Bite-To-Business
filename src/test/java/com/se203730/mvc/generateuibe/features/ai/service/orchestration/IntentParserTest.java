package com.se203730.mvc.generateuibe.features.ai.service.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Đọc JSON model trả về ở bước nhận diện ý định. */
class IntentParserTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void keepsKnownIntentsAndValidRequests() {
        Intent intent = IntentParser.parse(MAPPER.readTree("""
                {"intents":["SEARCH_PRODUCT","MADE_UP"],
                 "slots":{"product_name":"  ba chỉ bò  "},
                 "requests":[{"intent":"SEARCH_PRODUCT","subject":"ba chỉ bò"},{"intent":"MADE_UP","subject":"x"}]}
                """), MAPPER);

        assertEquals(List.of("SEARCH_PRODUCT"), intent.intents());
        assertEquals("ba chỉ bò", intent.slots().path("product_name").asString());
        assertEquals(1, intent.requests().size());
    }

    @Test
    void onlyUnknownIntentsBecomePolicyQuestion() {
        Intent intent = IntentParser.parse(MAPPER.readTree("{\"intents\":[\"MADE_UP\"]}"), MAPPER);
        assertEquals(List.of("INQUIRE_POLICY"), intent.intents());
    }
}
