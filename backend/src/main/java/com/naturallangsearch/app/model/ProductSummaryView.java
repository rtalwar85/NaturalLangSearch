package com.naturallangsearch.app.model;

import java.math.BigDecimal;
import java.util.List;

public record ProductSummaryView(
    String id,
    String name,
    String sku,
    BigDecimal price,
    String currency,
    String imageUrl,
    String productUrl,
    String shortDescription,
    List<String> colors,
    List<String> sizes) {}
