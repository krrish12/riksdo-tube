package com.riksdo.backend.jobs;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(VideoJobNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> notFound(VideoJobNotFoundException ex) {
        return Map.of("error", "not_found", "message", ex.getMessage());
    }
    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> badRequest(Exception ex) {
        return Map.of("error", "bad_request", "message", "Request validation failed");
    }
    @ExceptionHandler(RendererUnauthorizedException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Map<String, String> unauthorized(RendererUnauthorizedException ex) {
        return Map.of("error", "unauthorized", "message", ex.getMessage());
    }
    @ExceptionHandler(RendererNotConfiguredException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Map<String, String> rendererNotConfigured(RendererNotConfiguredException ex) {
        return Map.of("error", "renderer_not_configured", "message", ex.getMessage());
    }
}