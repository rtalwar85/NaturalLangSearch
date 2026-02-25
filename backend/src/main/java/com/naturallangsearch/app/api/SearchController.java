package com.naturallangsearch.app.api;

import com.naturallangsearch.app.model.SearchRequest;
import com.naturallangsearch.app.service.CommerceSearchService;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@CrossOrigin(origins = "*")
@RequestMapping("/api")
public class SearchController {
  private final CommerceSearchService commerceSearchService;

  public SearchController(CommerceSearchService commerceSearchService) {
    this.commerceSearchService = commerceSearchService;
  }

  @GetMapping("/health")
  public ResponseEntity<Map<String, Object>> health() {
    return ResponseEntity.ok(Map.of("status", "ok", "service", "NaturalLangSearch"));
  }

  @PostMapping("/search")
  public ResponseEntity<?> search(@RequestBody(required = false) SearchRequest request) {
    try {
      SearchRequest payload = request == null ? new SearchRequest("", null, null, null, null) : request;
      return ResponseEntity.ok(
          commerceSearchService.search(
              payload.query(),
              payload.pageSize(),
              payload.storeId(),
              payload.serverName(),
              payload.fastMode()));
    } catch (IllegalArgumentException ex) {
      return ResponseEntity.badRequest().body(Map.of("error", safeMessage(ex.getMessage())));
    } catch (Exception ex) {
      return ResponseEntity.status(500).body(Map.of("error", safeMessage(ex.getMessage())));
    }
  }

  private String safeMessage(String value) {
    return value == null || value.trim().isEmpty() ? "Request failed." : value.trim();
  }
}
