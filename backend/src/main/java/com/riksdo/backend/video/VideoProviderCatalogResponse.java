package com.riksdo.backend.video;

import java.util.List;

public record VideoProviderCatalogResponse(
    String defaultProvider,
    int maxDurationSeconds,
    List<Provider> providers
) {
    public record Provider(
        String id,
        String name,
        boolean configured,
        boolean enabled,
        String executionMode,
        List<String> models
    ) {}
}
