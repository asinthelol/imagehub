package com.imagehub.api.config;

import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final String allowedOrigin;
    private final Path uploadDir;

    public WebConfig(@Value("${imagehub.allowed-origin}") String allowedOrigin,
                     @Value("${imagehub.upload-dir}") String uploadDir) {
        this.allowedOrigin = allowedOrigin;
        this.uploadDir = Path.of(uploadDir).toAbsolutePath();
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigin)
                .allowedMethods("GET", "POST", "DELETE")
                .allowCredentials(true);

        registry.addMapping("/uploads/**")
                .allowedOrigins(allowedOrigin)
                .allowedMethods("GET");
    }

    // Serve uploaded files at /uploads/** (the .NET app did this with wwwroot + UseStaticFiles).
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(uploadDir.toUri().toString());
    }

    // Browsers shall not guess a file's type, nor run scripts in one opened as a page.
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                response.setHeader("X-Content-Type-Options", "nosniff");
                response.setHeader("Content-Security-Policy", "default-src 'none'; sandbox");
                return true;
            }
        }).addPathPatterns("/uploads/**");
    }
}
