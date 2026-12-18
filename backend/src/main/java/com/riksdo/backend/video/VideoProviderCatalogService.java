package com.riksdo.backend.video;

import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;

@Service
public class VideoProviderCatalogService {
    private final List<VideoGenerationProvider> providers;
    private final VideoProviderProperties properties;

    public VideoProviderCatalogService(List<VideoGenerationProvider> providers, VideoProviderProperties properties) {
        this.providers = List.copyOf(providers);
        this.properties = properties;
    }

    public VideoProviderCatalogResponse catalog() {
        List<VideoProviderCatalogResponse.Provider> safeProviders = providers.stream()
            .sorted(Comparator.comparing(VideoGenerationProvider::id))
            .map(provider -> new VideoProviderCatalogResponse.Provider(
                provider.id(),
                provider.displayName(),
                provider.configured(),
                provider.enabled(),
                provider.executionMode(),
                List.copyOf(provider.allowedModels())
            ))
            .toList();

        String requestedDefault = properties.getDefaultProvider();
        String selectedDefault = providers.stream()
            .filter(provider -> provider.id().equals(requestedDefault) && provider.enabled())
            .map(VideoGenerationProvider::id)
            .findFirst()
            .orElse("mock");

        return new VideoProviderCatalogResponse(
            selectedDefault,
            properties.getMaxDurationSeconds(),
            safeProviders
        );
    }
}
