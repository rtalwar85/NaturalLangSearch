# NaturalLangSearch

Natural language commerce search demo with:

- `backend` (Spring Boot, Java 17): resolves category names from `categoryview`, calls `productview/byCategory`, and filters results by color/size/price parsed from a natural-language query.
- `frontend` (React + Vite): query UI and results viewer.

## Default Commerce API Endpoints

The backend is preconfigured for:

- `http://jgprdsolrhttp.justgroup.internal:3737/search/resources/store/90101/categoryview/@top`
- `http://jgprdsolrhttp.justgroup.internal:3737/search/resources/store/90101/productview/byCategory/{categoryId}`

Default server is now configured as:

- `http://jgtstaurwcs.development.justgroup.internal:3737`

Update backend config in `backend/src/main/resources/application.yml` or via environment variables (see `backend/.env.example`).

## Run

Use these steps if you want the UI on `http://localhost:5175` and backend on `http://localhost:8081` (the setup we have been using).

### Backend

Requires Java 17 and Maven.

```powershell
cd NaturalLangSearch\backend
$env:SERVER_PORT='8081'
mvn spring-boot:run
```

Health check:

```powershell
Invoke-RestMethod http://localhost:8081/api/health
```

### Frontend

```powershell
cd NaturalLangSearch\frontend
npm install
$env:VITE_API_BASE_URL='http://localhost:8081'
npm run dev -- --port 5175
```

Open:

- `http://localhost:5175`

Notes:

- `frontend/vite.config.js` still defaults to `5173` and backend `8080`, so we override them above.
- You can also run backend on `8080` and frontend on `5173` if you prefer the default Vite config.

## API

`POST /api/search`

```json
{
  "query": "black sneakers size 10 under 200",
  "pageSize": 24,
  "storeId": "90101",
  "serverName": "jgprdsolrhttp.justgroup.internal",
  "fastMode": true
}
```

`storeId` is optional. If omitted, the backend uses `COMMERCE_STORE_ID`.

`serverName` is optional. It accepts either:
- a hostname (or `hostname:port`) and will reuse the configured scheme/path
- a full `http(s)` base URL

`fastMode` is optional (`true`/`false`). When `true`, the backend returns faster by reducing scan depth (especially for no-category queries).
