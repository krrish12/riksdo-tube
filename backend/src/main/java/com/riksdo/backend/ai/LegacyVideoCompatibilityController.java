package com.riksdo.backend.ai;

import com.riksdo.backend.auth.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Compatibility routes for older RIKSDO clients that call /v1/videos.
 * Requests are translated to the current AI platform media API.
 */
@RestController
@RequestMapping("/v1/videos")
@ConditionalOnProperty(prefix = "riksdo.ai", name = "enabled", havingValue = "true")
public class LegacyVideoCompatibilityController {
    private final AiPlatformClient aiPlatform;

    public LegacyVideoCompatibilityController(AiPlatformClient aiPlatform) {
        this.aiPlatform = aiPlatform;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> create(@RequestBody Map<String, Object> body, HttpServletRequest http) {
        AuthenticatedUser.require(http);
        String prompt = stringValue(body, "prompt", "description", "text");
        if (prompt.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A video prompt is required");
        }
        String language = stringValue(body, "language");
        int duration = integerValue(body, 5, "duration_seconds", "duration", "length");
        if (duration < 5 || duration > 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "duration must be between 5 and 60 seconds");
        }
        String aspectRatio = stringValue(body, "aspect_ratio", "aspectRatio");
        if (aspectRatio.isBlank()) aspectRatio = "16:9";

        Map<String, Object> options = new LinkedHashMap<>();
        options.put("duration_seconds", duration);
        options.put("aspect_ratio", aspectRatio);
        Object negativePrompt = body.get("negative_prompt");
        if (negativePrompt instanceof String value && !value.isBlank()) {
            options.put("negative_prompt", value);
        }

        AiMediaTaskRequest request = new AiMediaTaskRequest(
            prompt, language, null, options
        );
        Map<String, Object> result = new LinkedHashMap<>(aiPlatform.generateMedia("text_to_video", request));
        addLegacyIdentifiers(result);
        result.putIfAbsent("status", "queued");
        result.putIfAbsent("prompt", prompt);
        return result;
    }

    @GetMapping("/{jobId}")
    public Map<String, Object> get(@PathVariable String jobId, HttpServletRequest http) {
        AuthenticatedUser.require(http);
        Map<String, Object> result = new LinkedHashMap<>(
            aiPlatform.mediaJobStatus("text_to_video", jobId)
        );
        addLegacyIdentifiers(result);
        return result;
    }

    @GetMapping("/{jobId}/status")
    public Map<String, Object> status(@PathVariable String jobId, HttpServletRequest http) {
        return get(jobId, http);
    }

    private static void addLegacyIdentifiers(Map<String, Object> result) {
        Object id = result.getOrDefault("job_id", result.get("id"));
        if (id != null) {
            result.putIfAbsent("id", id);
            result.putIfAbsent("job_id", id);
        }
        Object video = result.getOrDefault("video_url", result.get("output_url"));
        if (video != null) {
            result.putIfAbsent("video_url", video);
            result.putIfAbsent("output_url", video);
        }
    }

    private static String stringValue(Map<String, Object> body, String... keys) {
        for (String key : keys) {
            Object value = body.get(key);
            if (value instanceof String text && !text.isBlank()) return text.trim();
        }
        return "";
    }

    private static int integerValue(Map<String, Object> body, int fallback, String... keys) {
        for (String key : keys) {
            Object value = body.get(key);
            if (value instanceof Number number) return number.intValue();
            if (value instanceof String text) {
                try { return Integer.parseInt(text.trim()); }
                catch (NumberFormatException ignored) { }
            }
        }
        return fallback;
    }
}
