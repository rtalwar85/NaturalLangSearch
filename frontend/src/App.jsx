import { startTransition, useEffect, useState } from "react";

const API_BASE = (import.meta.env.VITE_API_BASE_URL || "").replace(/\/$/, "");
const SEARCH_URL = `${API_BASE}/api/search`;
const DEFAULT_IMAGE_HOSTS = {
  test: "https://tstaur.peteralexander.com.au",
  prod: "https://www.peteralexander.com.au",
};
const STORE_IMAGE_HOSTS = {
  "90101": {
    test: "https://dotti.jgl-test.com.au",
    prod: "https://dotti.jgl.com.au",
  },
};

const SAMPLE_QUERIES = [
  "red dresses under 120",
  "black sneakers size 10 under 200",
  "blue shirts medium between 40 and 90",
  "women jackets navy xl above 150",
];

const INITIAL_VISIBLE_PRODUCTS = 6;
const REVEAL_BATCH_SIZE = 6;
const REVEAL_DELAY_MS = 120;

function formatPrice(price, currency) {
  if (price == null || Number.isNaN(Number(price))) return "Price unavailable";
  const code = (currency || "").trim().toUpperCase();
  try {
    if (code && code.length <= 4) {
      return new Intl.NumberFormat(undefined, {
        style: "currency",
        currency: code,
        maximumFractionDigits: 2,
      }).format(Number(price));
    }
  } catch {
    // fallback below
  }
  return `$${Number(price).toFixed(2)}`;
}

function resolveImageHosts(storeId) {
  const normalizedStoreId = String(storeId || "").trim();
  return STORE_IMAGE_HOSTS[normalizedStoreId] || DEFAULT_IMAGE_HOSTS;
}

function resolveImageBaseUrl(serverName, storeId) {
  const hosts = resolveImageHosts(storeId);
  const value = String(serverName || "").trim().toLowerCase();
  if (!value) return hosts.test;
  if (value.includes("prd") || value.includes("prod")) return hosts.prod;
  if (value.includes("tst") || value.includes("test") || value.includes("dev") || value.includes("development")) {
    return hosts.test;
  }
  return hosts.prod;
}

function normalizeCatalogImagePath(path, imageBaseUrl) {
  const raw = String(path || "").trim();
  if (!raw) return "";

  let normalized = raw.replaceAll("\\", "/");
  if (!normalized.startsWith("/")) {
    normalized = `/${normalized}`;
  }

  const lower = normalized.toLowerCase();
  const auroraIndex = lower.indexOf("/aurora/");
  if (lower.includes("/wcsstore/") && auroraIndex > 0) {
    const brandPrefixSlashIndex = normalized.lastIndexOf("/", auroraIndex - 1);
    if (brandPrefixSlashIndex >= 0) {
      normalized = normalized.slice(brandPrefixSlashIndex);
    }
  }

  if (/^\/[A-Za-z0-9]+\/aurora\//.test(normalized)) {
    return normalized;
  }

  if (normalized.startsWith("/aurora/")) {
    if (String(imageBaseUrl || "").toLowerCase().includes("peteralexander")) {
      return `/PJ${normalized}`;
    }
    return normalized;
  }

  if (normalized.startsWith("/images/")) {
    if (String(imageBaseUrl || "").toLowerCase().includes("peteralexander")) {
      return `/PJ/aurora${normalized}`;
    }
    return normalized;
  }

  return normalized;
}

function appendResizeParamIfNeeded(url) {
  const value = String(url || "").trim();
  if (!value) return "";
  if (!/\/images\/products\//i.test(value)) return value;
  if (/[\?&]i10c=/i.test(value)) return value;
  return `${value}${value.includes("?") ? "&" : "?"}i10c=img.resize(width:480)`;
}

function resolveImageUrl(rawUrl, serverName, storeId) {
  const value = String(rawUrl || "").trim();
  if (!value) return "";
  if (/^https?:\/\//i.test(value)) return appendResizeParamIfNeeded(value);
  if (value.startsWith("//")) return appendResizeParamIfNeeded(`https:${value}`);
  const base = resolveImageBaseUrl(serverName, storeId);
  const path = normalizeCatalogImagePath(value, base);
  return appendResizeParamIfNeeded(`${base}${path}`);
}

function Chip({ label, value }) {
  if (!value || (Array.isArray(value) && value.length === 0)) return null;
  return (
    <div className="chip">
      <span className="chip-label">{label}</span>
      <span className="chip-value">{Array.isArray(value) ? value.join(", ") : value}</span>
    </div>
  );
}

export default function App() {
  const [query, setQuery] = useState("red dresses under 120");
  const [pageSize, setPageSize] = useState(24);
  const [storeId, setStoreId] = useState("90101");
  const [serverName, setServerName] = useState("jgtstaurwcs.development.justgroup.internal:3737");
  const [fastMode, setFastMode] = useState(true);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [result, setResult] = useState(null);
  const [visibleCount, setVisibleCount] = useState(0);

  const allProducts = Array.isArray(result?.products) ? result.products : [];
  const visibleProducts = allProducts.slice(0, Math.min(visibleCount, allProducts.length));

  useEffect(() => {
    setVisibleCount(Math.min(INITIAL_VISIBLE_PRODUCTS, allProducts.length));
  }, [allProducts]);

  useEffect(() => {
    if (allProducts.length <= INITIAL_VISIBLE_PRODUCTS) return undefined;
    if (visibleCount >= allProducts.length) return undefined;

    const timeoutId = window.setTimeout(() => {
      startTransition(() => {
        setVisibleCount((current) => Math.min(current + REVEAL_BATCH_SIZE, allProducts.length));
      });
    }, REVEAL_DELAY_MS);

    return () => window.clearTimeout(timeoutId);
  }, [allProducts.length, visibleCount]);

  async function runSearch(nextQuery = query) {
    const trimmed = nextQuery.trim();
    if (!trimmed) {
      setError("Enter a query first.");
      return;
    }

    setLoading(true);
    setError("");

    try {
      const response = await fetch(SEARCH_URL, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          query: trimmed,
          pageSize: Number(pageSize) || 100,
          storeId: storeId.trim() || undefined,
          serverName: serverName.trim() || undefined,
          fastMode,
        }),
      });
      const payload = await response.json();
      if (!response.ok) {
        throw new Error(payload?.error || "Search request failed.");
      }
      startTransition(() => {
        setResult(payload);
      });
    } catch (requestError) {
      setResult(null);
      setError(requestError?.message || "Search request failed.");
    } finally {
      setLoading(false);
    }
  }

  return (
    <main className="app-shell">
      <section className="hero-card">
        <div className="hero-text">
          <p className="eyebrow">Commerce Natural Language Search</p>
          <h1>NaturalLangSearch</h1>
          <p className="subcopy">
            Resolves category names from <code>categoryview</code>, fetches products from{" "}
            <code>productview/byCategory</code>, and filters by color, size, and price from a plain-English query.
          </p>
        </div>

        <form
          className="search-panel"
          onSubmit={(event) => {
            event.preventDefault();
            runSearch();
          }}
        >
          <label className="field">
            <span>Natural-language query</span>
            <textarea
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              rows={3}
              placeholder="e.g. black sneakers size 10 under 200"
            />
          </label>

          <div className="controls-row">
            <label className="field compact">
              <span>Page size</span>
              <input
                type="number"
                min="1"
                max="500"
                value={pageSize}
                onChange={(event) => setPageSize(event.target.value)}
              />
            </label>
            <label className="field compact">
              <span>Store ID</span>
              <input
                type="text"
                value={storeId}
                onChange={(event) => setStoreId(event.target.value)}
                placeholder="90101"
              />
            </label>
            <label className="field compact toggle-field">
              <span>Fast mode</span>
              <div className="toggle-inline">
                <input
                  className="toggle-check"
                  type="checkbox"
                  checked={fastMode}
                  onChange={(event) => setFastMode(event.target.checked)}
                />
                <span>{fastMode ? "On (faster)" : "Off (deeper scan)"}</span>
              </div>
            </label>
            <button type="submit" className="search-button" disabled={loading}>
              {loading ? "Searching..." : "Search"}
            </button>
          </div>

          <label className="field">
            <span>Commerce host / server (optional)</span>
            <input
              type="text"
              value={serverName}
              onChange={(event) => setServerName(event.target.value)}
              placeholder="jgtstaurwcs.development.justgroup.internal:3737"
            />
          </label>

          <div className="samples">
            {SAMPLE_QUERIES.map((sample) => (
              <button
                key={sample}
                type="button"
                className="sample-button"
                onClick={() => {
                  setQuery(sample);
                  runSearch(sample);
                }}
                disabled={loading}
              >
                {sample}
              </button>
            ))}
          </div>
        </form>
      </section>

      {error ? <div className="error-banner">{error}</div> : null}

      {result ? (
        <section className="results-grid">
          <article className="panel summary-panel">
            <div className="panel-head">
              <h2>Parsed Query</h2>
              <span className="pill">
                {result.totalMatched} / {result.totalFetched} matched
              </span>
            </div>
            <div className="chip-grid">
              <Chip label="Store ID" value={String(storeId || "").trim() || "Default"} />
              <Chip label="Server" value={String(serverName || "").trim() || "Default (backend config)"} />
              <Chip label="Fast Mode" value={fastMode ? "On" : "Off"} />
              <Chip label="Category" value={result.category?.name || "No category match"} />
              <Chip label="Category ID" value={result.category?.id} />
              <Chip label="Color" value={result.parsedQuery?.colors} />
              <Chip label="Size" value={result.parsedQuery?.sizes} />
              <Chip label="Min Price" value={result.parsedQuery?.minPrice} />
              <Chip label="Max Price" value={result.parsedQuery?.maxPrice} />
            </div>

            {Array.isArray(result.notes) && result.notes.length > 0 ? (
              <ul className="notes-list">
                {result.notes.map((note) => (
                  <li key={note}>{note}</li>
                ))}
              </ul>
            ) : null}
          </article>

          <article className="panel results-panel">
            <div className="panel-head">
              <h2>Products</h2>
              <span className="pill">
                {visibleProducts.length} / {allProducts.length || 0} shown
              </span>
            </div>

            {allProducts.length > INITIAL_VISIBLE_PRODUCTS && visibleProducts.length < allProducts.length ? (
              <p className="reveal-hint">
                Showing first {visibleProducts.length} now. Loading more products into the list...
              </p>
            ) : null}

            {allProducts.length > 0 ? (
              <div className="product-grid">
                {visibleProducts.map((product, index) => (
                  <div className="product-card" key={`${product.id || product.sku || product.name}-${index}`}>
                    <div className="thumb-wrap">
                      {product.imageUrl ? (
                        <img
                          src={resolveImageUrl(product.imageUrl, serverName, storeId)}
                          alt={product.name || "Product"}
                          loading="lazy"
                        />
                      ) : (
                        <div className="image-placeholder">No image</div>
                      )}
                    </div>
                    <div className="product-meta">
                      <h3>{product.name || "Unnamed product"}</h3>
                      <p className="price">{formatPrice(product.price, product.currency)}</p>
                      {product.shortDescription ? (
                        <p className="description">{product.shortDescription}</p>
                      ) : null}

                      <div className="tag-row">
                        {product.sku ? <span className="tag">SKU: {product.sku}</span> : null}
                        {product.colors?.length ? <span className="tag">Colors: {product.colors.join(", ")}</span> : null}
                        {product.sizes?.length ? <span className="tag">Sizes: {product.sizes.join(", ")}</span> : null}
                      </div>

                      {product.productUrl ? (
                        <a className="product-link" href={product.productUrl} target="_blank" rel="noreferrer">
                          Open product
                        </a>
                      ) : null}
                    </div>
                  </div>
                ))}
              </div>
            ) : (
              <div className="empty-state">
                No products to show. Try a broader category or relax the filters (color/size/price).
              </div>
            )}
          </article>
        </section>
      ) : null}
    </main>
  );
}
