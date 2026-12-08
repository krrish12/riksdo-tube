package com.riksdo.backend.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(prefix = "riksdo.ai", name = "enabled", havingValue = "true")
public class AiPlatformClient {
    private final RestClient client;
    private final String model;
    private final String apiKey;

    public AiPlatformClient(RestClient.Builder builder,
            @Value("${riksdo.ai.base-url:http://localhost:8090}") String baseUrl,
            @Value("${riksdo.ai.model:Qwen/Qwen3-0.6B}") String model,
            @Value("${riksdo.ai.api-key:}") String apiKey) {
        this.client = builder.baseUrl(baseUrl).build();
        this.model = model;
        this.apiKey = apiKey;
    }

    @SuppressWarnings("unchecked")
    public AiChatResponse chat(List<AiMessage> messages) {
        List<Map<String, String>> prompt = messages.stream()
            .map(message -> Map.of("role", message.role(), "content", message.content()))
            .toList();
        Map<String, Object> payload = Map.of(
            "model", model,
            "messages", prompt,
            "max_tokens", 256,
            "temperature", 0.7
        );
        if (apiKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "RIKSDO AI service key is not configured");
        }
        try {
            Map<String, Object> result = client.post()
                .uri("/v1/chat/completions")
                .headers(headers -> headers.setBearerAuth(apiKey))
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(Map.class);
            if (result == null || !(result.get("choices") instanceof List<?> choices) || choices.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned no response");
            }
            Map<String, Object> first = (Map<String, Object>) choices.get(0);
            Map<String, Object> message = (Map<String, Object>) first.get("message");
            Object content = message == null ? null : message.get("content");
            if (!(content instanceof String answer) || answer.isBlank()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned an empty response");
            }
            return new AiChatResponse(null, String.valueOf(result.getOrDefault("model", model)), answer);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "RIKSDO AI service is unavailable", exception);
        }
    }
}
