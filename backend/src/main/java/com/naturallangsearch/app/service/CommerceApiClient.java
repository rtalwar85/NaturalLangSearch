package com.naturallangsearch.app.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.naturallangsearch.app.config.CommerceApiProperties;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

@Service
public class CommerceApiClient {
  private static final long CATEGORY_RESPONSE_CACHE_TTL_MS = 5 * 60 * 1000L;
  private static final long PRODUCT_RESPONSE_CACHE_TTL_MS = 30 * 1000L;
  private static final int MAX_RESPONSE_CACHE_ENTRIES = 500;

  private final RestTemplate restTemplate;
  private final CommerceApiProperties properties;
  private final Map<String, CachedResponse> responseCache = new ConcurrentHashMap<>();

  public CommerceApiClient(RestTemplate restTemplate, CommerceApiProperties properties) {
    this.restTemplate = restTemplate;
    this.properties = properties;
  }

  public JsonNode fetchTopCategories() {
    return fetchTopCategories(null, null);
  }

  public JsonNode fetchTopCategories(String storeIdOverride) {
    return fetchTopCategories(null, storeIdOverride);
  }

  public JsonNode fetchTopCategories(String baseUrlOverride, String storeIdOverride) {
    String baseUrl = resolveBaseUrl(baseUrlOverride);
    String storeId = resolveStoreId(storeIdOverride);
    String url =
        baseUrl
            + "/search/resources/store/"
            + storeId
            + "/categoryview/@top";
    return get(
        UriComponentsBuilder.fromHttpUrl(url)
            .queryParam("profileName", safe(properties.getCategoryProfileName()))
            .queryParam("depthAndLimit", safe(properties.getCategoryDepthAndLimit()))
            .queryParam("langId", safe(properties.getLangId()))
            .build(true)
            .toUriString());
  }

  public JsonNode fetchProductsByCategory(String categoryId, int pageSize) {
    return fetchProductsByCategory(null, null, categoryId, pageSize, null);
  }

  public JsonNode fetchProductsByCategory(String storeIdOverride, String categoryId, int pageSize) {
    return fetchProductsByCategory(null, storeIdOverride, categoryId, pageSize, null);
  }

  public JsonNode fetchProductsByCategory(
      String baseUrlOverride, String storeIdOverride, String categoryId, int pageSize) {
    return fetchProductsByCategory(baseUrlOverride, storeIdOverride, categoryId, pageSize, null);
  }

  public JsonNode fetchProductsByCategory(
      String baseUrlOverride,
      String storeIdOverride,
      String categoryId,
      int pageSize,
      Integer pageNumber) {
    String baseUrl = resolveBaseUrl(baseUrlOverride);
    String storeId = resolveStoreId(storeIdOverride);
    String url =
        baseUrl
            + "/search/resources/store/"
            + storeId
            + "/productview/byCategory/"
            + safe(categoryId);
    return get(
        UriComponentsBuilder.fromHttpUrl(url)
            .queryParam("pageSize", Math.max(1, pageSize))
            .queryParamIfPresent("pageNumber", java.util.Optional.ofNullable(normalizePageNumber(pageNumber)))
            .build(true)
            .toUriString());
  }

  public String resolveEffectiveBaseUrl(String baseUrlOverride) {
    return resolveBaseUrl(baseUrlOverride);
  }

  private String resolveStoreId(String storeIdOverride) {
    String candidate = safe(storeIdOverride);
    String storeId = candidate.isEmpty() ? safe(properties.getStoreId()) : candidate;
    if (storeId.isEmpty()) {
      throw new IllegalArgumentException("Store ID is required.");
    }
    if (!storeId.matches("[A-Za-z0-9_-]+")) {
      throw new IllegalArgumentException("Store ID contains invalid characters.");
    }
    return storeId;
  }

  private String resolveBaseUrl(String baseUrlOverride) {
    String configured = stripTrailingSlash(properties.getBaseUrl());
    String override = safe(baseUrlOverride);
    if (override.isEmpty()) {
      if (configured.isEmpty()) {
        throw new IllegalArgumentException("Commerce base URL is required.");
      }
      return configured;
    }

    if (override.matches("(?i)^https?://.+")) {
      return normalizeExplicitBaseUrl(override);
    }

    String hostPort = override;
    if (hostPort.contains("/") || hostPort.contains("?") || hostPort.contains("#")) {
      throw new IllegalArgumentException("Server name must be a hostname[:port] or a full http(s) URL.");
    }

    URI configuredUri = parseUri(configured);
    String scheme = configuredUri != null && configuredUri.getScheme() != null
        ? configuredUri.getScheme()
        : "http";
    int configuredPort = configuredUri == null ? -1 : configuredUri.getPort();
    String configuredPath = configuredUri == null ? "" : safe(configuredUri.getPath());

    String host = hostPort;
    int port = configuredPort;
    int colonIndex = hostPort.lastIndexOf(':');
    if (colonIndex > -1 && colonIndex < hostPort.length() - 1 && hostPort.indexOf(':') == colonIndex) {
      String maybePort = hostPort.substring(colonIndex + 1);
      if (maybePort.matches("\\d{1,5}")) {
        host = hostPort.substring(0, colonIndex);
        try {
          port = Integer.parseInt(maybePort);
        } catch (NumberFormatException ignored) {
          port = configuredPort;
        }
      }
    }

    host = safe(host);
    if (host.isEmpty() || !host.matches("[A-Za-z0-9._-]+")) {
      throw new IllegalArgumentException("Server name contains invalid characters.");
    }

    try {
      URI built = new URI(scheme, null, host, port, configuredPath.isEmpty() ? null : configuredPath, null, null);
      return stripTrailingSlash(built.toString());
    } catch (URISyntaxException ex) {
      throw new IllegalArgumentException("Invalid server name / base URL.");
    }
  }

  private String normalizeExplicitBaseUrl(String value) {
    URI uri = parseUri(value);
    if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
      throw new IllegalArgumentException("Invalid commerce base URL.");
    }
    String scheme = uri.getScheme().toLowerCase();
    if (!"http".equals(scheme) && !"https".equals(scheme)) {
      throw new IllegalArgumentException("Commerce base URL must use http or https.");
    }
    try {
      URI rebuilt =
          new URI(
              scheme,
              null,
              uri.getHost(),
              uri.getPort(),
              safe(uri.getPath()).isEmpty() ? null : uri.getPath(),
              null,
              null);
      return stripTrailingSlash(rebuilt.toString());
    } catch (URISyntaxException ex) {
      throw new IllegalArgumentException("Invalid commerce base URL.");
    }
  }

  private URI parseUri(String value) {
    String normalized = safe(value);
    if (normalized.isEmpty()) {
      return null;
    }
    try {
      return new URI(normalized);
    } catch (Exception ignored) {
      return null;
    }
  }

  private JsonNode get(String url) {
    long now = System.currentTimeMillis();
    CachedResponse cached = responseCache.get(url);
    if (cached != null && cached.isFresh(now)) {
      return cached.body().deepCopy();
    }

    try {
      ResponseEntity<JsonNode> response = restTemplate.getForEntity(url, JsonNode.class);
      if (response.getBody() == null) {
        throw new IllegalStateException("Commerce API returned an empty response.");
      }
      JsonNode body = response.getBody();
      long ttlMs = resolveCacheTtlMs(url);
      if (ttlMs > 0) {
        maybePruneCache(now);
        responseCache.put(url, new CachedResponse(body.deepCopy(), now + ttlMs));
      }
      return body;
    } catch (RestClientException ex) {
      throw new IllegalStateException("Commerce API request failed: " + safeMessage(ex.getMessage()));
    }
  }

  private long resolveCacheTtlMs(String url) {
    String normalized = safe(url).toLowerCase();
    if (normalized.contains("/categoryview/")) {
      return CATEGORY_RESPONSE_CACHE_TTL_MS;
    }
    if (normalized.contains("/productview/bycategory/")) {
      return PRODUCT_RESPONSE_CACHE_TTL_MS;
    }
    return 0L;
  }

  private void maybePruneCache(long now) {
    if (responseCache.size() < MAX_RESPONSE_CACHE_ENTRIES) {
      return;
    }
    responseCache.entrySet().removeIf(entry -> !entry.getValue().isFresh(now));
    if (responseCache.size() < MAX_RESPONSE_CACHE_ENTRIES) {
      return;
    }
    int removals = 0;
    for (String key : responseCache.keySet()) {
      responseCache.remove(key);
      removals += 1;
      if (responseCache.size() < MAX_RESPONSE_CACHE_ENTRIES || removals >= 50) {
        break;
      }
    }
  }

  private Integer normalizePageNumber(Integer pageNumber) {
    if (pageNumber == null) {
      return null;
    }
    return Math.max(1, pageNumber);
  }

  private String stripTrailingSlash(String value) {
    String normalized = safe(value);
    while (normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    return normalized;
  }

  private String safe(String value) {
    return value == null ? "" : value.trim();
  }

  private String safeMessage(String value) {
    String normalized = safe(value);
    return normalized.isEmpty() ? "Unknown HTTP error." : normalized;
  }

  private record CachedResponse(JsonNode body, long expiresAtEpochMs) {
    boolean isFresh(long now) {
      return now < expiresAtEpochMs && body != null;
    }
  }
}
