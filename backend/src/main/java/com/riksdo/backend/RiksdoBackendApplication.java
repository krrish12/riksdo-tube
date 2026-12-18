package com.riksdo.backend;

import com.riksdo.backend.video.VideoProviderProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(VideoProviderProperties.class)
public class RiksdoBackendApplication {
    public static void main(String[] args) {
        SpringApplication.run(RiksdoBackendApplication.class, args);
    }
}