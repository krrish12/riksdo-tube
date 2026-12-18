package com.riksdo.backend.video;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class BigModelVideoGenerationProvider implements VideoGenerationProvider {
    private final VideoProviderProperties properties;

    public BigModelVideoGenerationProvider(VideoProviderProperties properties) {
        this.properties = properties;
    }

    @Override public String id() { return "bigmodel"; }
    @Override public String displayName() { return "BigModel"; }
    @Override public boolean configured() { return !properties.getBigmodelApiKey().isBlank(); }
    @Override public boolean enabled() { return configured() && !allowedModels().isEmpty(); }
    @Override public String executionMode() { return "LIVE"; }
    @Override public List<String> allowedModels() {
        return properties.getBigmodelAllowedModels().stream().filter(s -> s != null && !s.isBlank()).sorted().toList();
    }
}
