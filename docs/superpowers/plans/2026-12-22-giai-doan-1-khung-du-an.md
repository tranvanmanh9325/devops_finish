# Giai đoạn 1: Khung dự án — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Người dùng đăng nhập trên React qua Keycloak và gọi được `GET /api/emr/me` qua gateway, chạy bằng một lệnh Docker Compose, có CI xanh.

**Architecture:** Nginx phục vụ React và chuyển `/api` sang Spring Cloud Gateway, `/auth` sang Keycloak. Gateway và emr-service đều tự kiểm tra JWT. Database và các service nằm trong mạng nội bộ `private-medical-net`.

**Tech Stack:** Java 25, Spring Boot 4.2.1, Spring Cloud 2026.0.1, Maven 3.10.3 (wrapper), Node 26, React 19.3.1, Vite 8.4.5, TypeScript 7.1.2, PostgreSQL 19.0, Keycloak 26.8.4, Nginx 1.30.

**Spec:** `docs/superpowers/specs/2026-12-22-telehealth-design.md`

## Các kế hoạch tiếp theo (viết khi xong giai đoạn trước)

2. Triển khai VPS có HTTPS, video và Coturn.
3. Đặt lịch và thanh toán (RabbitMQ, Redis, saga, outbox).
4. Bệnh án, mã hóa, nhật ký truy cập.
5. Đơn thuốc và kho.
6. Giám sát, sao lưu, kịch bản demo.

## Global Constraints

- Group `vn.telehealth`; package gốc `vn.telehealth.<service>`.
- Làm trên nhánh `feat/khung-du-an`, không commit thẳng `main`.
- Không image tag `latest`; không commit `.env*` trừ `.env.example`.
- Chỉ Nginx map port ra máy chủ. Database không map port.
- Vai trò: `PATIENT`, `DOCTOR`, `NURSE`, `ADMIN`. Realm: `telehealth`. Client SPA: `telehealth-web` (public, PKCE S256).
- Không đổi `JAVA_HOME` của máy; đặt riêng cho từng lệnh: `JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-25.0.5.8-hotspot" ./mvnw ...`
- Bản nào không tương thích thì lùi một bản và ghi vào `docs/versions.md` kèm lý do.
- Spring Boot 4 đổi tên nhiều starter và package: tra tài liệu 4.2 khi build lỗi, không dùng tên của Boot 3 theo trí nhớ.

## Review Focus

- Token hết hạn hoặc sai issuer → 401, không phải 200 hay 500 (Task 2).
- Token hợp lệ nhưng không có `realm_access` → 200 với `roles: []`, không lỗi 500 (Task 2).
- Gọi thẳng emr-service, bỏ qua gateway, không token → 401 (Task 2).
- emr-service đang tắt → gateway trả 5xx trong vài giây, không treo (Task 3).
- Tải lại trang ở đường dẫn con (`/profile`) → vẫn ra app, không 404 của Nginx (Task 5).

---

### Task 1: Bộ khung Maven và emr-service chạy được

**Files:**
- Create: `.gitignore`, `.env.example`, `backend/pom.xml`, `backend/mvnw*`, `backend/emr-service/pom.xml`
- Create: `backend/emr-service/src/main/java/vn/telehealth/emr/EmrApplication.java`, `.../resources/application.yml`
- Test: `backend/emr-service/src/test/java/vn/telehealth/emr/EmrApplicationTest.java`

**Interfaces:**
- Produces: module `emr-service`, cổng 8081, `GET /actuator/health`. Parent quản lý phiên bản bằng `spring-boot-starter-parent:4.2.1` và BOM `spring-cloud-dependencies:2026.0.1`, `java.version=25`.

- [ ] **Step 1:** `git switch -c feat/khung-du-an`; commit `docs/` (spec và kế hoạch).
- [ ] **Step 2:** Tạo parent POM và wrapper: `mvn -N wrapper:wrapper -Dmaven=3.10.3`.
- [ ] **Step 3: Viết test** `healthIsUp`: `@SpringBootTest(webEnvironment = RANDOM_PORT)`, gọi `/actuator/health`, assert status 200 và body chứa `"status":"UP"`.
- [ ] **Step 4:** Chạy `./mvnw -pl emr-service test`. Expected: FAIL (chưa có application class).
- [ ] **Step 5:** Viết `EmrApplication` và `application.yml` (web MVC, actuator).
- [ ] **Step 6:** Chạy lại. Expected: `BUILD SUCCESS`.
- [ ] **Step 7:** Commit `chore: add maven skeleton and emr-service`.

### Task 2: emr-service kiểm tra JWT và trả `/api/emr/me`

**Files:**
- Create: `.../emr/security/SecurityConfig.java`, `.../emr/security/KeycloakRoleConverter.java`, `.../emr/web/MeController.java`
- Test: `.../emr/security/MeControllerTest.java`, `.../emr/security/JwtValidationTest.java`

**Interfaces:**
- Produces: `KeycloakRoleConverter implements Converter<Jwt, Collection<GrantedAuthority>>` (đọc `realm_access.roles`, thêm tiền tố `ROLE_`); `record MeResponse(String subject, String username, List<String> roles)` (roles không có tiền tố, chỉ 4 vai trò của hệ thống).
- Cấu hình: biến `JWT_ISSUER_URI` (so khớp claim `iss`) và `JWT_JWK_SET_URI` (địa chỉ nội bộ để lấy khóa). Hai biến tách nhau vì trình duyệt và container thấy Keycloak ở địa chỉ khác nhau.
- `/actuator/health` mở công khai, còn lại cần token; stateless.

- [ ] **Step 1: Viết test** (dùng `spring-security-test`):
  - `noTokenIs401`: GET `/api/emr/me` không token → 401.
  - `returnsSubjectAndRoles`: JWT `sub=u1`, `preferred_username=an`, `realm_access.roles=[PATIENT, offline_access]` → 200, `roles=["PATIENT"]`.
  - `missingRealmAccessGivesEmptyRoles`: → 200, `roles=[]`.
  - `expiredTokenIs401`, `wrongIssuerIs401`: ký token bằng khóa RSA tạo trong test, thay `JwtDecoder` dùng public key đó nhưng giữ nguyên bộ validator của `SecurityConfig`.
- [ ] **Step 2:** Chạy `./mvnw -pl emr-service test`. Expected: FAIL.
- [ ] **Step 3:** Cài đặt ba class theo interface trên.
- [ ] **Step 4:** Chạy lại. Expected: PASS.
- [ ] **Step 5:** Commit `feat(emr): validate keycloak jwt and expose me endpoint`.

### Task 3: Gateway

**Files:**
- Create: `backend/gateway/pom.xml`, `.../vn/telehealth/gateway/GatewayApplication.java`, `.../gateway/SecurityConfig.java`, `.../resources/application.yml`
- Test: `backend/gateway/src/test/java/vn/telehealth/gateway/GatewayRoutingTest.java`
- Modify: `backend/pom.xml` (thêm module)

**Interfaces:**
- Consumes: `GET /api/emr/me` của Task 2, cùng hai biến `JWT_*`.
- Produces: cổng 8080; route `/api/emr/**` → `${EMR_URI:http://localhost:8081}`, giữ nguyên path và header `Authorization`. Dùng gateway server WebFlux. Connect timeout 2s, response timeout 5s.

- [ ] **Step 1: Viết test**, backend giả bằng `MockWebServer`, `JwtDecoder` giả:
  - `rejectsWithoutToken`: 401 và backend nhận 0 request.
  - `forwardsPathAndAuthorization`: backend nhận đúng path `/api/emr/me` và header.
  - `unknownRouteIs404`: `/api/nope` có token → 404.
  - `backendDownFailsFast`: `EMR_URI` trỏ cổng đóng → status 5xx trong dưới 10s.
- [ ] **Step 2:** Chạy `./mvnw -pl gateway test`. Expected: FAIL.
- [ ] **Step 3:** Cài đặt.
- [ ] **Step 4:** Chạy `./mvnw test`. Expected: PASS cả hai module.
- [ ] **Step 5:** Commit `feat(gateway): route emr api with jwt check`.

### Task 4: Docker Compose, PostgreSQL, Keycloak, Nginx

**Files:**
- Create: `infra/compose.yml`, `infra/postgres/init.sh`, `infra/keycloak/telehealth-realm.json`, `infra/nginx/default.conf`, `infra/smoke-test.sh`, `backend/Dockerfile`, `.dockerignore`

**Interfaces:**
- Consumes: hai service ở Task 1–3.
- Produces: `docker compose --env-file .env -f infra/compose.yml up -d --wait` chạy tại `http://localhost`. `backend/Dockerfile` nhận `ARG MODULE`, nhiều stage, chạy bằng user không phải root trên `eclipse-temurin:25-jre`, `-XX:MaxRAMPercentage=75`.
- Database `keycloak_db`, `emr_db`, mỗi cái một user, mật khẩu từ `.env`. Volume Postgres gắn vào `/var/lib/postgresql`.
- Keycloak chạy ở `/auth`, `KC_HOSTNAME=${PUBLIC_URL}/auth`. Issuer: `${PUBLIC_URL}/auth/realms/telehealth`; JWKS nội bộ: `http://keycloak:8080/auth/realms/telehealth/protocol/openid-connect/certs`.
- Mạng: `edge` (nginx, gateway, keycloak), `private-medical-net` `internal: true` (gateway, emr, keycloak, postgres). Giới hạn RAM: mỗi service Java 384m, Keycloak 800m, Postgres 600m.
- Realm có 4 vai trò và user thử cho mỗi vai trò, mật khẩu lấy từ biến môi trường lúc import, không ghi trong file.

- [ ] **Step 1: Viết `infra/smoke-test.sh`** (bash): kiểm tra `/api/emr/me` không token → 401; lấy token của user bệnh nhân (bật direct grant chỉ ở client riêng `smoke-test` dùng cho local) → gọi lại → 200 và có `PATIENT`; `docker compose ps` không service nào ngoài nginx publish port.
- [ ] **Step 2:** Chạy. Expected: FAIL (chưa có stack).
- [ ] **Step 3:** Viết các file trên. `docker compose pull` để xác nhận mọi tag tồn tại.
- [ ] **Step 4:** `up -d --wait` rồi chạy smoke test. Expected: in `OK`, exit 0.
- [ ] **Step 5:** Commit `feat(infra): compose stack with postgres, keycloak, nginx`.

### Task 5: Frontend đăng nhập

**Files:**
- Create: `frontend/` (Vite, template `react-ts`), `frontend/src/auth/oidcConfig.ts`, `frontend/src/api/client.ts`, `frontend/src/pages/ProfilePage.tsx`, `frontend/Dockerfile`
- Test: `frontend/src/pages/ProfilePage.test.tsx`
- Modify: `infra/compose.yml` (nginx build từ `frontend/Dockerfile`), `infra/nginx/default.conf` (`try_files $uri /index.html`)

**Interfaces:**
- Consumes: `MeResponse` = `{ subject: string; username: string; roles: string[] }`.
- Produces: `apiGet<T>(path: string, token: string): Promise<T>`, ném `ApiError { status: number }`. Đăng nhập bằng `react-oidc-context`; token giữ trong `sessionStorage`.

- [ ] **Step 1:** Cài Node 26 LTS (`winget install OpenJS.NodeJS.LTS`, thay Node 25 đang có), kiểm tra `node -v` ra `v26.*`. Tạo project, commit kèm `package-lock.json`.
- [ ] **Step 2: Viết test** (Vitest + Testing Library): chưa đăng nhập thấy nút "Đăng nhập"; đã đăng nhập thấy `username` và vai trò; API trả 401 thấy "Phiên đăng nhập đã hết hạn".
- [ ] **Step 3:** `npm test`. Expected: FAIL.
- [ ] **Step 4:** Cài đặt. Giao diện tối giản; phong cách chọn ở giai đoạn làm màn hình nghiệp vụ.
- [ ] **Step 5:** `npm test && npm run build`. Expected: PASS.
- [ ] **Step 6:** Dựng lại stack, mở `http://localhost`, đăng nhập bằng user thử, thấy vai trò; tải lại `http://localhost/profile` không bị 404. Chạy lại smoke test.
- [ ] **Step 7:** Commit `feat(web): login with keycloak and show profile`.

### Task 6: CI

**Files:**
- Create: `.github/workflows/ci.yml`
- Modify: `README.md` (cách chạy)

**Interfaces:**
- Consumes: `./mvnw test`, `npm test`, `npm run build`, `infra/smoke-test.sh`.
- Produces: workflow chạy khi push và pull request; job `backend`, `frontend`, `smoke`; trên `main` thêm job đẩy image `ghcr.io/tranvanmanh9325/devops_finish/<gateway|emr-service|web>:<sha>`.

- [ ] **Step 1:** Viết workflow. Phiên bản từng action tra bằng `gh api repos/<owner>/<action>/releases/latest`. Secret của job `smoke` sinh ngẫu nhiên trong job.
- [ ] **Step 2:** Viết README: tạo `.env` từ `.env.example`, lệnh chạy, lệnh test.
- [ ] **Step 3:** Commit `ci: build, test and publish images`, push nhánh.
- [ ] **Step 4:** `gh run watch`. Expected: cả ba job `success`.
