package com.healthai.platform.config;

import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;

/**
 * Builds the {@link RestClient} used to call the Python AI service, with connect/read timeouts,
 * HTTP/1.1 (uvicorn does not support h2c upgrade) and the internal API key header pre-configured.
 */
@Configuration
public class RestClientConfig {

    @Bean
    public RestClient aiRestClient(RestClient.Builder builder, AppProperties properties) {
        AppProperties.Ai ai = properties.ai();
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(ai.connectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(ai.readTimeout());
        return builder
                .baseUrl(ai.serviceUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Api-Key", ai.internalApiKey())
                .build();
    }

    @Bean
    public RestClientCustomizer userAgentCustomizer() {
        return b -> b.defaultHeader("User-Agent", "healthai-backend-java");
    }
}
