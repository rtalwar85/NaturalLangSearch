package com.naturallangsearch.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "commerce.api")
public class CommerceApiProperties {
  private String baseUrl;
  private String storeId;
  private String langId;
  private String categoryProfileName;
  private String categoryDepthAndLimit;
  private int defaultPageSize = 24;
  private int connectTimeoutMs = 5000;
  private int readTimeoutMs = 20000;

  public String getBaseUrl() {
    return baseUrl;
  }

  public void setBaseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
  }

  public String getStoreId() {
    return storeId;
  }

  public void setStoreId(String storeId) {
    this.storeId = storeId;
  }

  public String getLangId() {
    return langId;
  }

  public void setLangId(String langId) {
    this.langId = langId;
  }

  public String getCategoryProfileName() {
    return categoryProfileName;
  }

  public void setCategoryProfileName(String categoryProfileName) {
    this.categoryProfileName = categoryProfileName;
  }

  public String getCategoryDepthAndLimit() {
    return categoryDepthAndLimit;
  }

  public void setCategoryDepthAndLimit(String categoryDepthAndLimit) {
    this.categoryDepthAndLimit = categoryDepthAndLimit;
  }

  public int getDefaultPageSize() {
    return defaultPageSize;
  }

  public void setDefaultPageSize(int defaultPageSize) {
    this.defaultPageSize = defaultPageSize;
  }

  public int getConnectTimeoutMs() {
    return connectTimeoutMs;
  }

  public void setConnectTimeoutMs(int connectTimeoutMs) {
    this.connectTimeoutMs = connectTimeoutMs;
  }

  public int getReadTimeoutMs() {
    return readTimeoutMs;
  }

  public void setReadTimeoutMs(int readTimeoutMs) {
    this.readTimeoutMs = readTimeoutMs;
  }
}
