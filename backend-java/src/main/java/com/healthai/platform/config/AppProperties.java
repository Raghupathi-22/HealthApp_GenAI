package com.healthai.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Strongly typed application settings bound from the {@code app.*} namespace
 * (which in turn is populated from the environment variables defined in the integration contract).
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Jwt jwt,
        Ai ai,
        Storage storage,
        Cors cors,
        @DefaultValue("UTC") String clinicTimezone) {

    /** JWT signing secret and token lifetimes. */
    public record Jwt(String secret,
                      @DefaultValue("15") long accessTtlMinutes,
                      @DefaultValue("7") long refreshTtlDays) {
    }

    /** Python AI service connection settings. */
    public record Ai(@DefaultValue("http://localhost:8000") String serviceUrl,
                     @DefaultValue("dev-internal-key") String internalApiKey,
                     @DefaultValue("5s") Duration connectTimeout,
                     @DefaultValue("60s") Duration readTimeout) {
    }

    /** File storage backend selection and settings. */
    public record Storage(@DefaultValue("local") String type,
                          @DefaultValue("/tmp/healthai-uploads") String localDir,
                          String s3Bucket,
                          @DefaultValue("us-east-1") String awsRegion,
                          @DefaultValue("10485760") long maxFileSizeBytes) {
    }

    /** Allowed browser origins for CORS. */
    public record Cors(List<String> allowedOrigins) {
    }
}
