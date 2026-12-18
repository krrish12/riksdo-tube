package com.riksdo.backend.video;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class VideoProviderCatalogServiceTest {
    @Test
    void defaultsToPreviewWhenLiveProviderIsNotConfigured() {
        VideoProviderProperties properties = new VideoProviderProperties();
        properties.setDefaultProvider("runway");
        properties.setRunwayApiKey(" ");
        properties.setRunwayAllowedModels(Set.of("model-a"));

        VideoProviderCatalogService service = new VideoProviderCatalogService(
            List.of(new MockVideoGenerationProvider(), new RunwayVideoGenerationProvider(properties)),
            properties
        );

        VideoProviderCatalogResponse response = service.catalog();

        assertEquals("mock", response.defaultProvider());
        assertTrue(response.providers().stream().anyMatch(p -> p.id().equals("mock") && p.enabled()));
        assertTrue(response.providers().stream().anyMatch(p -> p.id().equals("runway") && !p.configured() && !p.enabled()));
    }

    @Test
    void liveProviderRequiresBothServerKeyAndExplicitModelAllowlist() {
        VideoProviderProperties properties = new VideoProviderProperties();
        properties.setRunwayApiKey("server-secret");
        RunwayVideoGenerationProvider provider = new RunwayVideoGenerationProvider(properties);

        assertTrue(provider.configured());
        assertFalse(provider.enabled());

        properties.setRunwayAllowedModels(Set.of("approved-model"));
        assertTrue(provider.enabled());
        assertEquals(List.of("approved-model"), provider.allowedModels());
    }
}
