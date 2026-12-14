# Kairo — Multi-Tenant API Gateway & Control Plane

![Java](https://img.shields.io/badge/Java-21-orange?style=flat-square&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-brightgreen?style=flat-square&logo=springboot)
![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-4.4-231F20?style=flat-square&logo=apachekafka)
![Redis](https://img.shields.io/badge/Redis-8-DC382D?style=flat-square&logo=redis)
![MySQL](https://img.shields.io/badge/MySQL-8.4%20%2B%20Flyway-4479A1?style=flat-square&logo=mysql)
![MongoDB](https://img.shields.io/badge/MongoDB-8-47A248?style=flat-square&logo=mongodb)
![React](https://img.shields.io/badge/React%2019-TypeScript-61DAFB?style=flat-square&logo=react)
![Tests](https://img.shields.io/badge/Automated%20Tests-165%20Tests%20%7C%2025%20Classes-blue?style=flat-square)

A distributed, multi-tenant **API Gateway & Control Plane** engineered with **Spring Boot 4**, **Spring Security (OAuth2 Resource Server / JWT)**, **MySQL 8 (Flyway)**, **Redis 8 (Lua)**, **Apache Kafka 4.4**, **MongoDB 8**, and **React 19 + TypeScript**.

Built to solve real-world API gateway and control-plane challenges: **zero-downtime dynamic route updates**, **per-tenant customer JWT/JWKS verification & route RBAC**, **atomic distributed rate limiting & POST idempotency**, **anti-spoofing & SSRF protection**, **versioned config rollbacks**, and **async Kafka → MongoDB access telemetry with `X-Correlation-Id` tracing**.

---

## Core Engineering Highlights

| Challenge | Solution Implemented | Verified Guarantee |
|---|---|---|
| **Zero-downtime route updates** | `@TransactionalEventListener(phase = AFTER_COMMIT)` broadcasts changes to Kafka; `smart-gateway-service` reloads active routes into an immutable `AtomicReference<List<CompiledRoute>>` sorted by `PathPattern.SPECIFICITY_COMPARATOR`, backed by bounded startup retry & `@Scheduled` fallback sync | **0 stale/dirty reads**; resilient to boot races and missed Kafka events without restarting nodes |
| **Multi-tenant JWT & route RBAC** | Control-plane **HS256 JWT** + `TenantContext` (`PLATFORM_ADMIN`, `TENANT_ADMIN`, `GATEWAY_SERVICE`), plus per-organization customer JWT verification (**JWKS URL**, **X.509 RSA**, or **HS256** + `allowedRoles`) cached in `TenantJwtValidationService` | Tenants bring their own IdP/keys; gateway enforces `401`/`403` locally before hitting downstream services |
| **Distributed rate limiting & POST idempotency** | **Atomic Redis Lua scripts** enforce 60s fixed-window rate limits (`RateLimitingService`) and SHA-256 fingerprinted `Idempotency-Key` locks/replays (`IdempotencyService`) | Emits `X-RateLimit-*`, `Retry-After`, and `X-Idempotency-Replayed: true`; rejects in-flight duplicates (`409`) and payload mismatches (`422`); fails closed (`503 POLICY_UNAVAILABLE`) if Redis is unreachable |
| **Proxy security & payload guards** | Strips hop-by-hop headers and client-supplied identity headers (`X-Authenticated-*`, `X-Tenant-*`) before injecting verified identity headers and `REQUEST`/`RESPONSE` rules; blocks SSRF loopback/private/metadata `targetBaseUrl` values and enforces bounded payload limits (`413`) + per-route `responseTimeoutMs` (`504`) | Prevents identity spoofing, control-plane SSRF, memory exhaustion, and hung upstream sockets |
| **Config rollbacks & paginated audits** | Every route create/update/toggle/delete/rollback persists a JSON snapshot in `RouteConfigurationVersion` and writes a `ControlPlaneAuditRecord` | One-click `POST /api/tenant/routes/{id}/rollback/{versionNumber}` + paginated audit timeline |
| **Async telemetry & deduplication** | `GatewayAccessEventPublisher` publishes secret-free `GatewayAccessEvent` records to `gateway-access-events`; `analytics-service` ingests them into MongoDB with a unique `eventId` index catching `DuplicateKeyException` | **Zero request-path blocking** and **idempotent Kafka consumption**; supports summary KPIs, slow-route rankings, and `X-Correlation-Id` trace lookup |
| **Control-plane dashboard** | React 19 + TypeScript (Vite) UI with Redux Toolkit auth, TanStack Query cache invalidation, automatic `401` teardown, route/JWT forms, rollback modal, and Analytics dashboard | Consistent Platform Admin, Tenant Admin, and Analytics workflows |

---

## System Architecture

```mermaid
flowchart LR
    UI["Control Plane UI (:3000)<br/>React 19 • TypeScript • Vite"] -->|"HS256 JWT + REST"| MGMT["api-management-service (:8081)<br/>Tenants • Routes • Versions • Audits"]
    UI -->|"HS256 JWT + REST"| ANALYTICS["analytics-service (:8082)<br/>Metrics • Slow Routes • Traces"]
    MGMT -->|"Flyway V1-V4 + JPA"| MYSQL[("MySQL 8.4<br/>kairo_db")]
    MGMT -->|"AFTER_COMMIT Config Events"| KAFKA["Apache Kafka 4.4 (:9092)"]

    CLIENT["API Consumers"] -->|"HTTP + X-Correlation-Id"| GW["smart-gateway-service (:8080)<br/>RouteRegistry • TenantJWT • RateLimit • Idempotency • Proxy"]
    KAFKA -->|"ConfigurationEventConsumer"| GW
    GW -->|"RestClient - GATEWAY_SERVICE JWT"| MGMT
    GW -->|"Lua Counters and Idempotency"| REDIS[("Redis 8 (:6379)")]
    GW -->|"Prefix Rewrite + Verified Headers"| UPSTREAM["Downstream Microservices"]
    GW -->|"Async Access Events"| KAFKA
    KAFKA -->|"AccessEventConsumer"| ANALYTICS
    ANALYTICS -->|"Unique eventId Deduplication"| MONGO[("MongoDB 8 (:27017)<br/>kairo_analytics")]
```

---

## Microservices & Frontend Breakdown

| Component | Port | Data Store / Infra | Key Responsibilities |
|---|---:|---|---|
| **`api-management-service`** | `8081` | MySQL 8 (Flyway), Kafka | JWT auth (`AuthenticationService`), tenant/JWT/admin lifecycle (`OrganizationService`), SSRF-validated routes, snapshots & rollbacks (`RouteService`), paginated audits (`AuditService`) |
| **`smart-gateway-service`** | `8080` | Redis 8, Kafka | Startup-retry & scheduled route loader (`GatewayConfigurationLoader`), specificity-sorted `RouteRegistry`, tenant JWKS/RSA/HMAC validation (`TenantJwtValidationService`), Redis Lua rate limiting & POST idempotency, path/header transforms & anti-spoofing (`GatewayTransformService`), per-route timeout proxy (`GatewayProxyService`), async access events (`GatewayAccessEventPublisher`) |
| **`analytics-service`** | `8082` | MongoDB 8, Kafka | Idempotent Kafka consumer (`AccessEventConsumer` with unique `eventId`), tenant-scoped MongoDB aggregations & trace lookup (`AnalyticsService`, `AnalyticsController`) |
| **`frontend`** | `3000` | Vite / React 19 / TS | Platform Admin directory & tenant admin/JWT management, Tenant route builder, header rules, version rollback modal, paginated audit viewer, and Analytics & Trace dashboard |

---

## Testing & CI

The repository includes **25 test classes (165 `@Test` methods)** covering unit, WebMvc/Security slice, Spring Boot context smoke tests (`H2 MODE=MySQL` + test profiles), and an embedded loopback end-to-end gateway pipeline test (`GatewayPipelineE2ETest`).

- **GitHub Actions CI/CD (`.github/workflows/`):**
  - [`api-management-service.yml`](./.github/workflows/api-management-service.yml)
  - [`smart-gateway-service.yml`](./.github/workflows/smart-gateway-service.yml)
  - [`analytics-service.yml`](./.github/workflows/analytics-service.yml)
  - [`frontend.yml`](./.github/workflows/frontend.yml)
  - Backend pipelines run `mvn test` → `mvn package -DskipTests` → build thin non-root `eclipse-temurin:21-jre-alpine` images ([`Dockerfile.runtime`](./smart-gateway-service/Dockerfile.runtime)) → push `:<git-sha>` & `:latest` to Docker Hub → serialize zero-build rolling pulls on production via [`docker-compose.prod.yml`](./docker-compose.prod.yml) and [`deploy/Caddyfile`](./deploy/Caddyfile) (automatic Let's Encrypt HTTPS). Frontend deploys via Vercel ([`frontend/vercel.json`](./frontend/vercel.json)).

<details>
<summary><strong>Run Tests & Build Checks per Module</strong></summary>

```bash
# API Management Service (H2 MySQL-mode + Mockito service tests)
cd api-management-service && ./mvnw test

# Smart Gateway Service (unit, pipeline E2E, and context tests)
cd smart-gateway-service && ./mvnw test

# Analytics Service (consumer deduplication, aggregation, and WebMvc security tests)
cd analytics-service && ./mvnw test

# Frontend Typecheck & Production Build
cd frontend && npm run build
```

</details>

---

## Local Setup & Quick Start

### 1. Prerequisites
- **Java 21** & **Node.js 22+**
- **Docker & Docker Compose** (MySQL 8.4, MongoDB 8, Redis 8, Apache Kafka 4.4)

### 2. Configure Root `.env`
Copy the template at the repository root and set your secrets:
```bash
cp .env.example .env
```
All backend services (`spring.config.import`), Vite (`envDir`), and `docker-compose.yml` read configuration from the root `.env` file automatically.

### 3. Boot Infrastructure & Services

**Option A — Run everything in Docker containers:**
```bash
docker compose --profile services up --build -d
```

**Option B — Run infrastructure in Docker and apps locally:**
```bash
# Start MySQL, MongoDB, Redis, and Kafka (omit mysql if running MySQL locally on :3306)
docker compose up -d

# 1. API Management Service (:8081)
cd api-management-service && ./mvnw spring-boot:run

# 2. Smart Gateway Service (:8080)
cd smart-gateway-service && ./mvnw spring-boot:run

# 3. Analytics Service (:8082)
cd analytics-service && ./mvnw spring-boot:run

# 4. Control Plane Frontend (:3000)
cd frontend && npm install && npm run dev
```

---

## API Reference

<details>
<summary><strong>View All Endpoints by Service & Role</strong></summary>

### `api-management-service` (`:8081`)

#### Auth & Health
| Method | Path | Access | Description |
|---|---|---|---|
| `POST` | `/api/auth/login` | Public | Authenticate and issue HS256 JWT (`role`, `organizationId`) |
| `GET` | `/health` | Public | Service and MySQL connectivity health check |

#### Platform Administration (`PLATFORM_ADMIN`)
| Method | Path | Access | Description |
|---|---|---|---|
| `POST` | `/api/platform/organization` | `PLATFORM_ADMIN` | Create organization (name, slug, optional JWT/JWKS config) |
| `GET` | `/api/platform/organization` | `PLATFORM_ADMIN` | List all non-deleted organizations |
| `GET` | `/api/platform/organization/{id}` | `PLATFORM_ADMIN` | Fetch organization details |
| `PUT` | `/api/platform/organization/{id}` | `PLATFORM_ADMIN` | Update organization details & JWT verification config |
| `PATCH` | `/api/platform/organization/{id}/status` | `PLATFORM_ADMIN` | Change status (`PENDING`, `ACTIVE`, `SUSPENDED`) |
| `DELETE` | `/api/platform/organization/{id}` | `PLATFORM_ADMIN` | Soft-delete organization and publish Kafka event |
| `POST` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Provision primary tenant administrator |
| `GET` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Get tenant administrator |
| `PUT` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Update tenant administrator |
| `PATCH` | `/api/platform/organization/{orgId}/tenant-admin/{id}/status` | `PLATFORM_ADMIN` | Enable or disable tenant administrator |
| `DELETE` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Delete tenant administrator |

#### Tenant Self-Service & Routes (`TENANT_ADMIN`)
| Method | Path | Access | Description |
|---|---|---|---|
| `GET` | `/api/tenant/organization` | `TENANT_ADMIN` | View authenticated tenant's organization & JWT status |
| `PUT` | `/api/tenant/organization` | `TENANT_ADMIN` | Update organization display name & JWT/JWKS config |
| `POST` | `/api/tenant/routes` | `TENANT_ADMIN` | Create API route (`authRequired`, `allowedRoles`, header rules), v1 snapshot & Kafka event |
| `GET` | `/api/tenant/routes` | `TENANT_ADMIN` | List tenant routes |
| `GET` | `/api/tenant/routes/{id}` | `TENANT_ADMIN` | Fetch single route details and header rules |
| `PUT` | `/api/tenant/routes/{id}` | `TENANT_ADMIN` | Update route and increment configuration version |
| `PATCH` | `/api/tenant/routes/{id}/status` | `TENANT_ADMIN` | Activate or deactivate route |
| `DELETE` | `/api/tenant/routes/{id}` | `TENANT_ADMIN` | Delete route, archive final snapshot, and notify gateway |
| `GET` | `/api/tenant/route-versions/{routeId}` | `TENANT_ADMIN` | Retrieve ordered route configuration snapshots |
| `POST` | `/api/tenant/routes/{id}/rollback/{versionNumber}` | `TENANT_ADMIN` | Roll back a route to a stored snapshot version |
| `GET` | `/api/tenant/audit-records?page=0&size=20` | `TENANT_ADMIN` | Retrieve paginated control-plane audit logs with correlation IDs |

#### Gateway Internal (`GATEWAY_SERVICE`)
| Method | Path | Access | Description |
|---|---|---|---|
| `GET` | `/api/gateway/routes` | `GATEWAY_SERVICE` | Fetch active routes (with tenant JWT configs) belonging to `ACTIVE` organizations |

### `analytics-service` (`:8082`)

| Method | Path | Access | Description |
|---|---|---|---|
| `GET` | `/health` | Public | Service health check |
| `GET` | `/api/analytics/summary` | `PLATFORM_ADMIN`, `TENANT_ADMIN` | Total requests, average/max latency, rate-limit violations, idempotency replays & outcome breakdown |
| `GET` | `/api/analytics/routes` | `PLATFORM_ADMIN`, `TENANT_ADMIN` | Paginated per-route traffic, latency & error metrics |
| `GET` | `/api/analytics/events` | `PLATFORM_ADMIN`, `TENANT_ADMIN` | Paginated gateway access events filtered by route, outcome & time window |
| `GET` | `/api/analytics/traces/{correlationId}` | `PLATFORM_ADMIN`, `TENANT_ADMIN` | Paginated event trace lookup by `X-Correlation-Id` (tenant-scoped for `TENANT_ADMIN`) |

</details>
