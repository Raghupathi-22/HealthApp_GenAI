package com.healthai.platform.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.module.SimpleModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

/**
 * General application beans: a system {@link Clock} (injectable for deterministic tests)
 * and a lenient {@link Instant} JSON deserializer that accepts ISO timestamps with or without an offset
 * (values without an offset are interpreted as UTC).
 */
@Configuration
public class ApplicationConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** Registered by Spring Boot after the well-known JSR-310 module, so it takes precedence for {@link Instant}. */
    @Bean
    public Module lenientInstantModule() {
        SimpleModule module = new SimpleModule("lenient-instant");
        module.addDeserializer(Instant.class, new LenientInstantDeserializer());
        return module;
    }

    /** Parses ISO-8601 instants, offset date-times or local date-times (assumed UTC). */
    static final class LenientInstantDeserializer extends JsonDeserializer<Instant> {
        @Override
        public Instant deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            String text = p.getValueAsString();
            if (text == null || text.isBlank()) {
                return null;
            }
            String value = text.trim();
            try {
                return Instant.parse(value);
            } catch (DateTimeParseException ignored) {
                // fall through
            }
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignored) {
                // fall through
            }
            try {
                return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException ex) {
                return (Instant) ctxt.handleWeirdStringValue(Instant.class, value,
                        "Expected ISO-8601 date-time, e.g. 2025-01-31T10:00:00Z");
            }
        }
    }
}
