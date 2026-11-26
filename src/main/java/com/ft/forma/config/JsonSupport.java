package com.ft.forma.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * A self-contained Jackson mapper for the server's own JSON needs (storing and replaying
 * idempotent responses, calling the AI coach API).
 *
 * It is deliberately NOT injected from Spring: newer Spring Boot versions use Jackson 3
 * for web requests and no longer expose a com.fasterxml ObjectMapper bean.
 * The HTTP layer is not affected by this class.
 */
public final class JsonSupport {

    private JsonSupport() {}

    public static final ObjectMapper MAPPER = JsonMapper.builder()
            .findAndAddModules() // jackson-datatype-jsr310: Instant, LocalDate
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
}
