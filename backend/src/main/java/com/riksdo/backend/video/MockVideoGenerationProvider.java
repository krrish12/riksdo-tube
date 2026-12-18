package com.riksdo.backend.video;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class MockVideoGenerationProvider implements VideoGenerationProvider {
    @Override public String id() { return "mock"; }
    @Override public String displayName() { return "Local preview"; }
    @Override public boolean configured() { return true; }
    @Override public boolean enabled() { return true; }
    @Override public String executionMode() { return "PREVIEW_ONLY"; }
    @Override public List<String> allowedModels() { return List.of("storyboard-preview"); }
}
