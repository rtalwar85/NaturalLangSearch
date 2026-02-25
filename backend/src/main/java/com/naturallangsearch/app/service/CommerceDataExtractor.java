package com.naturallangsearch.app.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.naturallangsearch.app.model.ProductSummaryView;
import com.naturallangsearch.app.service.NaturalLanguageParser.ParsedCriteria;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class CommerceDataExtractor {
  private static final Set<String> COLOR_WORDS =
      Set.of(
          "red",
          "blue",
          "navy",
          "green",
          "black",
          "white",
          "yellow",
          "orange",
          "pink",
          "purple",
          "brown",
          "gray",
          "grey",
          "beige",
          "cream",
          "silver",
          "gold",
          "maroon",
          "khaki");

  public List<CategoryCandidate> extractCategories(JsonNode root) {
    List<CategoryCandidate> output = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>();
    Deque<JsonNode> stack = new ArrayDeque<>();
    stack.push(root);
    while (!stack.isEmpty()) {
      JsonNode node = stack.pop();
      if (node == null || node.isNull()) {
        continue;
      }
      if (node.isArray()) {
        for (JsonNode child : node) {
          stack.push(child);
        }
        continue;
      }
      if (!node.isObject()) {
        continue;
      }

      String id = firstText(node, "uniqueID", "categoryId", "catalogGroupId", "id", "identifier");
      String name = firstText(node, "name", "catalogGroupName", "label", "title");
      if (!id.isBlank() && !name.isBlank()) {
        String key = id + "|" + name.toLowerCase(Locale.ROOT);
        if (seen.add(key)) {
          output.add(new CategoryCandidate(id, name));
        }
      }

      node.fields().forEachRemaining(entry -> stack.push(entry.getValue()));
    }
    return output;
  }

  public List<ProductCandidate> extractProducts(JsonNode root) {
    List<ProductCandidate> output = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>();

    JsonNode catalogEntryView = root.path("catalogEntryView");
    if (catalogEntryView.isArray()) {
      for (JsonNode node : catalogEntryView) {
        if (node instanceof ObjectNode objectNode) {
          ProductCandidate candidate = toProductCandidate(objectNode);
          if (candidate != null && seen.add(candidate.uniqueKey())) {
            output.add(candidate);
          }
        }
      }
      return output;
    }

    Deque<JsonNode> stack = new ArrayDeque<>();
    stack.push(root);
    while (!stack.isEmpty()) {
      JsonNode node = stack.pop();
      if (node == null || node.isNull()) {
        continue;
      }
      if (node.isArray()) {
        for (JsonNode child : node) {
          stack.push(child);
        }
        continue;
      }
      if (!(node instanceof ObjectNode objectNode)) {
        continue;
      }
      if (looksLikeProduct(objectNode)) {
        ProductCandidate candidate = toProductCandidate(objectNode);
        if (candidate != null && seen.add(candidate.uniqueKey())) {
          output.add(candidate);
        }
      }
      node.fields().forEachRemaining(entry -> stack.push(entry.getValue()));
    }
    return output;
  }

  public boolean matches(ProductCandidate product, ParsedCriteria parsed) {
    if (!parsed.colors().isEmpty() && !matchesColor(product, parsed.colors())) {
      return false;
    }

    if (!parsed.sizes().isEmpty() && !matchesSize(product, parsed.sizes())) {
      return false;
    }

    if (parsed.minPrice() != null || parsed.maxPrice() != null) {
      if (product.price() == null) {
        return false;
      }
      if (parsed.minPrice() != null && product.price().compareTo(parsed.minPrice()) < 0) {
        return false;
      }
      if (parsed.maxPrice() != null && product.price().compareTo(parsed.maxPrice()) > 0) {
        return false;
      }
    }
    return true;
  }

  private boolean matchesColor(ProductCandidate product, List<String> requestedColors) {
    if (product == null || requestedColors == null || requestedColors.isEmpty()) {
      return true;
    }
    if (intersectsIgnoreCase(product.detectedColors(), requestedColors)) {
      return true;
    }

    String text = safe(product.flattenedText()).toLowerCase(Locale.ROOT);
    for (String rawColor : requestedColors) {
      String color = safe(rawColor).toLowerCase(Locale.ROOT);
      if (color.isBlank()) {
        continue;
      }

      // Exact token match handles values like "mid green" and "green stripe".
      if (Pattern.compile("\\b" + Pattern.quote(color) + "\\b").matcher(text).find()) {
        return true;
      }

      // Fallback for compact/compound labels like "midgreen" or "olivegreen".
      if (Pattern.compile("\\b[a-z]{0,16}" + Pattern.quote(color) + "[a-z]{0,16}\\b")
          .matcher(text)
          .find()) {
        return true;
      }
    }
    return false;
  }

  public boolean matchesProductKeywords(ProductCandidate product, List<String> keywordTokens) {
    if (product == null || keywordTokens == null || keywordTokens.isEmpty()) {
      return true;
    }
    String text = product.flattenedText();
    for (String rawToken : keywordTokens) {
      String token = safe(rawToken).toLowerCase(Locale.ROOT);
      if (token.isBlank() || token.length() < 2) {
        continue;
      }
      if (!containsStemmedWord(text, token)) {
        return false;
      }
    }
    return true;
  }

  public ProductSummaryView toProductSummary(ProductCandidate product) {
    return new ProductSummaryView(
        product.id(),
        product.name(),
        product.sku(),
        product.price(),
        product.currency(),
        product.imageUrl(),
        product.productUrl(),
        product.shortDescription(),
        product.detectedColors(),
        product.detectedSizes());
  }

  private boolean looksLikeProduct(ObjectNode node) {
    String name = firstText(node, "name", "title");
    if (name.isBlank()) {
      return false;
    }
    return !firstText(node, "partNumber", "sku", "uniqueID", "id", "catalogEntryTypeCode").isBlank()
        || extractPrimaryPrice(node) != null;
  }

  private ProductCandidate toProductCandidate(ObjectNode node) {
    String name = firstText(node, "name", "title");
    if (name.isBlank()) {
      return null;
    }

    String id = firstText(node, "uniqueID", "id", "catalogEntryId", "catentryId");
    String sku = firstText(node, "partNumber", "sku", "parentPartNumber");
    String description = firstText(node, "shortDescription", "description");
    String imageUrl =
        firstMatchingTextByKeyContains(node, List.of("thumbnail", "image", "fullimage", "smallimage"), false);
    String productUrl = firstMatchingTextByKeyContains(node, List.of("url", "seo"), true);
    String flattenedText = flattenNode(node);
    BigDecimal price = extractPrimaryPrice(node);
    String currency = firstMatchingTextByKeyContains(node, List.of("currency"), false);
    List<String> detectedColors = mergeUnique(detectColors(flattenedText), extractStructuredColors(node));
    List<String> detectedSizes = mergeUnique(detectSizes(flattenedText), extractStructuredSizes(node));

    return new ProductCandidate(
        safe(id),
        safe(name),
        safe(sku),
        safe(description),
        safe(imageUrl),
        safe(productUrl),
        price,
        safe(currency),
        List.copyOf(detectedColors),
        List.copyOf(detectedSizes),
        flattenedText);
  }

  private boolean matchesSize(ProductCandidate product, List<String> sizes) {
    if (intersectsIgnoreCase(product.detectedSizes(), sizes)) {
      return true;
    }
    String text = product.flattenedText();
    for (String size : sizes) {
      String normalized = safe(size).toLowerCase(Locale.ROOT);
      if (normalized.isBlank()) {
        continue;
      }
      if (normalized.matches("\\d+(?:\\.5)?")) {
        Pattern pattern =
            Pattern.compile("\\bsize\\b[^\\n]{0,24}\\b" + Pattern.quote(normalized) + "\\b");
        if (pattern.matcher(text).find()) {
          return true;
        }
      } else if (Pattern.compile("\\b" + Pattern.quote(normalized) + "\\b").matcher(text).find()) {
        return true;
      }
    }
    return false;
  }

  private boolean intersectsIgnoreCase(List<String> left, List<String> right) {
    if (left == null || right == null || left.isEmpty() || right.isEmpty()) {
      return false;
    }
    Set<String> leftSet = new LinkedHashSet<>();
    for (String value : left) {
      leftSet.add(safe(value).toLowerCase(Locale.ROOT));
    }
    for (String value : right) {
      if (leftSet.contains(safe(value).toLowerCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }

  private boolean containsAnyWord(String text, List<String> words) {
    for (String word : words) {
      if (Pattern.compile("\\b" + Pattern.quote(safe(word).toLowerCase(Locale.ROOT)) + "\\b")
          .matcher(text)
          .find()) {
        return true;
      }
    }
    return false;
  }

  private boolean containsStemmedWord(String text, String stemmedToken) {
    String token = safe(stemmedToken).toLowerCase(Locale.ROOT);
    if (token.isBlank()) {
      return false;
    }
    return Pattern.compile("\\b" + Pattern.quote(token) + "[a-z0-9]*\\b").matcher(text).find();
  }

  private BigDecimal extractPrimaryPrice(JsonNode node) {
    List<BigDecimal> prices = new ArrayList<>();
    collectStructuredPriceValues(node, prices, 0);
    collectPriceValues(node, null, prices, 0);
    BigDecimal best = null;
    for (BigDecimal value : prices) {
      if (value == null || value.compareTo(BigDecimal.ZERO) < 0) {
        continue;
      }
      if (best == null || value.compareTo(best) < 0) {
        best = value;
      }
    }
    return best;
  }

  private void collectStructuredPriceValues(JsonNode node, List<BigDecimal> out, int depth) {
    if (node == null || node.isNull() || depth > 12) {
      return;
    }

    if (node.isArray()) {
      for (JsonNode child : node) {
        collectStructuredPriceValues(child, out, depth + 1);
      }
      return;
    }

    if (!node.isObject()) {
      return;
    }

    if (node.has("value")
        && (node.has("currency")
            || node.has("usage")
            || node.has("description")
            || looksLikePriceKey(safe(node.path("identifier").asText(""))))) {
      BigDecimal parsed = parseDecimalFromText(node.path("value").asText());
      if (parsed != null) {
        out.add(parsed);
      }
    }

    node.fields()
        .forEachRemaining(entry -> collectStructuredPriceValues(entry.getValue(), out, depth + 1));
  }

  private void collectPriceValues(JsonNode node, String key, List<BigDecimal> out, int depth) {
    if (node == null || node.isNull() || depth > 12) {
      return;
    }
    if (node.isNumber()) {
      if (key != null && looksLikePriceKey(key)) {
        out.add(node.decimalValue());
      }
      return;
    }
    if (node.isTextual()) {
      if (key != null && looksLikePriceKey(key)) {
        BigDecimal parsed = parseDecimalFromText(node.asText());
        if (parsed != null) {
          out.add(parsed);
        }
      }
      return;
    }
    if (node.isArray()) {
      for (JsonNode child : node) {
        collectPriceValues(child, key, out, depth + 1);
      }
      return;
    }
    node.fields().forEachRemaining(entry -> collectPriceValues(entry.getValue(), entry.getKey(), out, depth + 1));
  }

  private boolean looksLikePriceKey(String key) {
    String normalized = safe(key).toLowerCase(Locale.ROOT);
    return normalized.contains("price")
        || normalized.contains("amount")
        || normalized.contains("offer")
        || normalized.contains("listprice");
  }

  private BigDecimal parseDecimalFromText(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    String cleaned = text.replaceAll("[^0-9.\\-]", "");
    if (cleaned.isBlank() || ".".equals(cleaned) || "-".equals(cleaned)) {
      return null;
    }
    try {
      return new BigDecimal(cleaned);
    } catch (Exception ignored) {
      return null;
    }
  }

  private String flattenNode(JsonNode node) {
    StringBuilder output = new StringBuilder();
    flatten(node, output, 0);
    return output.toString().toLowerCase(Locale.ROOT);
  }

  private void flatten(JsonNode node, StringBuilder out, int depth) {
    if (node == null || node.isNull() || depth > 14) {
      return;
    }
    if (node.isValueNode()) {
      String text = node.asText("");
      if (!text.isBlank()) {
        if (out.length() > 0) {
          out.append('\n');
        }
        out.append(text);
      }
      return;
    }
    if (node.isArray()) {
      for (JsonNode child : node) {
        flatten(child, out, depth + 1);
      }
      return;
    }
    node.fields()
        .forEachRemaining(
            entry -> {
              if (out.length() > 0) {
                out.append('\n');
              }
              out.append(entry.getKey()).append(' ');
              flatten(entry.getValue(), out, depth + 1);
            });
  }

  private List<String> detectColors(String flattenedText) {
    LinkedHashSet<String> output = new LinkedHashSet<>();
    for (String color : COLOR_WORDS) {
      if (Pattern.compile("\\b" + Pattern.quote(color) + "\\b").matcher(flattenedText).find()) {
        output.add("grey".equals(color) ? "gray" : color);
      }
    }
    return new ArrayList<>(output);
  }

  private List<String> detectSizes(String flattenedText) {
    LinkedHashSet<String> output = new LinkedHashSet<>();
    Map<String, String> alphaMap =
        Map.ofEntries(
            Map.entry("xs", "XS"),
            Map.entry("small", "S"),
            Map.entry("s", "S"),
            Map.entry("medium", "M"),
            Map.entry("m", "M"),
            Map.entry("large", "L"),
            Map.entry("l", "L"),
            Map.entry("xl", "XL"),
            Map.entry("xxl", "XXL"),
            Map.entry("xxxl", "XXXL"));

    for (Map.Entry<String, String> entry : alphaMap.entrySet()) {
      if (Pattern.compile("\\b" + Pattern.quote(entry.getKey()) + "\\b").matcher(flattenedText).find()) {
        output.add(entry.getValue());
      }
    }

    Pattern numericPattern = Pattern.compile("\\bsize\\b[^\\n]{0,24}\\b(\\d{1,2}(?:\\.5)?)\\b");
    var matcher = numericPattern.matcher(flattenedText);
    while (matcher.find()) {
      output.add(matcher.group(1));
    }
    return new ArrayList<>(output);
  }

  private List<String> extractStructuredColors(JsonNode node) {
    List<String> attributeValues =
        extractAttributeValues(node, List.of("colour", "color", "colourgroup", "colorgroup"));
    if (attributeValues.isEmpty()) {
      return List.of();
    }
    String joined = String.join("\n", attributeValues).toLowerCase(Locale.ROOT);
    return detectColors(joined);
  }

  private List<String> extractStructuredSizes(JsonNode node) {
    List<String> attributeValues = extractAttributeValues(node, List.of("size"));
    if (attributeValues.isEmpty()) {
      return List.of();
    }

    LinkedHashSet<String> output = new LinkedHashSet<>();
    for (String raw : attributeValues) {
      String value = safe(raw);
      if (value.isBlank()) {
        continue;
      }
      if (value.matches("\\d{1,2}(?:\\.5)?")) {
        output.add(value);
        continue;
      }

      String normalized = value.toLowerCase(Locale.ROOT);
      if ("xs".equals(normalized) || "extra small".equals(normalized)) {
        output.add("XS");
      } else if ("s".equals(normalized) || "small".equals(normalized)) {
        output.add("S");
      } else if ("m".equals(normalized) || "medium".equals(normalized)) {
        output.add("M");
      } else if ("l".equals(normalized) || "large".equals(normalized)) {
        output.add("L");
      } else if ("xl".equals(normalized) || "extra large".equals(normalized)) {
        output.add("XL");
      } else if ("xxl".equals(normalized) || "2xl".equals(normalized)) {
        output.add("XXL");
      } else if ("xxxl".equals(normalized) || "3xl".equals(normalized)) {
        output.add("XXXL");
      }
    }
    return new ArrayList<>(output);
  }

  private List<String> extractAttributeValues(JsonNode node, List<String> nameFragments) {
    JsonNode attributes = node == null ? null : node.path("attributes");
    if (attributes == null || !attributes.isArray()) {
      return List.of();
    }

    LinkedHashSet<String> output = new LinkedHashSet<>();
    for (JsonNode attribute : attributes) {
      if (attribute == null || !attribute.isObject()) {
        continue;
      }
      String identifier = safe(attribute.path("identifier").asText(""));
      String name = safe(attribute.path("name").asText(""));
      if (!containsAnyFragment(identifier, nameFragments) && !containsAnyFragment(name, nameFragments)) {
        continue;
      }

      JsonNode values = attribute.path("values");
      if (!values.isArray()) {
        continue;
      }
      for (JsonNode valueNode : values) {
        if (valueNode == null || valueNode.isNull()) {
          continue;
        }
        if (valueNode.isValueNode()) {
          String text = safe(valueNode.asText(""));
          if (!text.isBlank()) {
            output.add(text);
          }
          continue;
        }
        String identifierValue = safe(valueNode.path("identifier").asText(""));
        String textValue = safe(valueNode.path("value").asText(""));
        if (!identifierValue.isBlank()) {
          output.add(identifierValue);
        }
        if (!textValue.isBlank()) {
          output.add(textValue);
        }
      }
    }
    return new ArrayList<>(output);
  }

  private boolean containsAnyFragment(String text, List<String> fragments) {
    String normalized = safe(text).toLowerCase(Locale.ROOT);
    if (normalized.isBlank() || fragments == null) {
      return false;
    }
    for (String fragment : fragments) {
      if (normalized.contains(safe(fragment).toLowerCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }

  private List<String> mergeUnique(List<String> first, List<String> second) {
    LinkedHashSet<String> output = new LinkedHashSet<>();
    if (first != null) {
      output.addAll(first);
    }
    if (second != null) {
      output.addAll(second);
    }
    return new ArrayList<>(output);
  }

  private String firstText(JsonNode node, String... keys) {
    if (node == null || !node.isObject() || keys == null) {
      return "";
    }
    for (String key : keys) {
      JsonNode value = node.get(key);
      if (value == null || value.isNull()) {
        continue;
      }
      if (value.isValueNode()) {
        String text = value.asText("");
        if (!text.isBlank()) {
          return text.trim();
        }
      }
    }
    return "";
  }

  private String firstMatchingTextByKeyContains(
      JsonNode root, List<String> fragments, boolean preferUrlLikeValue) {
    if (root == null || root.isNull()) {
      return "";
    }
    Deque<JsonNode> nodes = new ArrayDeque<>();
    Deque<String> keys = new ArrayDeque<>();
    nodes.push(root);
    keys.push("");
    while (!nodes.isEmpty()) {
      JsonNode node = nodes.pop();
      String key = keys.pop();
      if (node == null || node.isNull()) {
        continue;
      }
      if (node.isValueNode()) {
        String text = node.asText("");
        if (!text.isBlank() && keyMatches(key, fragments)) {
          if (!preferUrlLikeValue || text.contains("http") || text.contains("/")) {
            return text.trim();
          }
        }
        continue;
      }
      if (node.isArray()) {
        for (JsonNode child : node) {
          nodes.push(child);
          keys.push(key);
        }
        continue;
      }
      node.fields().forEachRemaining(entry -> {
        nodes.push(entry.getValue());
        keys.push(entry.getKey());
      });
    }
    return "";
  }

  private boolean keyMatches(String key, List<String> fragments) {
    String normalized = safe(key).toLowerCase(Locale.ROOT);
    for (String fragment : fragments) {
      if (normalized.contains(fragment.toLowerCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }

  private String safe(String value) {
    return value == null ? "" : value.trim();
  }

  public record CategoryCandidate(String id, String name) {}

  public record ProductCandidate(
      String id,
      String name,
      String sku,
      String shortDescription,
      String imageUrl,
      String productUrl,
      BigDecimal price,
      String currency,
      List<String> detectedColors,
      List<String> detectedSizes,
      String flattenedText) {
    public String uniqueKey() {
      String primary = !id.isBlank() ? id : (!sku.isBlank() ? sku : name);
      return primary + "|" + name;
    }
  }
}
