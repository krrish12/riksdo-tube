package com.riksdo.backend.video;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class RunwayVideoGenerationProvider implements VideoGenerationProvider {
    private final VideoProviderProperties properties;

    public RunwayVideoGenerationProvider(VideoProviderProperties properties) {
        this.properties = properties;
    }

    @Override public String id() { return "runway"; }
    @Override public String displayName() { return "Runway"; }
    @Override public boolean configured() { return !properties.getRunwayApiKey().isBlank(); }
    @Override public boolean enabled() { return configured() && !allowedModels().isEmpty(); }
    @Override public String executionMode() { return "LIVE"; }
    @Override public List<String> allowedModels() {
        return properties.getRunwayAllowedModels().stream().filter(s -> s != null && !s.isBlank()).sorted().toList();
    }
}
