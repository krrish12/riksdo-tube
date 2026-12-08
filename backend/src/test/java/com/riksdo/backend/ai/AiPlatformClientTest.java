package com.riksdo.backend.ai;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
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
    void refusesInferenceWhenPrivateServiceKeyIsMissing() {
        AiPlatformClient client = new AiPlatformClient(
            RestClient.builder(), "http://localhost:8090", "Qwen/Qwen3-0.6B", " ");

        assertThrows(ResponseStatusException.class,
            () -> client.chat(List.of(new AiMessage("user", "Hi"))));
    }
}
