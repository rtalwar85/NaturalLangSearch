package com.naturallangsearch.app.model;

import java.math.BigDecimal;
import java.util.List;

public record ParsedQueryView(
    String originalQuery,
    List<String> colors,
    List<String> sizes,
    BigDecimal minPrice,
    BigDecimal maxPrice) {}
