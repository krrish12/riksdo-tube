package com.riksdo.backend.ai;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

class AiPlatformClientTest {
    @Test
    void sendsPrivateBearerTokenToInferenceService() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AiPlatformClient client = new AiPlatformClient(
            builder, "http://localhost:8090", "Qwen/Qwen3-0.6B", "test-secret");

        server.expect(requestTo("http://localhost:8090/v1/chat/completions"))
            .andExpect(method(POST))
            .andExpect(header("Authorization", "Bearer test-secret"))
            .andRespond(withSuccess("""
                {"model":"Qwen/Qwen3-0.6B","choices":[{"message":{"content":"Hello"}}]}
                """, MediaType.APPLICATION_JSON));

        AiChatResponse response = client.chat(List.of(new AiMessage("user", "Hi")));

        assertEquals("Hello", response.response());
        server.verify();
    }


    @Test
    void fetchesLiveCapabilityRegistryWithPrivateBearerToken() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AiPlatformClient client = new AiPlatformClient(
            builder, "http://localhost:8090", "Qwen/Qwen3-0.6B", "test-secret");

        server.expect(requestTo("http://localhost:8090/capabilities"))
            .andExpect(method(GET))
            .andExpect(header("Authorization", "Bearer test-secret"))
            .andRespond(withSuccess("""
                {"chat":{"status":"available"},"text_to_video":{"status":"unavailable"}}
                """, MediaType.APPLICATION_JSON));

        assertEquals("unavailable",
            ((java.util.Map<?, ?>) client.capabilities().get("text_to_video")).get("status"));
        server.verify();
    }

    @Test
    void forwardsMediaGenerationTaskToConfiguredModelGateway() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AiPlatformClient client = new AiPlatformClient(
            builder, "http://localhost:8090", "Qwen/Qwen3-0.6B", "test-secret");

        server.expect(requestTo("http://localhost:8090/v1/media/text_to_video"))
            .andExpect(method(POST))
            .andExpect(header("Authorization", "Bearer test-secret"))
            .andExpect(content().json("""
                {"prompt":"A cinematic mountain sunrise","language":"English","input_url":"","options":{"duration_seconds":"5"}}
                """))
            .andRespond(withSuccess("""
                {"task_id":"worker-task-1","status":"queued"}
                """, MediaType.APPLICATION_JSON));

        var result = client.generateMedia("text_to_video",
            new AiMediaTaskRequest("A cinematic mountain sunrise", "English", null,
                java.util.Map.of("duration_seconds", "5")));

        assertEquals("queued", result.get("status"));
        server.verify();
    }

    @Test
    void refusesCapabilitiesWhenPrivateServiceKeyIsMissing() {
        AiPlatformClient client = new AiPlatformClient(
            RestClient.builder(), "http://localhost:8090", "Qwen/Qwen3-0.6B", " ");

        assertThrows(ResponseStatusException.class, client::capabilities);
    }

    @Test
    void refusesInferenceWhenPrivateServiceKeyIsMissing() {
        AiPlatformClient client = new AiPlatformClient(
            RestClient.builder(), "http://localhost:8090", "Qwen/Qwen3-0.6B", " ");

        assertThrows(ResponseStatusException.class,
            () -> client.chat(List.of(new AiMessage("user", "Hi"))));
    }
    @Test
    void submitsCloudVideoGenerationThroughPrivateGatewayKey() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AiPlatformClient client = new AiPlatformClient(
            builder, "http://localhost:8090", "Qwen/Qwen3-0.6B", "test-secret");

        server.expect(requestTo("http://localhost:8090/v1/gpu/video/generate"))
            .andExpect(method(POST))
            .andExpect(header("Authorization", "Bearer test-secret"))
            .andExpect(content().json("""
                {"prompt":"Cinematic ocean sunrise","model":"agnes-video-2.5-flash","seconds":5,"aspect_ratio":"16:9"}
                """))
            .andRespond(withSuccess("""
                {"job_id":"agnes-job-1","status":"queued","provider":"agnes"}
                """, MediaType.APPLICATION_JSON));

        var result = client.generateCloudVideo(new CloudVideoRequest(
            "Cinematic ocean sunrise", "agnes-video-2.5-flash", 5, "16:9", null));

        assertEquals("agnes-job-1", result.get("job_id"));
        server.verify();
    }

    @Test
    void pollsCloudVideoJobThroughPrivateGatewayKey() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AiPlatformClient client = new AiPlatformClient(
            builder, "http://localhost:8090", "Qwen/Qwen3-0.6B", "test-secret");

        server.expect(requestTo("http://localhost:8090/v1/gpu/video/jobs/agnes-job-1?model=agnes-video-2.5-flash"))
            .andExpect(method(GET))
            .andExpect(header("Authorization", "Bearer test-secret"))
            .andRespond(withSuccess("""
                {"job_id":"agnes-job-1","status":"completed","video_url":"https://cdn.example/video.mp4"}
                """, MediaType.APPLICATION_JSON));

        var result = client.cloudVideoJobStatus("agnes-job-1", "agnes-video-2.5-flash");

        assertEquals("completed", result.get("status"));
        server.verify();
    }


}
