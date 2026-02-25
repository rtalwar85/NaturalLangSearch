package com.naturallangsearch.app.model;

import java.util.List;

public record SearchResponse(
    String query,
    ParsedQueryView parsedQuery,
    CategoryMatchView category,
    int totalFetched,
    int totalMatched,
    List<ProductSummaryView> products,
    List<String> notes) {}
