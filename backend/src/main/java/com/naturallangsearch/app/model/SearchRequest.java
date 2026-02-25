package com.naturallangsearch.app.model;

public record SearchRequest(
    String query, Integer pageSize, String storeId, String serverName, Boolean fastMode) {}
