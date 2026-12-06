# FinFlow Engine — High-Reliability Banking Transfer & Chaos Playground
> **AI-Ready Master Specification & Setup Blueprint**  
> Mục đích: Tài liệu này đóng vai trò là **Single Source of Truth** cho AI Coding Agent (Google Antigravity / Cursor / Claude Code) để khởi tạo cấu trúc Monorepo, hạ tầng Docker, bộ AI Rules/Skills, và triển khai từng phase theo đúng chuẩn kiến trúc tài chính chịu tải cao.

---

## 1. Tổng quan dự án (Project Overview)
**FinFlow Engine** là hệ thống mô phỏng luồng chuyển tiền nội bộ ngân hàng có độ tin cậy cao (Zero money loss, Zero duplicate debit), được thiết kế theo **kiến trúc 2 mặt phẳng (Two-Plane Architecture)**:
1. **Synchronous Plane (Đường đi của tiền):** Xử lý nhanh, an toàn, đảm bảo idempotency, tách ngắn DB transaction (`TX1` & `TX2`), bảo vệ Core Banking bằng Resilience4j, xử lý timeout bằng `PENDING_VERIFY` + Reconciler (`SKIP LOCKED`), và hỗ trợ biến thể Maker-Checker cho giao dịch giá trị lớn.
2. **Asynchronous Plane (Sự kiện & Hậu kiểm):** Dùng Transactional Outbox đẩy sự kiện sang Kafka (`transfer.events`, `audit.events`) phục vụ Notification đa kênh, Audit WORM (Hash Chain lưu MinIO + Verifier), và Đối soát cuối ngày (Spring Batch T+0).
3. **Chaos Playground UI:** Giao diện Fintech Command Center cho phép người dùng tự tiêm lỗi vào Mock Core/ESB (Timeout sau khi trừ tiền, Core sập, bắn 5 request trùng key song song) và quan sát hệ thống tự phục hồi theo thời gian thực qua **Transaction X-Ray**.

---

## 2. Tech Stack & Phiên bản (Strict Versions)

| Tầng | Công nghệ | Ghi chú triển khai |
| :--- | :--- | :--- |
| **Backend** | Java 21 (Virtual Threads), Spring Boot 3.4+, Spring MVC, Spring Data JPA, Flyway, Spring Batch | Dùng `jakarta.*`, tuyệt đối không dùng `javax.*`. Bật `spring.threads.virtual.enabled=true`. |
| **Resilience & Lock** | Resilience4j (CircuitBreaker, Bulkhead, Retry), Redisson | Không dùng `@Retry` trên lệnh ghi (`POST /transfers`). Chỉ dùng `@Retry` trên `GET` inquiry. |
| **Database** | PostgreSQL 16 | Hỗ trợ `FOR UPDATE SKIP LOCKED`, `UNIQUE` constraint cho idempotency, `@Version` optimistic lock. |
| **Cache & Realtime** | Redis 7, Spring WebSocket (STOMP) | Redisson lock, rate limit, WS presence; `user_inbox` trong DB là nguồn sự thật. |
| **Messaging** | Apache Kafka (KRaft mode) + Kafka UI | Không cần Zookeeper. Key = `transferId`. Dùng `@RetryableTopic` + DLT. |
| **Audit WORM** | MinIO (S3-compatible) | Lưu file JSONL theo tên object cố định `audit/{topic}/{partition}/{startOffset}-{endOffset}`. |
| **Frontend** | Angular 19+ (Standalone, Tailwind CSS) *hoặc* Next.js 15 (App Router, Tailwind, Shadcn/UI) | *(Ghi chú cho AI: Hỏi lại user chọn Angular hay Next.js trước khi khởi tạo thư mục `frontend/`).* |
| **Observability & Test** | OpenTelemetry, Micrometer, Prometheus, Grafana, Testcontainers, k6 | Propagate `traceparent` / `traceId` xuyên suốt HTTP và Kafka Headers. |

---

## 3. Cấu trúc Monorepo (Directory Structure)

```text
finflow-engine/
├── .agent/
│   ├── rules/
│   │   ├── 01-architecture-principles.md
│   │   ├── 02-spring-boot-conventions.md
│   │   └── 03-frontend-fintech-ui.md
│   └── skills/
│       ├── spec-architect.md
│       ├── backend-implementer.md
│       ├── chaos-qa-engineer.md
│       └── security-auditor.md
├── docs/
│   ├── SYSTEM_DESIGN.md
│   ├── AI_COLLABORATION_LOG.md
│   └── specs/
├── infra/
│   ├── docker-compose.yml
│   ├── prometheus/prometheus.yml
│   └── grafana/provisioning/
├── services/
│   ├── payment-service/         # Port 8081: Sync plane, Reconciler, Outbox Relay, Maker-Checker, EOD Batch
│   ├── mock-core-esb/           # Port 8082: ACID Ledger Core + Chaos Control API
│   ├── notification-service/    # Port 8083: Kafka Consumers (WS+Inbox, SMS/Email mock, DLT)
│   └── audit-service/           # Port 8084: Hash Chain Writer -> MinIO + Verifier API
├── frontend/                    # Port 4200 (Angular) or 3000 (Next.js): Fintech Command Center
├── k6-tests/                    # Load & Idempotency stress test scripts
└── README.md
```

---

## 4. Luật kỹ thuật bắt buộc (Non-Negotiable Engineering Rules)
*AI Agent phải tuân thủ tuyệt đối 8 nguyên tắc này trong mọi đoạn code sinh ra:*

1. **Core is Source of Truth:** Mọi lock ở Payment Service chỉ để giảm tranh chấp. `mock-core-esb` luôn chốt cuối bằng `UPDATE core_account SET balance = balance - :amt WHERE id = :from AND balance >= :amt` và khóa 2 tài khoản theo thứ tự `account_id` tăng dần (tránh deadlock).
2. **Short DB Transactions (Tách TX1 và TX2):** Tuyệt đối **KHÔNG** bọc `@Transactional` trùm qua lời gọi HTTP (`WebClient`) sang ESB/Core.
   - `TX1`: Insert `transfer` (`PROCESSING`) + `outbox_event` → Commit ngay, trả DB connection về pool.
   - Gọi `mock-core-esb` bên ngoài transaction.
   - `TX2`: Update `transfer` (`SUCCESS` / `FAILED` / `PENDING_VERIFY`) + update `idempotency_key` + insert `outbox_event` (`transfer.events` & `audit.events`).
3. **Timeout $\neq$ Failed:**
   - `CallNotPermittedException` (Breaker OPEN) hoặc `BulkheadFullException` → Chắc chắn chưa gửi → Trả `503 Service Unavailable` + `Retry-After`, đánh dấu `FAILED`.
   - `TimeoutException` / lỗi mạng sau khi gửi → Chuyển `PENDING_VERIFY`, trả HTTP `202 Accepted` kèm `transferId`, để Reconciler đi inquiry bằng `externalRef`.
4. **Idempotency ở mọi tầng:**
   - Client gửi header `Idempotency-Key` (UUID v4).
   - `payment-service` lưu `(user_id, idem_key, request_hash, status)` trong DB với `PRIMARY KEY (user_id, idem_key)`. Trùng key khác `request_hash` → trả `422`.
   - `mock-core-esb` dedupe theo `X-External-Ref` (= `transferId`).
   - Kafka consumers dedupe theo `eventId` (ULID).
5. **Money & ID Types:**
   - Số tiền luôn dùng `BigDecimal` (DB: `NUMERIC(19,2)`), cấm dùng `double`/`float`.
   - `transfer.id` và `eventId` dùng **ULID** (26 ký tự, sắp xếp được theo thời gian).
6. **Transactional Outbox:** Không gọi `KafkaTemplate.send()` trực tiếp trong nghiệp vụ chuyển tiền. Luôn ghi vào bảng `outbox_event` trong cùng DB transaction.
7. **PII Masking & Security:** Luôn che số tài khoản (`****1234`) và thông tin nhạy cảm trước khi ghi log. Không expose JPA Entity ra API (luôn dùng DTO).
8. **State Machine Integrity:** Mọi chuyển trạng thái `transfer` phải kiểm tra `canTransitionTo()` trong Java Enum và update có điều kiện với `@Version` (Optimistic Locking).

---

## 5. Hạ tầng Docker (`infra/docker-compose.yml`)
Các container cần khởi tạo ở Phase 0:

| Service | Image | Port (Host:Container) | Ghi chú |
| :--- | :--- | :--- | :--- |
| `postgres` | `postgres:16-alpine` | `5432:5432` | Tạo sẵn 4 DB: `payment_db`, `core_db`, `notification_db`, `audit_db` (qua init script). |
| `redis` | `redis:7-alpine` | `6379:6379` | Dùng cho Redisson lock, rate limit, WS pub/sub. |
| `kafka` | `apache/kafka:3.8.0` | `9092:9092` | Chạy KRaft mode (single node cho local). |
| `kafka-ui` | `provectuslabs/kafka-ui:latest` | `8090:8080` | Xem topic, partition, consumer lag, DLT. |
| `minio` | `minio/minio:latest` | `9000:9000`, `9001:9001` | Console port `9001`. Tạo sẵn bucket `finflow-audit-worm`. |
| `prometheus` | `prom/prometheus:latest` | `9090:9090` | Scrape `/actuator/prometheus` từ 4 Spring Boot services. |
| `grafana` | `grafana/grafana:latest` | `3001:3000` | Dashboard theo dõi TPS, p99, HikariCP pool, Resilience4j. |

---

## 6. Database Schema cốt lõi (PostgreSQL)

### A. `payment_db` (Flyway `V1__init_payment_schema.sql`)
- `idempotency_key`: `(user_id, idem_key)` PK, `request_hash`, `status` (`IN_PROGRESS`, `COMPLETED`), `transfer_id`, `response_code`, `response_body`, `created_at`.
- `transfer`: `id` (ULID PK), `from_account`, `to_account`, `amount` `NUMERIC(19,2)`, `fee` `NUMERIC(19,2)`, `status` (`PROCESSING`, `PENDING_VERIFY`, `MANUAL_REVIEW`, `SUCCESS`, `FAILED`), `core_txn_id`, `next_check_at`, `check_attempts`, `version` (Optimistic Lock), `fail_code`, `created_at`, `updated_at`. Index `(status, next_check_at)`.
- `transfer_approval` (Maker-Checker): `id` (ULID PK), `maker_id`, `checker_id`, `from_account`, `to_account`, `amount`, `status` (`DRAFT`, `PENDING_APPROVAL`, `APPROVED`, `REJECTED`, `RETURNED`), `transfer_id`, `version`, `created_at`, `updated_at`.
- `outbox_event`: `id` (ULID PK), `aggregate_id`, `topic`, `event_key`, `event_type`, `payload` `JSONB`, `trace_id`, `status` (`NEW`, `SENT`), `created_at`. Index `(status, created_at)`.
- `recon_exception`: `id` (ULID PK), `recon_date`, `transfer_id`, `type` (`MISSING_AT_CORE`, `MISSING_AT_US`, `AMOUNT_MISMATCH`), `our_amount`, `core_amount`, `status` (`OPEN`, `INVESTIGATING`, `RESOLVED`), `created_at`. Unique `(recon_date, transfer_id, type)`.

### B. `core_db` (`mock-core-esb`)
- `core_account`: `account_no` PK, `owner_name`, `balance` `NUMERIC(19,2)`, `status`, `updated_at`. (Seed sẵn 5 tài khoản mẫu với số dư lớn).
- `core_ledger_entry`: `id` PK, `external_ref` `UNIQUE`, `core_txn_id`, `from_account`, `to_account`, `amount`, `status`, `created_at`.

### C. `notification_db` (`notification-service`)
- `notification_log`: `(event_id, channel)` PK, `status`, `sent_at`.
- `user_inbox`: `id` (ULID PK), `user_id`, `title`, `body`, `event_id`, `created_at`, `read_at`. Index `(user_id, id)`.

---

## 7. API Contracts chính (High-Level)

1. **`payment-service` (8081):**
   - `POST /api/v1/transfers` (Headers: `Idempotency-Key`, `X-User-Id`) → `200 OK` / `202 Accepted` / `409 Conflict` / `422 Unprocessable Entity` / `503 Service Unavailable`.
   - `GET /api/v1/transfers/{id}` & `GET /api/v1/transfers/{id}/xray` (trả về timeline toàn bộ luồng).
   - `POST /api/v1/approvals` (Maker tạo lệnh > 50M VND) & `POST /api/v1/approvals/{id}/approve` (Checker duyệt).
   - `POST /api/v1/reconciliation/run` (Trigger Spring Batch T+0 thủ công để demo).
2. **`mock-core-esb` (8082):**
   - `POST /core/transfers` (Header: `X-External-Ref`) — Thực thi bút toán kép ACID.
   - `GET /core/transfers?ref={externalRef}` — API Inquiry cho Reconciler.
   - `GET /core/statements?date={yyyy-MM-dd}` — Xuất sao kê cuối ngày cho Spring Batch.
   - `POST /chaos/config` — Bật/tắt chế độ lỗi (`mode`: `NORMAL` | `HIGH_LATENCY` | `TIMEOUT_AFTER_DEBIT` | `CORE_DOWN`, `delayMs`).
3. **`audit-service` (8084):**
   - `GET /api/v1/audit/chain` — Xem danh sách bản ghi kèm `prevHash`, `hash`.
   - `POST /api/v1/audit/verify` — Chạy Verifier đọc MinIO tính lại toàn bộ chuỗi SHA-256.

---

## 8. Lộ trình thực thi cho AI Agent (Execution Phases)

### 👉 PHASE 0: Scaffolding & Infrastructure Setup (THỰC HIỆN NGAY BÂY GIỜ)
*Nhiệm vụ đầu tiên cho AI Agent khi đọc tài liệu này:*
1. Tạo toàn bộ cấu trúc thư mục Monorepo như Mục 3.
2. Tạo bộ file `.agent/rules/` (3 file) và `.agent/skills/` (4 file) bám sát Mục 4.
3. Tạo `infra/docker-compose.yml` + script init 4 database PostgreSQL + cấu hình `prometheus.yml` cơ bản.
4. Khởi tạo skeleton Maven/Gradle (Spring Boot 3.4, Java 21, Actuator, Prometheus, Flyway) cho 4 services trong `services/` với endpoint `/actuator/health` chạy được.
5. Tạo file `README.md` và `docs/AI_COLLABORATION_LOG.md` khung mẫu.
6. **Dừng lại và xác nhận** với user sau khi `docker compose up -d` chạy xanh và 4 services build thành công.

### Phase 1: Synchronous Plane & Mock Core Chaos
- Implement `mock-core-esb` (ACID ledger + Chaos Control API) và `payment-service` (Idempotency, Redisson lock, TX1/TX2, Resilience4j CircuitBreaker + Bulkhead).

### Phase 2: Reconciler (`SKIP LOCKED`) & Maker-Checker
- Implement Reconciler worker quét `PENDING_VERIFY` / `PROCESSING` với backoff + luồng duyệt 4 mắt (`checker != maker`, Redisson lock).

### Phase 3: Asynchronous Plane (Outbox, Kafka, Notification, Audit, EOD Batch)
- Implement Outbox Relay poller, `notification-service` (WS + Inbox + SMS/Email mock + DLT), `audit-service` (SHA-256 Hash Chain -> MinIO + Verifier), và Spring Batch đối soát T+0.

### Phase 4: Frontend — Fintech Command Center
- Dựng giao diện 4 tab: Transfer & Maker-Checker Studio (có nút bắn 5x Duplicate Requests), Chaos Panel, Transaction X-Ray, Audit Verifier & EOD Reconciliation.

### Phase 5: Verification, Load Testing & Showcase
- Viết Testcontainers integration tests, k6 load test scripts, chụp biểu đồ Grafana, hoàn thiện `docs/SYSTEM_DESIGN.md` và quay Video Demo 5–7 phút.