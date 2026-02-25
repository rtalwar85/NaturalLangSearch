package com.naturallangsearch.app.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.naturallangsearch.app.config.CommerceApiProperties;
import com.naturallangsearch.app.model.CategoryMatchView;
import com.naturallangsearch.app.model.ParsedQueryView;
import com.naturallangsearch.app.model.ProductSummaryView;
import com.naturallangsearch.app.model.SearchResponse;
import com.naturallangsearch.app.service.CommerceDataExtractor.CategoryCandidate;
import com.naturallangsearch.app.service.CommerceDataExtractor.ProductCandidate;
import com.naturallangsearch.app.service.NaturalLanguageParser.ParsedCriteria;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.stereotype.Service;

@Service
public class CommerceSearchService {
  private static final int MAX_CATEGORY_FETCH_ATTEMPTS = 8;
  private static final int FAST_MAX_CATEGORY_FETCH_ATTEMPTS = 3;
  private static final int MAX_CATEGORY_RESULT_PAGES = 10;
  private static final int FAST_MAX_CATEGORY_RESULT_PAGES = 3;
  private static final int CATEGORY_RESULT_PAGE_SIZE = 100;
  private static final int MIN_CATEGORY_RESULT_PAGE_SIZE = 24;
  private static final int MAX_CROSS_CATEGORY_FETCH_ATTEMPTS = 200;
  private static final int FAST_MAX_CROSS_CATEGORY_FETCH_ATTEMPTS = 48;
  private static final int MAX_CROSS_CATEGORY_RESULTS = 120;
  private static final int CROSS_CATEGORY_PAGE_SIZE_PER_REQUEST = 100;
  private static final int FAST_CROSS_CATEGORY_PAGE_SIZE_PER_REQUEST = 24;
  private static final int CROSS_CATEGORY_FETCH_CONCURRENCY = 6;

  private final CommerceApiClient commerceApiClient;
  private final CommerceApiProperties commerceApiProperties;
  private final NaturalLanguageParser naturalLanguageParser;
  private final CommerceDataExtractor commerceDataExtractor;

  public CommerceSearchService(
      CommerceApiClient commerceApiClient,
      CommerceApiProperties commerceApiProperties,
      NaturalLanguageParser naturalLanguageParser,
      CommerceDataExtractor commerceDataExtractor) {
    this.commerceApiClient = commerceApiClient;
    this.commerceApiProperties = commerceApiProperties;
    this.naturalLanguageParser = naturalLanguageParser;
    this.commerceDataExtractor = commerceDataExtractor;
  }

  public SearchResponse search(String query, Integer requestedPageSize) {
    return search(query, requestedPageSize, null, null, null);
  }

  public SearchResponse search(String query, Integer requestedPageSize, String storeIdOverride) {
    return search(query, requestedPageSize, storeIdOverride, null, null);
  }

  public SearchResponse search(
      String query, Integer requestedPageSize, String storeIdOverride, String serverNameOverride) {
    return search(query, requestedPageSize, storeIdOverride, serverNameOverride, null);
  }

  public SearchResponse search(
      String query,
      Integer requestedPageSize,
      String storeIdOverride,
      String serverNameOverride,
      Boolean fastModeOverride) {
    long startedAtNanos = System.nanoTime();
    String normalizedQuery = query == null ? "" : query.trim();
    if (normalizedQuery.isEmpty()) {
      throw new IllegalArgumentException("Query is required.");
    }

    boolean fastMode = Boolean.TRUE.equals(fastModeOverride);
    int pageSize = normalizePageSize(requestedPageSize);
    String activeStoreId = normalizeStoreId(storeIdOverride);
    String activeBaseUrl = commerceApiClient.resolveEffectiveBaseUrl(serverNameOverride);
    ParsedCriteria parsed = naturalLanguageParser.parse(normalizedQuery);
    List<String> notes = new ArrayList<>();
    if (fastMode) {
      notes.add("Fast mode enabled: returns quicker results using reduced scan depth.");
    }

    JsonNode categoryResponse = commerceApiClient.fetchTopCategories(activeBaseUrl, activeStoreId);
    List<CategoryCandidate> categories = commerceDataExtractor.extractCategories(categoryResponse);
    if (categories.isEmpty()) {
      throw new IllegalStateException("No categories found in categoryview response.");
    }

    List<ResolvedCategory> rankedCategories = rankCategories(parsed, categories);
    if (rankedCategories.isEmpty()) {
      if (!hasAnyFilter(parsed)) {
        notes.add(
            "No category matched the query text. Add a category (for example dresses, shoes, shirts) or use a color/size/price filter.");
        notes.add("Store ID: " + activeStoreId);
        notes.add("Server/Base URL: " + activeBaseUrl);
        notes.add("Search time: " + elapsedMs(startedAtNanos) + " ms");
        return new SearchResponse(
            normalizedQuery, toParsedQueryView(parsed), null, 0, 0, List.of(), List.copyOf(notes));
      }

      CrossCategorySearchResult crossCategory =
          searchAcrossCategories(
              categories,
              parsed,
              sanitizeKeywordTokens(parsed.categoryTokens()),
              activeBaseUrl,
              activeStoreId,
              pageSize,
              fastMode);
      if (hasAnyFilter(parsed)) {
        notes.add("Applied filters: " + buildFilterSummary(parsed));
      }
      if (!crossCategory.keywordTokens().isEmpty()) {
        notes.add("Applied product keyword terms: " + String.join(", ", crossCategory.keywordTokens()));
      }
      notes.addAll(crossCategory.notes());
      notes.add("Store ID: " + activeStoreId);
      notes.add("Server/Base URL: " + activeBaseUrl);
      notes.add("Requested page size: " + pageSize);
      notes.add("Search time: " + elapsedMs(startedAtNanos) + " ms");
      List<ProductSummaryView> products =
          crossCategory.products().stream().map(commerceDataExtractor::toProductSummary).toList();
      return new SearchResponse(
          normalizedQuery,
          toParsedQueryView(parsed),
          new CategoryMatchView("*", "All Categories (fallback)", 0.0d),
          crossCategory.totalFetched(),
          crossCategory.totalMatched(),
          products,
          List.copyOf(notes));
    }

    ResolvedCategory primaryCategory = rankedCategories.get(0);
    CategorySearchAttempt bestAttempt =
        fetchProductsForBestMatchingCategory(rankedCategories, activeBaseUrl, activeStoreId, pageSize, fastMode);

    ResolvedCategory category = bestAttempt.category() != null ? bestAttempt.category() : primaryCategory;
    List<String> productKeywordTokens = deriveProductKeywordTokens(parsed, category);
    CategoryProductSearchResult categoryProducts =
        fetchCategoryProductsWithPaging(
            category, parsed, productKeywordTokens, activeBaseUrl, activeStoreId, pageSize, fastMode);

    List<ProductCandidate> fetchedProducts = categoryProducts.matchedSourceProducts();
    List<ProductCandidate> filteredProducts = categoryProducts.matchedProducts();
    List<ProductSummaryView> products =
        filteredProducts.stream().map(commerceDataExtractor::toProductSummary).toList();

    if (!parsed.colors().isEmpty()
        || !parsed.sizes().isEmpty()
        || parsed.minPrice() != null
        || parsed.maxPrice() != null) {
      notes.add("Applied filters: " + buildFilterSummary(parsed));
    }
    if (filteredProducts.isEmpty() && !fetchedProducts.isEmpty()) {
      notes.add("Category resolved but no products matched the color/size/price filters.");
    }
    if (!productKeywordTokens.isEmpty()) {
      notes.add("Applied product keyword terms: " + String.join(", ", productKeywordTokens));
    }
    if (bestAttempt.category() != null && !bestAttempt.category().id().equals(primaryCategory.id())) {
      notes.add(
          "Primary category '"
              + primaryCategory.name()
              + "' had no direct products. Fallback used '"
              + bestAttempt.category().name()
              + "'.");
    }
    if (bestAttempt.attempted() > 1) {
      notes.add("Category fetch attempts: " + bestAttempt.attempted());
    }
    if (categoryProducts.pagesFetched() > 1) {
      notes.add("Category result pages fetched: " + categoryProducts.pagesFetched());
    }
    if (fastMode && categoryProducts.incompleteDueToFastMode()) {
      notes.add("Fast mode stopped category paging early. Increase page size or disable Fast mode for deeper search.");
    }
    notes.add("Resolved category: " + category.name() + " (" + category.id() + ")");
    notes.add("Store ID: " + activeStoreId);
    notes.add("Server/Base URL: " + activeBaseUrl);
    notes.add("Requested page size: " + pageSize);
    notes.add("Search time: " + elapsedMs(startedAtNanos) + " ms");

    return new SearchResponse(
        normalizedQuery,
        toParsedQueryView(parsed),
        new CategoryMatchView(category.id(), category.name(), round(category.score())),
        categoryProducts.totalFetched(),
        filteredProducts.size(),
        products,
        List.copyOf(notes));
  }

  private int normalizePageSize(Integer requestedPageSize) {
    int fallback = Math.max(1, commerceApiProperties.getDefaultPageSize());
    if (requestedPageSize == null) {
      return fallback;
    }
    return Math.max(1, Math.min(500, requestedPageSize));
  }

  private String normalizeStoreId(String storeIdOverride) {
    String candidate = safe(storeIdOverride);
    if (!candidate.isEmpty()) {
      return candidate;
    }
    return safe(commerceApiProperties.getStoreId());
  }

  private ParsedQueryView toParsedQueryView(ParsedCriteria parsed) {
    return new ParsedQueryView(
        parsed.originalQuery(), parsed.colors(), parsed.sizes(), parsed.minPrice(), parsed.maxPrice());
  }

  private String buildFilterSummary(ParsedCriteria parsed) {
    List<String> parts = new ArrayList<>();
    if (!parsed.colors().isEmpty()) {
      parts.add("color=" + String.join(",", parsed.colors()));
    }
    if (!parsed.sizes().isEmpty()) {
      parts.add("size=" + String.join(",", parsed.sizes()));
    }
    if (parsed.minPrice() != null) {
      parts.add("minPrice=" + parsed.minPrice().stripTrailingZeros().toPlainString());
    }
    if (parsed.maxPrice() != null) {
      parts.add("maxPrice=" + parsed.maxPrice().stripTrailingZeros().toPlainString());
    }
    return String.join("; ", parts);
  }

  private boolean hasAnyFilter(ParsedCriteria parsed) {
    return parsed != null
        && (!parsed.colors().isEmpty()
            || !parsed.sizes().isEmpty()
            || parsed.minPrice() != null
            || parsed.maxPrice() != null);
  }

  private List<ResolvedCategory> rankCategories(ParsedCriteria parsed, List<CategoryCandidate> categories) {
    List<String> queryTokens = parsed.categoryTokens();
    if (queryTokens.isEmpty()) {
      return List.of();
    }

    List<ResolvedCategory> ranked = new ArrayList<>();
    for (CategoryCandidate candidate : categories) {
      double score = scoreCategory(candidate, parsed, queryTokens);
      if (score < 12.0d) {
        continue;
      }
      ranked.add(new ResolvedCategory(candidate.id(), candidate.name(), score));
    }
    ranked.sort((left, right) -> Double.compare(right.score(), left.score()));
    return List.copyOf(ranked);
  }

  private CategorySearchAttempt fetchProductsForBestMatchingCategory(
      List<ResolvedCategory> rankedCategories,
      String activeBaseUrl,
      String activeStoreId,
      int pageSize,
      boolean fastMode) {
    int attempts = 0;
    CategorySearchAttempt firstAttempt = null;
    int maxAttempts = fastMode ? FAST_MAX_CATEGORY_FETCH_ATTEMPTS : MAX_CATEGORY_FETCH_ATTEMPTS;

    for (ResolvedCategory candidate : rankedCategories) {
      if (attempts >= maxAttempts) {
        break;
      }
      attempts += 1;

      JsonNode productResponse =
          commerceApiClient.fetchProductsByCategory(
              activeBaseUrl, activeStoreId, candidate.id(), Math.max(1, Math.min(pageSize, CATEGORY_RESULT_PAGE_SIZE)), 1);
      List<ProductCandidate> products = commerceDataExtractor.extractProducts(productResponse);
      CategorySearchAttempt attempt = new CategorySearchAttempt(candidate, products, attempts);
      if (firstAttempt == null) {
        firstAttempt = attempt;
      }
      if (!products.isEmpty()) {
        return attempt;
      }
    }

    if (firstAttempt != null) {
      return new CategorySearchAttempt(firstAttempt.category(), firstAttempt.products(), attempts);
    }
    return new CategorySearchAttempt(null, List.of(), attempts);
  }

  private CrossCategorySearchResult searchAcrossCategories(
      List<CategoryCandidate> categories,
      ParsedCriteria parsed,
      List<String> productKeywordTokens,
      String activeBaseUrl,
      String activeStoreId,
      int pageSize,
      boolean fastMode) {
    int attempts = 0;
    int fetchedTotal = 0;
    int categoriesWithProducts = 0;
    int categoriesWithMatches = 0;
    int failures = 0;
    int perCategoryPageSize = resolveCrossCategoryPageSize(pageSize, fastMode);
    int maxReturnedResults = Math.max(1, Math.min(MAX_CROSS_CATEGORY_RESULTS, pageSize));
    int maxAttempts = resolveCrossCategoryAttemptCap(categories, fastMode);

    List<CategoryCandidate> scanCategories = new ArrayList<>();
    Set<String> seenCategoryIds = new LinkedHashSet<>();
    for (CategoryCandidate category : categories) {
      if (scanCategories.size() >= maxAttempts) {
        break;
      }
      if (category == null) {
        continue;
      }
      String categoryId = safe(category.id());
      if (categoryId.isEmpty() || !seenCategoryIds.add(categoryId)) {
        continue;
      }
      scanCategories.add(category);
    }

    Map<String, ProductCandidate> matchedByKey = new LinkedHashMap<>();
    if (!scanCategories.isEmpty()) {
      int concurrency = Math.max(1, Math.min(CROSS_CATEGORY_FETCH_CONCURRENCY, scanCategories.size()));
      ExecutorService executor = Executors.newFixedThreadPool(concurrency);
      ExecutorCompletionService<CrossCategoryCategoryResult> completion =
          new ExecutorCompletionService<>(executor);
      int submitted = 0;
      int completed = 0;

      try {
        while (submitted < concurrency && submitted < scanCategories.size()) {
          CategoryCandidate category = scanCategories.get(submitted);
          completion.submit(
              () ->
                  fetchCrossCategoryCategoryPage(
                      category,
                      parsed,
                      productKeywordTokens,
                      activeBaseUrl,
                      activeStoreId,
                      perCategoryPageSize));
          submitted += 1;
          attempts += 1;
        }

        while (completed < submitted) {
          Future<CrossCategoryCategoryResult> future = completion.take();
          completed += 1;

          CrossCategoryCategoryResult categoryResult;
          try {
            categoryResult = future.get();
          } catch (ExecutionException executionException) {
            categoryResult = CrossCategoryCategoryResult.failure();
          }

          if (categoryResult.failed()) {
            failures += 1;
          } else if (categoryResult.fetchedCount() > 0) {
            categoriesWithProducts += 1;
            fetchedTotal += categoryResult.fetchedCount();

            int matchedBefore = matchedByKey.size();
            for (ProductCandidate product : categoryResult.matchedProducts()) {
              matchedByKey.putIfAbsent(product.uniqueKey(), product);
              if (matchedByKey.size() >= maxReturnedResults) {
                break;
              }
            }
            if (matchedByKey.size() > matchedBefore) {
              categoriesWithMatches += 1;
            }
          }

          if (submitted < scanCategories.size() && matchedByKey.size() < maxReturnedResults) {
            CategoryCandidate nextCategory = scanCategories.get(submitted);
            completion.submit(
                () ->
                    fetchCrossCategoryCategoryPage(
                        nextCategory,
                        parsed,
                        productKeywordTokens,
                        activeBaseUrl,
                        activeStoreId,
                        perCategoryPageSize));
            submitted += 1;
            attempts += 1;
          }
        }
      } catch (InterruptedException interruptedException) {
        Thread.currentThread().interrupt();
        failures += (submitted - completed);
      } finally {
        executor.shutdownNow();
      }
    }

    List<ProductCandidate> matchedProducts = new ArrayList<>(matchedByKey.values());
    int totalMatched = matchedProducts.size();

    List<String> resultNotes = new ArrayList<>();
    resultNotes.add("No category detected. Searched across categories using the provided filters.");
    resultNotes.add(
        "Cross-category attempts: "
            + attempts
            + " (cap "
            + maxAttempts
            + ", pageSize/category "
            + perCategoryPageSize
            + ")");
    if (categoriesWithProducts > 0) {
      resultNotes.add("Categories with direct products: " + categoriesWithProducts);
    }
    if (categoriesWithMatches > 0) {
      resultNotes.add("Matches found in " + categoriesWithMatches + " categories.");
    } else {
      resultNotes.add("No products matched the filters in the inspected categories.");
    }
    if (failures > 0) {
      resultNotes.add("Skipped " + failures + " categories due to fetch errors.");
    }
    if (attempts >= maxAttempts && totalMatched < maxReturnedResults) {
      resultNotes.add(
          fastMode
              ? "Fast mode stopped at a reduced attempt cap. Disable Fast mode or add a category to search deeper."
              : "Cross-category search stopped at the attempt cap. Add a category to narrow the search.");
    }

    return new CrossCategorySearchResult(
        fetchedTotal, totalMatched, matchedProducts, List.copyOf(resultNotes), List.copyOf(productKeywordTokens));
  }

  private List<String> deriveProductKeywordTokens(ParsedCriteria parsed, ResolvedCategory category) {
    List<String> baseTokens = sanitizeKeywordTokens(parsed == null ? List.of() : parsed.categoryTokens());
    if (baseTokens.isEmpty() || category == null) {
      return baseTokens;
    }
    Set<String> categoryStems = new LinkedHashSet<>(tokenizeAndStem(category.name()));
    List<String> output = new ArrayList<>();
    for (String token : baseTokens) {
      if (!categoryStems.contains(token)) {
        output.add(token);
      }
    }
    return List.copyOf(output);
  }

  private List<String> sanitizeKeywordTokens(List<String> rawTokens) {
    if (rawTokens == null || rawTokens.isEmpty()) {
      return List.of();
    }
    LinkedHashSet<String> output = new LinkedHashSet<>();
    for (String rawToken : rawTokens) {
      String token = safe(rawToken).toLowerCase(Locale.ROOT);
      if (token.isBlank() || token.length() < 3) {
        continue;
      }
      output.add(token);
    }
    return List.copyOf(output);
  }

  private CategoryProductSearchResult fetchCategoryProductsWithPaging(
      ResolvedCategory category,
      ParsedCriteria parsed,
      List<String> productKeywordTokens,
      String activeBaseUrl,
      String activeStoreId,
      int requestedResults,
      boolean fastMode) {
    if (category == null) {
      return new CategoryProductSearchResult(0, 0, List.of(), List.of(), false);
    }

    int pageSize =
        Math.max(
            1,
            Math.min(CATEGORY_RESULT_PAGE_SIZE, Math.max(requestedResults, MIN_CATEGORY_RESULT_PAGE_SIZE)));
    int pagesFetched = 0;
    int totalFetched = 0;
    int pageNumber = 1;
    int maxPages = fastMode ? FAST_MAX_CATEGORY_RESULT_PAGES : MAX_CATEGORY_RESULT_PAGES;
    boolean complete = false;
    int reportedTotal = -1;

    LinkedHashSet<String> seenFetchedKeys = new LinkedHashSet<>();
    LinkedHashSet<String> seenMatchedKeys = new LinkedHashSet<>();
    List<ProductCandidate> fetchedSourceProducts = new ArrayList<>();
    List<ProductCandidate> matchedProducts = new ArrayList<>();

    while (pagesFetched < maxPages && !complete && matchedProducts.size() < requestedResults) {
      JsonNode productResponse =
          commerceApiClient.fetchProductsByCategory(
              activeBaseUrl, activeStoreId, category.id(), pageSize, pageNumber);
      pagesFetched += 1;

      List<ProductCandidate> pageProducts = commerceDataExtractor.extractProducts(productResponse);
      totalFetched += pageProducts.size();
      reportedTotal = readInt(productResponse, "recordSetTotal", reportedTotal);

      for (ProductCandidate product : pageProducts) {
        if (seenFetchedKeys.add(product.uniqueKey())) {
          fetchedSourceProducts.add(product);
        }
        if (!commerceDataExtractor.matches(product, parsed)) {
          continue;
        }
        if (!commerceDataExtractor.matchesProductKeywords(product, productKeywordTokens)) {
          continue;
        }
        if (seenMatchedKeys.add(product.uniqueKey())) {
          matchedProducts.add(product);
          if (matchedProducts.size() >= requestedResults) {
            break;
          }
        }
      }

      complete = isRecordSetComplete(productResponse);
      if (pageProducts.isEmpty()) {
        break;
      }

      int start = readInt(productResponse, "recordSetStartNumber", -1);
      int count = readInt(productResponse, "recordSetCount", pageProducts.size());
      if (reportedTotal >= 0 && start >= 0 && count >= 0 && start + count >= reportedTotal) {
        complete = true;
      }
      pageNumber += 1;
    }

    boolean incompleteDueToFastMode =
        fastMode && !complete && pagesFetched >= maxPages && matchedProducts.size() < requestedResults;
    return new CategoryProductSearchResult(
        totalFetched,
        pagesFetched,
        List.copyOf(fetchedSourceProducts),
        List.copyOf(matchedProducts),
        incompleteDueToFastMode);
  }

  private boolean isRecordSetComplete(JsonNode node) {
    String value = safe(node == null ? "" : node.path("recordSetComplete").asText(""));
    return "true".equalsIgnoreCase(value);
  }

  private int readInt(JsonNode node, String key, int fallback) {
    if (node == null || key == null || key.isBlank()) {
      return fallback;
    }
    JsonNode value = node.path(key);
    if (value.isMissingNode() || value.isNull()) {
      return fallback;
    }
    if (value.isInt() || value.isLong() || value.isNumber()) {
      return value.asInt(fallback);
    }
    try {
      return Integer.parseInt(value.asText().trim());
    } catch (Exception ignored) {
      return fallback;
    }
  }

  private int resolveCrossCategoryAttemptCap(List<CategoryCandidate> categories, boolean fastMode) {
    int available = categories == null ? 0 : categories.size();
    if (available <= 0) {
      return 0;
    }
    int cap = fastMode ? FAST_MAX_CROSS_CATEGORY_FETCH_ATTEMPTS : MAX_CROSS_CATEGORY_FETCH_ATTEMPTS;
    return Math.min(cap, available);
  }

  private int resolveCrossCategoryPageSize(int requestedPageSize, boolean fastMode) {
    int preferred = Math.max(24, requestedPageSize);
    int maxPerRequest =
        fastMode ? FAST_CROSS_CATEGORY_PAGE_SIZE_PER_REQUEST : CROSS_CATEGORY_PAGE_SIZE_PER_REQUEST;
    return Math.max(1, Math.min(maxPerRequest, preferred));
  }

  private CrossCategoryCategoryResult fetchCrossCategoryCategoryPage(
      CategoryCandidate category,
      ParsedCriteria parsed,
      List<String> productKeywordTokens,
      String activeBaseUrl,
      String activeStoreId,
      int perCategoryPageSize) {
    if (category == null) {
      return CrossCategoryCategoryResult.failure();
    }
    String categoryId = safe(category.id());
    if (categoryId.isEmpty()) {
      return CrossCategoryCategoryResult.failure();
    }

    try {
      JsonNode productResponse =
          commerceApiClient.fetchProductsByCategory(
              activeBaseUrl, activeStoreId, categoryId, perCategoryPageSize, 1);
      List<ProductCandidate> products = commerceDataExtractor.extractProducts(productResponse);
      if (products.isEmpty()) {
        return new CrossCategoryCategoryResult(0, List.of(), false);
      }

      List<ProductCandidate> matchedProducts = new ArrayList<>();
      for (ProductCandidate product : products) {
        if (!commerceDataExtractor.matches(product, parsed)) {
          continue;
        }
        if (!commerceDataExtractor.matchesProductKeywords(product, productKeywordTokens)) {
          continue;
        }
        matchedProducts.add(product);
      }

      return new CrossCategoryCategoryResult(products.size(), List.copyOf(matchedProducts), false);
    } catch (Exception ignored) {
      return CrossCategoryCategoryResult.failure();
    }
  }

  private double scoreCategory(CategoryCandidate category, ParsedCriteria parsed, List<String> queryTokens) {
    String categoryName = safe(category.name()).toLowerCase(Locale.ROOT);
    if (categoryName.isBlank()) {
      return 0;
    }

    List<String> categoryTokens = tokenizeAndStem(categoryName);
    if (categoryTokens.isEmpty()) {
      return 0;
    }

    double score = 0;
    if (parsed.normalizedQuery().contains(categoryName) && categoryName.length() >= 3) {
      score += 100 + categoryName.length();
    }

    int overlap = 0;
    for (String queryToken : queryTokens) {
      if (categoryTokens.contains(queryToken)) {
        overlap += 1;
      }
      if (queryToken.length() > 2 && categoryName.contains(queryToken)) {
        score += 4.0;
      }
    }

    if (overlap > 0) {
      score += overlap * 25.0;
      score += ((double) overlap / (double) categoryTokens.size()) * 20.0;
    }

    return score;
  }

  private List<String> tokenizeAndStem(String text) {
    if (text == null || text.isBlank()) {
      return List.of();
    }
    String[] rawTokens = text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
    List<String> tokens = new ArrayList<>();
    for (String raw : rawTokens) {
      if (raw.isBlank()) {
        continue;
      }
      tokens.add(stem(raw));
    }
    return tokens;
  }

  private String stem(String token) {
    String normalized = safe(token).toLowerCase(Locale.ROOT);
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

  private double round(double value) {
    return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
  }

  private long elapsedMs(long startedAtNanos) {
    long elapsedNanos = System.nanoTime() - startedAtNanos;
    return Math.max(0L, elapsedNanos / 1_000_000L);
  }

  private String safe(String value) {
    return value == null ? "" : value.trim();
  }

  private record ResolvedCategory(String id, String name, double score) {}

  private record CategorySearchAttempt(
      ResolvedCategory category, List<ProductCandidate> products, int attempted) {}

  private record CategoryProductSearchResult(
      int totalFetched,
      int pagesFetched,
      List<ProductCandidate> matchedSourceProducts,
      List<ProductCandidate> matchedProducts,
      boolean incompleteDueToFastMode) {}

  private record CrossCategorySearchResult(
      int totalFetched,
      int totalMatched,
      List<ProductCandidate> products,
      List<String> notes,
      List<String> keywordTokens) {}

  private record CrossCategoryCategoryResult(
      int fetchedCount, List<ProductCandidate> matchedProducts, boolean failed) {
    static CrossCategoryCategoryResult failure() {
      return new CrossCategoryCategoryResult(0, List.of(), true);
    }
  }
}
