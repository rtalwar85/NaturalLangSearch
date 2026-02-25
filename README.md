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

### Backend

Requires Java 17 and Maven.

```powershell
cd NaturalLangSearch\backend
mvn spring-boot:run
```

### Frontend

```powershell
cd NaturalLangSearch\frontend
npm install
npm run dev
```

Frontend runs on `http://localhost:5173` and proxies API calls to backend `http://localhost:8080`.

## API

`POST /api/search`

```json
{
  "query": "black sneakers size 10 under 200",
  "pageSize": 100,
  "storeId": "90101",
  "serverName": "jgprdsolrhttp.justgroup.internal"
}
```

`storeId` is optional. If omitted, the backend uses `COMMERCE_STORE_ID`.

`serverName` is optional. It accepts either:
- a hostname (or `hostname:port`) and will reuse the configured scheme/path
- a full `http(s)` base URL
