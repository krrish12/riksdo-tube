package com.riksdo.backend.ai;

import com.riksdo.backend.auth.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ai")
@ConditionalOnProperty(prefix = "riksdo.ai", name = "enabled", havingValue = "true")
public class AiChatController {
    private final AiConversationService conversations;
    private final AiPlatformClient aiPlatform;

    public AiChatController(AiConversationService conversations, AiPlatformClient aiPlatform) {
        this.conversations = conversations;
        this.aiPlatform = aiPlatform;
    }

    @PostMapping("/chat")
    @ResponseStatus(HttpStatus.OK)
    public AiChatResponse chat(@Valid @RequestBody AiChatRequest request, HttpServletRequest http) {
        return conversations.chat(request, AuthenticatedUser.require(http));
    }

    @PostMapping("/chat/{conversationId}/retry")
    public AiChatResponse retry(@PathVariable UUID conversationId, HttpServletRequest http) {
        return conversations.retry(conversationId, AuthenticatedUser.require(http));
    }

    @GetMapping("/chat/{conversationId}")
    public AiConversationResponse getConversation(@PathVariable UUID conversationId, HttpServletRequest http) {
        return conversations.getConversation(conversationId, AuthenticatedUser.require(http));
    }

    @DeleteMapping("/chat/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConversation(@PathVariable UUID conversationId, HttpServletRequest http) {
        conversations.deleteConversation(conversationId, AuthenticatedUser.require(http));
    }

    @GetMapping("/capabilities")
    public Map<String, Object> capabilities(HttpServletRequest http) {
        AuthenticatedUser.require(http);
        return aiPlatform.capabilities();
    }

    @GetMapping("/media/{modality}/jobs/{jobId}")
    public Map<String, Object> mediaJobStatus(
            @PathVariable String modality,
            @PathVariable String jobId,
            HttpServletRequest http) {
        AuthenticatedUser.require(http);
        return aiPlatform.mediaJobStatus(modality, jobId);
    }

    @PostMapping("/media/{modality}")
    public Map<String, Object> generateMedia(
            @PathVariable String modality,
            @Valid @RequestBody AiMediaTaskRequest request,
            HttpServletRequest http) {
        AuthenticatedUser.require(http);
        if ((request.prompt() == null || request.prompt().isBlank())
                && (request.input_url() == null || request.input_url().isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide a prompt or an input_url");
        }
        return aiPlatform.generateMedia(modality, request);
    }
    @GetMapping("/gpu/video/provider-status")\n    public Map<String, Object> cloudVideoProviderStatus(HttpServletRequest http) {\n        AuthenticatedUser.require(http);\n        return aiPlatform.videoProviderStatus();\n    }\n\n    @PostMapping("/gpu/video/generate")
    public Map<String, Object> generateCloudVideo(
            @Valid @RequestBody CloudVideoRequest request,
            HttpServletRequest http) {
        AuthenticatedUser.require(http);
        return aiPlatform.generateCloudVideo(request);
    }

    @GetMapping("/gpu/video/jobs/{videoId}")
    public Map<String, Object> cloudVideoJobStatus(
            @PathVariable String videoId,
            
            HttpServletRequest http) {
        AuthenticatedUser.require(http);
        return aiPlatform.cloudVideoJobStatus(videoId);
    }

}
