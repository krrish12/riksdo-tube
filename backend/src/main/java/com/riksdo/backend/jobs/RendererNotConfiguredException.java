package com.riksdo.backend.jobs;
public class RendererNotConfiguredException extends RuntimeException {
    public RendererNotConfiguredException() { super("Local renderer is not configured"); }
}