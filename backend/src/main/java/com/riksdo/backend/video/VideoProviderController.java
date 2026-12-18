package com.riksdo.backend.video;

import com.riksdo.backend.auth.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/video")
public class VideoProviderController {
    private final VideoProviderCatalogService catalogService;

    public VideoProviderController(VideoProviderCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping("/providers")
    public VideoProviderCatalogResponse providers(HttpServletRequest request) {
        AuthenticatedUser.require(request);
        return catalogService.catalog();
    }
}
