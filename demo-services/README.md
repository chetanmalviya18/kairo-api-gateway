# Kairo Demo Target Services (Testing Only)

Lightweight local target services used exclusively to verify `smart-gateway-service` end-to-end:

- **Catalog Target (`:8085`)**
  - `GET /catalog/items` — returns sample catalog items + echoed inbound headers (`X-Correlation-Id`, `X-Tenant-Id`, `X-Authenticated-Subject`, `X-Authenticated-Roles`, custom header rules)
  - `GET /catalog/items/{id}` — single item lookup (`missing` returns `404`)
  - `GET /catalog/slow?delayMs=3000` — simulates downstream latency to test `504 GATEWAY_TIMEOUT`
- **Order Target (`:8086`)**
  - `POST /orders` — increments an in-memory order counter and returns `201 Created` (`orderId`, `orderNumber`, echoed headers) to verify `POST` idempotency replays
  - `GET /orders` — lists created orders and counter
- **Demo JWKS & RS256 Token Issuer (`:8087`)**
  - `GET /.well-known/jwks.json` — serves the ephemeral RSA-2048 public JWK Set
  - `POST /token?sub=alice&roles=BUYER,USER&iss=https://demo-auth.kairo.local` — issues a signed RS256 JWT for multi-tenant gateway auth & role testing

## Run Locally (for E2E testing)

```bash
./mvnw -o compile exec:java -Dexec.mainClass=in.kairo.demo.DemoTargetLauncher
```

> **Note:** When registering `http://127.0.0.1:8085` or `http://127.0.0.1:8086` in local dev, set `KAIRO_ALLOW_PRIVATE_TARGETS=true` on `api-management-service` (production defaults to `false` to block SSRF).
