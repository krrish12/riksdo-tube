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
import java.io.IOException;
import java.io.OutputStream;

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

    public AiChatResponse chat(List<AiMessage> messages) {
        List<Map<String, String>> prompt = messages.stream()
            .map(message -> Map.of("role", message.role(), "content", message.content()))
            .toList();
        Map<String, Object> payload = Map.of("model", model, "messages", prompt, "max_tokens", 256, "temperature", 0.7);
        Map<String, Object> result = post("/v1/chat/completions", payload, "RIKSDO AI");
        Object choicesValue = result.get("choices");
        if (!(choicesValue instanceof List<?> choices) || choices.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned no response");
        }
        Object firstValue = choices.get(0);
        if (!(firstValue instanceof Map<?, ?> first) || !(first.get("message") instanceof Map<?, ?> message)
                || !(message.get("content") instanceof String answer) || answer.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned an empty response");
        }
        return new AiChatResponse(null, String.valueOf(result.getOrDefault("model", model)), answer);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> capabilities() {
        ensureConfigured();
        try {
            Map<String, Object> result = client.get()
                .uri("/capabilities")
                .headers(headers -> headers.setBearerAuth(apiKey))
                .retrieve()
                .body(Map.class);
            if (result == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned no capabilities");
            }
            return result;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI service is unavailable", exception);
        }
    }

    public Map<String, Object> generateMedia(String modality, AiMediaTaskRequest request) {
        if (!List.of("vision", "speech_to_text", "text_to_speech", "text_to_video", "image_to_video").contains(modality)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown AI modality");
        }
        Map<String, Object> payload = Map.of(
            "prompt", request.prompt() == null ? "" : request.prompt(),
            "language", request.language() == null ? "" : request.language(),
            "input_url", request.input_url() == null ? "" : request.input_url(),
            "options", request.options() == null ? Map.of() : request.options()
        );
        Map<String, Object> result = new java.util.LinkedHashMap<>(post("/v1/media/" + modality, payload, modality + " worker"));
        rewriteMediaOutputUrl(modality, result);
        return result;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> mediaJobStatus(String modality, String jobId) {
        if (!List.of("vision", "speech_to_text", "text_to_speech", "text_to_video", "image_to_video").contains(modality)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown AI modality");
        }
        if (jobId == null || !jobId.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid worker job ID");
        }
        ensureConfigured();
        try {
            Map<String, Object> result = client.get()
                .uri("/v1/media/{modality}/jobs/{jobId}", modality, jobId)
                .headers(headers -> headers.setBearerAuth(apiKey))
                .retrieve()
                .body(Map.class);
            if (result == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned no job status");
            }
            Map<String, Object> adjusted = new java.util.LinkedHashMap<>(result);
            rewriteMediaOutputUrl(modality, adjusted);
            return adjusted;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI job status is unavailable", exception);
        }
    }

    private void rewriteMediaOutputUrl(String modality, Map<String, Object> result) {
        Object value = result.get("video_url");
        String workerOutputPrefix = "/v1/media/" + modality + "/outputs/";
        if (value instanceof String url && url.startsWith(workerOutputPrefix)) {
            String filename = url.substring(workerOutputPrefix.length());
            result.put("video_url", "/api/v1/ai/media/" + modality + "/outputs/" + filename);
        }
    }

    public void streamMediaOutput(String modality, String filename, OutputStream outputStream) throws IOException {
        if (!List.of("text_to_video", "image_to_video").contains(modality)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown video modality");
        }
        if (filename == null || !filename.matches("[A-Za-z0-9_-]{1,128}\\.mp4")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid video filename");
        }
        ensureConfigured();
        client.get()
            .uri("/v1/media/{modality}/outputs/{filename}", modality, filename)
            .headers(headers -> headers.setBearerAuth(apiKey))
            .exchange((request, response) -> {
                if (!response.getStatusCode().is2xxSuccessful()) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "RIKSDO AI could not stream the generated video");
                }
                response.getBody().transferTo(outputStream);
                return null;
            });
    }

    public Map<String, Object> videoProviderStatus() {
        ensureConfigured();
        try {
            Map<String, Object> result = client.get()
                .uri("/v1/gpu/video/provider-status")
                .headers(headers -> headers.setBearerAuth(apiKey))
                .retrieve()
                .body(Map.class);
            if (result == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned no provider status");
            return result;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Video provider status is unavailable", exception);
        }
    }

    public Map<String, Object> generateCloudVideo(CloudVideoRequest request) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("prompt", request.prompt());
        payload.put("duration", request.duration());
        payload.put("resolution", request.resolution());
        payload.put("aspect_ratio", request.aspect_ratio());
        payload.put("cost_acknowledged", request.cost_acknowledged());
        return post("/v1/gpu/video/generate", payload, "Cloud video provider");
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> cloudVideoJobStatus(String videoId) {
        if (videoId == null || !videoId.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cloud video job ID");
        }
        ensureConfigured();
        try {
            Map<String, Object> result = client.get()
                .uri("/v1/gpu/video/jobs/{videoId}", videoId)
                .headers(headers -> headers.setBearerAuth(apiKey))
                .retrieve()
                .body(Map.class);
            if (result == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI returned no cloud video status");
            return result;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cloud video status is unavailable", exception);
        }
    }


    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String path, Map<String, Object> payload, String serviceName) {
        ensureConfigured();
        try {
            Map<String, Object> result = client.post()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(apiKey))
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(Map.class);
            if (result == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, serviceName + " returned no response");
            return result;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, serviceName + " is unavailable or rejected the request", exception);
        }
    }

    private void ensureConfigured() {
        if (apiKey.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RIKSDO AI service key is not configured");
    }
}
