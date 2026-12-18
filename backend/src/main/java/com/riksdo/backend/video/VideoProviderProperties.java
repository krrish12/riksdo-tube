package com.riksdo.backend.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashSet;
import java.util.Set;

/** Server-only provider configuration. Never serialize this class to API responses. */
@ConfigurationProperties(prefix = "riksdo.video")
public class VideoProviderProperties {
    private String defaultProvider = "mock";
    private String runwayApiKey = "";
    private Set<String> runwayAllowedModels = new LinkedHashSet<>();
    private String bigmodelApiKey = "";
    private Set<String> bigmodelAllowedModels = new LinkedHashSet<>();
    private int maxDurationSeconds = 10;

    public String getDefaultProvider() { return defaultProvider; }
    public void setDefaultProvider(String value) { this.defaultProvider = value == null ? "mock" : value.trim().toLowerCase(); }
    public String getRunwayApiKey() { return runwayApiKey; }
    public void setRunwayApiKey(String value) { this.runwayApiKey = value == null ? "" : value; }
    public Set<String> getRunwayAllowedModels() { return runwayAllowedModels; }
    public void setRunwayAllowedModels(Set<String> value) { this.runwayAllowedModels = value == null ? new LinkedHashSet<>() : new LinkedHashSet<>(value); }
    public String getBigmodelApiKey() { return bigmodelApiKey; }
    public void setBigmodelApiKey(String value) { this.bigmodelApiKey = value == null ? "" : value; }
    public Set<String> getBigmodelAllowedModels() { return bigmodelAllowedModels; }
    public void setBigmodelAllowedModels(Set<String> value) { this.bigmodelAllowedModels = value == null ? new LinkedHashSet<>() : new LinkedHashSet<>(value); }
    public int getMaxDurationSeconds() { return maxDurationSeconds; }
    public void setMaxDurationSeconds(int value) { this.maxDurationSeconds = Math.max(1, Math.min(value, 60)); }
}
