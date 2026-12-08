package com.riksdo.backend.jobs;
public class RendererUnauthorizedException extends RuntimeException {
    public RendererUnauthorizedException() { super("Invalid renderer credentials"); }
}