package com.naturallangsearch.app.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class NaturalLanguageParser {
  private static final Pattern PRICE_BETWEEN_PATTERN =
      Pattern.compile(
          "(?:between|from)\\s*\\$?(\\d+(?:\\.\\d+)?)\\s*(?:and|to|-|–|—|−)\\s*\\$?(\\d+(?:\\.\\d+)?)",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern PRICE_RANGE_PATTERN =
      Pattern.compile("\\$?(\\d+(?:\\.\\d+)?)\\s*(?:-|–|—|−)\\s*\\$?(\\d+(?:\\.\\d+)?)");
  private static final Pattern PRICE_UNDER_PATTERN =
      Pattern.compile(
          "(?:under|below|less\\s+than|max(?:imum)?|up\\s+to)\\s*\\$?(\\d+(?:\\.\\d+)?)",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern PRICE_OVER_PATTERN =
      Pattern.compile(
          "(?:over|above|more\\s+than|min(?:imum)?|at\\s+least)\\s*\\$?(\\d+(?:\\.\\d+)?)",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern SIZE_RANGE_PATTERN =
      Pattern.compile(
          "\\bsizes?\\s*(?:is|are|=|:)?\\s*(?:between|from)?\\s*(\\d{1,2}(?:\\.5)?)\\s*(?:and|to|-|–|—|−)\\s*(\\d{1,2}(?:\\.5)?)\\b",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern EXPLICIT_PRICE_CUE_PATTERN =
      Pattern.compile(
          "(?:\\$|\\bprice\\b|\\bpriced\\b|\\bunder\\b|\\bbelow\\b|\\bover\\b|\\babove\\b|\\bmin(?:imum)?\\b|\\bmax(?:imum)?\\b)",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern SIZE_NUMERIC_PATTERN =
      Pattern.compile("\\bsizes?\\s*(?:is|are|=|:)?\\s*(\\d{1,2}(?:\\.5)?)\\b", Pattern.CASE_INSENSITIVE);

  private static final Map<String, String> COLOR_ALIASES =
      Map.ofEntries(
          Map.entry("red", "red"),
          Map.entry("blue", "blue"),
          Map.entry("navy", "navy"),
          Map.entry("green", "green"),
          Map.entry("black", "black"),
          Map.entry("white", "white"),
          Map.entry("yellow", "yellow"),
          Map.entry("orange", "orange"),
          Map.entry("pink", "pink"),
          Map.entry("purple", "purple"),
          Map.entry("brown", "brown"),
          Map.entry("grey", "gray"),
          Map.entry("gray", "gray"),
          Map.entry("beige", "beige"),
          Map.entry("cream", "cream"),
          Map.entry("silver", "silver"),
          Map.entry("gold", "gold"),
          Map.entry("maroon", "maroon"),
          Map.entry("khaki", "khaki"));

  private static final Map<String, String> SIZE_ALIASES =
      new LinkedHashMap<>(
          Map.ofEntries(
              Map.entry("xs", "XS"),
              Map.entry("extra small", "XS"),
              Map.entry("small", "S"),
              Map.entry("s", "S"),
              Map.entry("medium", "M"),
              Map.entry("m", "M"),
              Map.entry("large", "L"),
              Map.entry("l", "L"),
              Map.entry("xl", "XL"),
              Map.entry("extra large", "XL"),
              Map.entry("xxl", "XXL"),
              Map.entry("2xl", "XXL"),
              Map.entry("xxxl", "XXXL"),
              Map.entry("3xl", "XXXL")));

  private static final Set<String> STOP_WORDS =
      Set.of(
          "please",
          "show",
          "find",
          "search",
          "give",
          "bring",
          "get",
          "list",
          "all",
          "any",
          "the",
          "me",
          "i",
          "is",
          "are",
          "want",
          "need",
          "just",
          "only",
          "product",
          "products",
          "for",
          "with",
          "and",
          "or",
          "in",
          "on",
          "under",
          "below",
          "over",
          "above",
          "between",
          "from",
          "to",
          "size",
          "priced",
          "price",
          "less",
          "more",
          "than",
          "at",
          "least",
          "up",
          "max",
          "maximum",
          "min",
          "minimum");

  public ParsedCriteria parse(String rawQuery) {
    String originalQuery = rawQuery == null ? "" : rawQuery.trim();
    String normalized = originalQuery.toLowerCase(Locale.ROOT);

    LinkedHashSet<String> colors = new LinkedHashSet<>();
    LinkedHashSet<String> sizes = new LinkedHashSet<>();

    for (Map.Entry<String, String> entry : COLOR_ALIASES.entrySet()) {
      if (containsToken(normalized, entry.getKey())) {
        colors.add(entry.getValue());
      }
    }

    for (Map.Entry<String, String> entry : SIZE_ALIASES.entrySet()) {
      if (containsToken(normalized, entry.getKey())) {
        sizes.add(entry.getValue());
      }
    }

    String normalizedForPrice = normalized;
    boolean hasSizeCue = containsToken(normalized, "size") || containsToken(normalized, "sizes");
    Matcher sizeRangeMatcher = SIZE_RANGE_PATTERN.matcher(normalized);
    StringBuffer sizeRangeStripped = new StringBuffer();
    boolean foundSizeRange = false;
    while (sizeRangeMatcher.find()) {
      addNumericSizeRange(sizes, sizeRangeMatcher.group(1), sizeRangeMatcher.group(2));
      sizeRangeMatcher.appendReplacement(sizeRangeStripped, " ");
      foundSizeRange = true;
    }
    if (foundSizeRange) {
      sizeRangeMatcher.appendTail(sizeRangeStripped);
      normalizedForPrice = sizeRangeStripped.toString();
    }

    Matcher numericSizeMatcher = SIZE_NUMERIC_PATTERN.matcher(normalized);
    while (numericSizeMatcher.find()) {
      sizes.add(numericSizeMatcher.group(1));
    }

    BigDecimal minPrice = null;
    BigDecimal maxPrice = null;

    Matcher betweenMatcher = PRICE_BETWEEN_PATTERN.matcher(normalizedForPrice);
    if (betweenMatcher.find()) {
      BigDecimal first = toDecimal(betweenMatcher.group(1));
      BigDecimal second = toDecimal(betweenMatcher.group(2));
      if (first != null && second != null) {
        minPrice = first.min(second);
        maxPrice = first.max(second);
      }
    } else {
      Matcher rangeMatcher = PRICE_RANGE_PATTERN.matcher(normalizedForPrice);
      boolean allowBareRangeAsPrice =
          !hasSizeCue || EXPLICIT_PRICE_CUE_PATTERN.matcher(normalizedForPrice).find();
      if (allowBareRangeAsPrice && rangeMatcher.find()) {
        BigDecimal first = toDecimal(rangeMatcher.group(1));
        BigDecimal second = toDecimal(rangeMatcher.group(2));
        if (first != null && second != null) {
          minPrice = first.min(second);
          maxPrice = first.max(second);
        }
      }
    }

    if (minPrice == null || maxPrice == null) {
      Matcher underMatcher = PRICE_UNDER_PATTERN.matcher(normalizedForPrice);
      if (underMatcher.find()) {
        BigDecimal value = toDecimal(underMatcher.group(1));
        if (value != null) {
          maxPrice = value;
        }
      }

      Matcher overMatcher = PRICE_OVER_PATTERN.matcher(normalizedForPrice);
      if (overMatcher.find()) {
        BigDecimal value = toDecimal(overMatcher.group(1));
        if (value != null) {
          minPrice = value;
        }
      }
    }

    List<String> categoryTokens = new ArrayList<>();
    for (String token : tokenize(normalized)) {
      if (token.isBlank() || isNumeric(token)) {
        continue;
      }
      if (COLOR_ALIASES.containsKey(token) || SIZE_ALIASES.containsKey(token) || STOP_WORDS.contains(token)) {
        continue;
      }
      categoryTokens.add(stemToken(token));
    }

    return new ParsedCriteria(
        originalQuery,
        normalized,
        List.copyOf(colors),
        List.copyOf(sizes),
        minPrice,
        maxPrice,
        List.copyOf(categoryTokens));
  }

  private boolean containsToken(String haystack, String token) {
    if (token.contains(" ")) {
      return haystack.contains(token);
    }
    return haystack.matches(".*\\b" + Pattern.quote(token) + "\\b.*");
  }

  private List<String> tokenize(String text) {
    if (text == null || text.isBlank()) {
      return List.of();
    }
    return Arrays.stream(text.split("[^a-z0-9]+"))
        .filter(token -> !token.isBlank())
        .toList();
  }

  private String stemToken(String token) {
    if (token == null) {
      return "";
    }
    String normalized = token.trim().toLowerCase(Locale.ROOT);
    if (normalized.length() > 4 && normalized.endsWith("ies")) {
      return normalized.substring(0, normalized.length() - 3) + "y";
    }
    if (normalized.length() > 4 && normalized.endsWith("es")) {
      return normalized.substring(0, normalized.length() - 2);
    }
    if (normalized.length() > 3 && normalized.endsWith("s")) {
      return normalized.substring(0, normalized.length() - 1);
    }
    return normalized;
  }

  private boolean isNumeric(String token) {
    try {
      new BigDecimal(token);
      return true;
    } catch (Exception ignored) {
      return false;
    }
  }

  private void addNumericSizeRange(Set<String> sizes, String rawStart, String rawEnd) {
    BigDecimal start = toDecimal(rawStart);
    BigDecimal end = toDecimal(rawEnd);
    if (start == null || end == null) {
      return;
    }

    BigDecimal min = start.min(end);
    BigDecimal max = start.max(end);
    boolean useHalfStep =
        hasFractionalHalf(min) || hasFractionalHalf(max);
    BigDecimal step = useHalfStep ? new BigDecimal("0.5") : BigDecimal.ONE;

    int guard = 0;
    for (BigDecimal current = min; current.compareTo(max) <= 0 && guard < 200; current = current.add(step)) {
      sizes.add(formatNumericSize(current));
      guard++;
    }
  }

  private boolean hasFractionalHalf(BigDecimal value) {
    if (value == null) {
      return false;
    }
    BigDecimal doubled = value.multiply(new BigDecimal("2"));
    return doubled.stripTrailingZeros().scale() > 0 || value.stripTrailingZeros().scale() > 0;
  }

  private String formatNumericSize(BigDecimal value) {
    if (value == null) {
      return "";
    }
    return value.stripTrailingZeros().toPlainString();
  }

  private BigDecimal toDecimal(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return new BigDecimal(raw.trim());
    } catch (Exception ignored) {
      return null;
    }
  }

  public record ParsedCriteria(
      String originalQuery,
      String normalizedQuery,
      List<String> colors,
      List<String> sizes,
      BigDecimal minPrice,
      BigDecimal maxPrice,
      List<String> categoryTokens) {}
}
