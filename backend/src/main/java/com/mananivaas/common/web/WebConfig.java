package com.mananivaas.common.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.mananivaas.membership.TenantAccessInterceptor;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final TenantAccessInterceptor tenantAccessInterceptor;

    public WebConfig(TenantAccessInterceptor tenantAccessInterceptor) {
        this.tenantAccessInterceptor = tenantAccessInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(tenantAccessInterceptor).addPathPatterns("/api/v1/apartments/**");
    }
}
