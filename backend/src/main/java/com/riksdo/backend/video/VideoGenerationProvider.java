package com.riksdo.backend.video;

import java.util.List;

/** Provider-neutral contract. Provider credentials remain inside server-side adapters. */
public interface VideoGenerationProvider {
    String id();
    String displayName();
    boolean configured();
    boolean enabled();
    String executionMode();
    List<String> allowedModels();
}
