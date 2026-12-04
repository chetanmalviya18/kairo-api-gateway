# Kairo — Multi-Tenant API Gateway & Control Plane

![Java](https://img.shields.io/badge/Java-21-orange?style=flat-square&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-brightgreen?style=flat-square&logo=springboot)
![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-4.4-231F20?style=flat-square&logo=apachekafka)
![Redis](https://img.shields.io/badge/Redis-8-DC382D?style=flat-square&logo=redis)
![MySQL](https://img.shields.io/badge/MySQL-Flyway-4479A1?style=flat-square&logo=mysql)
![React](https://img.shields.io/badge/React%2019-TypeScript-61DAFB?style=flat-square&logo=react)
![Tests](https://img.shields.io/badge/Automated%20Tests-99%20Tests%20%7C%2014%20Classes-blue?style=flat-square)

A distributed, multi-tenant **API Gateway & Control Plane** engineered with **Spring Boot 4**, **Spring Security (HS256 JWT)**, **MySQL (Flyway)**, **Redis (Lua)**, **Apache Kafka**, **MongoDB**, and **React 19 + TypeScript**.

Built to solve real-world API gateway and control-plane challenges: **zero-downtime dynamic route updates across gateway nodes**, **atomic distributed rate limiting**, **strict multi-tenant RBAC isolation**, **immutable versioned configuration snapshots**, and **end-to-end `X-Correlation-ID` audit tracing**.

---

## Core Engineering Highlights

| Challenge | Solution Implemented | Verified Guarantee |
|---|---|---|
| **Zero-downtime route updates** | `@TransactionalEventListener(phase = AFTER_COMMIT)` publishes change events to Kafka; `smart-gateway-service` reloads active routes into an immutable `AtomicReference<List<CompiledRoute>>` sorted by `PathPattern.SPECIFICITY_COMPARATOR` | **0 stale/dirty reads**; in-flight routing swaps atomically without restarting gateway nodes |
| **Multi-tenant isolation & role security** | Stateless **HS256 JWT** OAuth2 Resource Server + `TenantContext` verifying `organizationId` claim and `OrganizationStatus.ACTIVE` on every tenant request | **3-tier RBAC** (`PLATFORM_ADMIN`, `TENANT_ADMIN`, `GATEWAY_SERVICE`) prevents cross-tenant access and blocks suspended/pending orgs |
| **Distributed rate-limiting races** | **Atomic Redis Lua script** (`RateLimitingService`) tracks 60-second fixed windows per `(organizationId, routeId, clientIp)` | Emits `X-RateLimit-Limit`, `X-RateLimit-Remaining`, and `Retry-After` headers; fails closed with `503 POLICY_UNAVAILABLE` if Redis is down |
| **Config rollbacks & auditability** | Every route create/update/toggle/delete persists a JSON snapshot in `RouteConfigurationVersion` and writes a `ControlPlaneAuditRecord` | Full **per-route version history** + execution duration & caller `X-Correlation-ID` audit trail |
| **Route & slug validation drift** | Enforced tenant prefix (`/{slug}/`), HTTP/HTTPS target scheme, header rule semantics (`REQUEST`/`RESPONSE`, `ADD`/`REMOVE`), and case-insensitive uniqueness | Rejects malformed or cross-tenant route configs at control-plane boundaries (`400` / `409`) |
| **Frontend auth & form consistency** | React 19 + TypeScript (Vite) dashboard with Redux Toolkit auth state, TanStack Query cache invalidation, and automatic `401` session teardown | Invalid tokens trigger immediate state cleanup; structured backend field errors map directly onto form inputs |

---

## System Architecture

```mermaid
flowchart LR
    UI["Control Plane UI (:3000)<br/>React 19 • TypeScript • Vite"] -->|HS256 JWT + REST| MGMT["api-management-service (:8081)<br/>Tenants • Routes • Versions • Audits"]
    MGMT -->|Flyway + JPA| MYSQL[("MySQL<br/>kairo_db")]
    MGMT -- "AFTER_COMMIT Events" --> KAFKA["Apache Kafka (:9092)<br/>gateway-configuration-events"]

    CLIENT["API Consumers"] -->|HTTP + X-Correlation-Id| GW["smart-gateway-service (:8080)<br/>RouteRegistry • RateLimiting"]
    KAFKA -->|ConfigurationEventConsumer| GW
    GW -->|RestClient (GATEWAY_SERVICE JWT)| MGMT
    GW -->|Lua Window Counters| REDIS[("Redis (:6379)<br/>Rate Limit State")]

    ANALYTICS["analytics-service (:8082)<br/>Usage & Telemetry"] --> MONGO[("MongoDB")]
```

### Control-Plane → Data-Plane Sync Flow
1. **Tenant & Route Authoring:** `PLATFORM_ADMIN` provisions organizations and tenant admins; `TENANT_ADMIN` configures routes, allowed HTTP methods, rate limits, and header rules via `api-management-service`.
2. **Versioned Persistence & Audit:** `RouteService` validates tenant slug prefixes and URL schemes, increments `configurationVersion`, stores a serialized `RouteConfigurationVersion` snapshot in MySQL, and records an audit entry via `AuditService`.
3. **Post-Commit Kafka Broadcast:** Once the MySQL transaction commits, `GatewayConfigurationKafkaPublisher` emits a `GatewayConfigurationChangeEvent` keyed by `organizationId:routeId` to `gateway-configuration-events`.
4. **Live Gateway Reload:** `ConfigurationEventConsumer` triggers `GatewayConfigurationLoader.refresh()`, authenticating with a `GATEWAY_SERVICE` JWT against `/api/gateway/routes` and atomically replacing `RouteRegistry`.
5. **Request Enforcement:** Incoming consumer traffic on `smart-gateway-service` resolves the most specific `CompiledRoute`, validates HTTP method (`405` + `Allow` header), enforces Redis Lua rate limits (`429` + `Retry-After`), and attaches `X-Correlation-Id`.

---

## Microservices & Frontend Breakdown

| Component | Port | Data Store / Infra | Key Responsibilities |
|---|---:|---|---|
| **`api-management-service`** | `8081` | MySQL (Flyway), Kafka | JWT auth (`AuthenticationService`), tenant/admin lifecycle (`OrganizationService`), route & snapshot management (`RouteService`), audit logging (`AuditService`) |
| **`smart-gateway-service`** | `8080` | Redis, Kafka | Startup & event-driven route loading (`GatewayConfigurationLoader`), specificity-sorted `RouteRegistry`, Redis Lua rate limiting (`RateLimitingService`), request pipeline (`GatewayService`) |
| **`analytics-service`** | `8082` | MongoDB, Kafka | Usage & telemetry service scaffolded with Spring Data MongoDB, Kafka, and Spring Security *(in progress)* |
| **`frontend`** | `3000` | Vite / React 19 / TS | Platform Admin directory & tenant admin management, Tenant route builder, header-rule inspector, version timeline modal, and audit log viewer |

---

## Testing & CI

The repository includes **14 test classes (99 `@Test` methods)** covering **96 JUnit 5 + Mockito service/event unit tests** across `api-management-service` and `smart-gateway-service`, plus Spring Boot context smoke tests configured with an **H2 (`MODE=MySQL`)** test profile (`application-test.properties`).

- **GitHub Actions CI:** [`.github/workflows/api-management-service.yml`](./.github/workflows/api-management-service.yml) runs on pushes/PRs to `main` and `develop` touching `api-management-service/**`, executing `./mvnw test -Dspring.profiles.active=test`, packaging the fat JAR, and uploading build artifacts.

<details>
<summary><strong>Run Tests & Build Checks per Module</strong></summary>

```bash
# API Management Service (H2 MySQL-mode + Mockito service tests)
cd api-management-service && ./mvnw test

# Smart Gateway Service
cd smart-gateway-service && ./mvnw test

# Analytics Service
cd analytics-service && ./mvnw test

# Frontend Typecheck & Production Build
cd frontend && npm run build
```

</details>

---

## Local Setup & Quick Start

### 1. Prerequisites
- **Java 21** & **Node.js 20+**
- **Docker & Docker Compose** (Redis 8 & Apache Kafka 4.4)
- **MySQL** running on `localhost:3306`

### 2. Start Redis & Kafka
```bash
docker compose up -d
```

### 3. Configure Environment Variables
`api-management-service` reads `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, and `KAIRO_KAFKA_SERVERS` (Flyway automatically creates the schema and seeds roles/platform accounts on startup).

### 4. Boot Services & Frontend
```bash
# 1. API Management Service (:8081)
cd api-management-service
SPRING_CONFIG_ADDITIONAL_LOCATION=file:/etc/kairo/secrets/ SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run

# 2. Smart Gateway Service (:8080)
cd smart-gateway-service && ./mvnw spring-boot:run

# 3. Analytics Service (:8082)
cd analytics-service && ./mvnw spring-boot:run

# 4. Control Plane Frontend (:3000)
cd frontend && npm install && npm run dev
```

---

## API Reference (`api-management-service` `:8081`)

<details>
<summary><strong>View All Endpoints by Role</strong></summary>

### Auth & Health
| Method | Path | Access | Description |
|---|---|---|---|
| `POST` | `/api/auth/login` | Public | Authenticate and issue HS256 JWT (`role`, `organizationId`) |
| `GET` | `/health` | Public | Service and MySQL connectivity health check |

### Platform Administration (`PLATFORM_ADMIN`)
| Method | Path | Access | Description |
|---|---|---|---|
| `POST` | `/api/platform/organization` | `PLATFORM_ADMIN` | Create organization (starts in `PENDING`) |
| `GET` | `/api/platform/organization` | `PLATFORM_ADMIN` | List all non-deleted organizations |
| `GET` | `/api/platform/organization/{id}` | `PLATFORM_ADMIN` | Fetch organization details |
| `PUT` | `/api/platform/organization/{id}` | `PLATFORM_ADMIN` | Update organization name and slug |
| `PATCH` | `/api/platform/organization/{id}/status` | `PLATFORM_ADMIN` | Change status (`PENDING`, `ACTIVE`, `SUSPENDED`) |
| `DELETE` | `/api/platform/organization/{id}` | `PLATFORM_ADMIN` | Soft-delete organization and publish Kafka event |
| `POST` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Provision primary tenant administrator |
| `GET` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Get tenant administrator |
| `PUT` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Update tenant administrator |
| `PATCH` | `/api/platform/organization/{orgId}/tenant-admin/{id}/status` | `PLATFORM_ADMIN` | Enable or disable tenant administrator |
| `DELETE` | `/api/platform/organization/{orgId}/tenant-admin` | `PLATFORM_ADMIN` | Delete tenant administrator |

### Tenant Self-Service & Routes (`TENANT_ADMIN`)
| Method | Path | Access | Description |
|---|---|---|---|
| `GET` | `/api/tenant/organization` | `TENANT_ADMIN` | View authenticated tenant's organization |
| `PUT` | `/api/tenant/organization` | `TENANT_ADMIN` | Update organization display name |
| `POST` | `/api/tenant/routes` | `TENANT_ADMIN` | Create API route, v1 snapshot, and publish Kafka event |
| `GET` | `/api/tenant/routes` | `TENANT_ADMIN` | List tenant routes |
| `GET` | `/api/tenant/routes/{id}` | `TENANT_ADMIN` | Fetch single route details and header rules |
| `PUT` | `/api/tenant/routes/{id}` | `TENANT_ADMIN` | Update route and increment configuration version |
| `PATCH` | `/api/tenant/routes/{id}/status` | `TENANT_ADMIN` | Activate or deactivate route |
| `DELETE` | `/api/tenant/routes/{id}` | `TENANT_ADMIN` | Delete route, archive final snapshot, and notify gateway |
| `GET` | `/api/tenant/route-versions/{routeId}` | `TENANT_ADMIN` | Retrieve ordered route configuration snapshots |
| `GET` | `/api/tenant/audit-records` | `TENANT_ADMIN` | Retrieve control-plane audit logs with correlation IDs |

### Gateway Internal (`GATEWAY_SERVICE`)
| Method | Path | Access | Description |
|---|---|---|---|
| `GET` | `/api/gateway/routes` | `GATEWAY_SERVICE` | Fetch all active routes belonging to `ACTIVE` organizations |

</details>
