package com.naturallangsearch.app.config;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

@Configuration
public class HttpClientConfig {
  @Bean
  public RestTemplate restTemplate(RestTemplateBuilder builder, CommerceApiProperties properties) {
    return builder
        .setConnectTimeout(java.time.Duration.ofMillis(Math.max(1000, properties.getConnectTimeoutMs())))
        .setReadTimeout(java.time.Duration.ofMillis(Math.max(1000, properties.getReadTimeoutMs())))
        .build();
  }
}
