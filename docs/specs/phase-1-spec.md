# Phase 1 — Synchronous Transfer Plane (`mock-core-esb` + `payment-service`)

> **Trạng thái:** Draft — Chờ phê duyệt trước khi triển khai code  
> **Nguồn tham chiếu:** [00-master-blueprint.md](00-master-blueprint.md), [.agent/rules/01-architecture-principles.md](../../.agent/rules/01-architecture-principles.md), [.agent/rules/02-spring-boot-conventions.md](../../.agent/rules/02-spring-boot-conventions.md)

---

## 1. Context & Goal

Phase 1 xây dựng **Synchronous Plane (Đường đi của tiền)** cho FinFlow Engine, bao gồm hai microservice độc lập:

1. **`mock-core-esb` (Port `8082`, DB `core_db`):**
   - Mô phỏng hệ thống Core Banking / ESB với sổ cái kép ACID (`core_account`, `core_ledger_entry`).
   - Đảm bảo **Source of Truth** tuyệt đối về số dư: khóa 2 tài khoản theo thứ tự `account_no` tăng dần để triệt tiêu deadlock, trừ tiền có điều kiện `balance >= amount`, và dedupe theo `X-External-Ref`.
   - Cung cấp **Chaos Control API** (`POST /chaos/config`) để tiêm lỗi có kiểm soát (`NORMAL`, `HIGH_LATENCY`, `TIMEOUT_AFTER_DEBIT`, `CORE_DOWN`).
   - Cung cấp API truy vấn giao dịch (`GET /core/transfers?ref={externalRef}`) phục vụ Reconciler (Phase 2) và Transaction X-Ray.

2. **`payment-service` (Port `8081`, DB `payment_db`):**
   - Tiếp nhận lệnh chuyển tiền nội bộ `POST /api/v1/transfers` với cơ chế Idempotency (`Idempotency-Key` UUID v4 + `request_hash` SHA-256).
   - Giảm tranh chấp tài khoản nguồn bằng Redisson distributed lock (ngoài DB transaction).
   - Tách ngắn DB transaction thành **`TX1`** và **`TX2`**, tuyệt đối không giữ kết nối DB trong khi gọi HTTP sang `mock-core-esb`.
   - Bảo vệ Core bằng **Resilience4j** (`CircuitBreaker` + `Bulkhead`) và HTTP timeout tường minh; phân biệt rõ lỗi chưa gửi (`503` → `FAILED`) với lỗi không chắc chắn sau khi gửi (`202` → `PENDING_VERIFY`).
   - Ghi sẵn bản ghi `outbox_event` (trạng thái `NEW`) trong cùng transaction để Phase 3 (Outbox Relay) đẩy sang Kafka.

### Phạm vi ngoài Phase 1 (Out of Scope)
- **Phase 2:** Reconciler worker (`FOR UPDATE SKIP LOCKED`) quét `PENDING_VERIFY` / stale `PROCESSING`, và luồng duyệt 4 mắt Maker-Checker (`transfer_approval`). *(Tuy nhiên, Phase 1 đã tạo sẵn các cột `next_check_at`, `check_attempts`, trạng thái `PENDING_VERIFY`, và API `GET /core/transfers?ref=...` để Phase 2 nối vào ngay mà không phải sửa schema cốt lõi.)*
- **Phase 3:** Outbox Relay poller, Kafka consumers (`notification-service`, `audit-service`), EOD Batch (`GET /core/statements`, `recon_exception`).
- **Phase 4:** Frontend Fintech Command Center UI.

---

## 2. Rules Touched (from `01-architecture-principles.md`)

| Rule | Áp dụng cụ thể trong Phase 1 |
| :--- | :--- |
| **1. Core is Source of Truth** | `payment-service` dùng Redisson `RLock` theo `fromAccount` chỉ để giảm contention. `mock-core-esb` luôn chốt cuối bằng `SELECT ... FOR UPDATE` theo thứ tự `account_no` tăng dần + `UPDATE core_account SET balance = balance - :amt WHERE account_no = :from AND balance >= :amt`. |
| **2. Short DB Transactions (TX1 / TX2)** | `TX1` tạo `idempotency_key(IN_PROGRESS)` + `transfer(PROCESSING)` + `outbox_event(TRANSFER_INITIATED)` rồi commit ngay. Gọi `RestClient` sang `mock-core-esb` nằm **hoàn toàn ngoài** `@Transactional`. `TX2` cập nhật trạng thái cuối + `idempotency_key` + `outbox_event`. |
| **3. Timeout ≠ Failed** | `CallNotPermittedException` / `BulkheadFullException` → `FAILED`, trả `503` + `Retry-After`. `ResourceAccessException` / `SocketTimeoutException` / I/O error sau khi gửi → `PENDING_VERIFY`, trả `202 Accepted` kèm `transferId`. |
| **4. Idempotency at Every Layer** | `payment-service` khóa theo `PK (user_id, idem_key)` + kiểm tra `request_hash` (SHA-256). Trùng key khác payload → `422`; đang xử lý → `409`; đã hoàn tất → replay response cũ. `mock-core-esb` dedupe theo `UNIQUE(external_ref)` (= `transferId`). |
| **5. Money & ID Types** | Toàn bộ số tiền dùng `BigDecimal` (`RoundingMode.HALF_UP`, scale 2) và PostgreSQL `NUMERIC(19,2)`. `transfer.id`, `outbox_event.id`, `core_ledger_entry.id` dùng **ULID** (`CHAR(26)` via `ulid-creator`). |
| **6. Transactional Outbox** | Không gọi `KafkaTemplate.send()`. `TX1` và `TX2` chỉ `INSERT` vào `outbox_event` với `status = 'NEW'`, `event_key = transferId`. |
| **7. PII Masking & API Hygiene** | Che số tài khoản dạng `****1234` (giữ 4 ký tự cuối) trong toàn bộ log. Controller chỉ dùng Java `record` DTO, không bao giờ expose JPA Entity. Lỗi trả về chuẩn RFC 9457 `ProblemDetail` có trường `code`. |
| **8. State-Machine Integrity** | Mọi chuyển trạng thái `transfer` kiểm tra `TransferStatus.canTransitionTo()` và thực thi conditional `UPDATE ... WHERE id = :id AND status = :expected AND version = :version`. |
| **Retry Policy** | Cấm `@Retry` trên `POST /api/v1/transfers` và `POST /core/transfers`. Chỉ cho phép `@Retry` trên `GET /core/transfers?ref=...` (sử dụng ở Phase 2). |
| **Observability & Boundaries** | Propagate W3C `traceparent` từ `payment-service` sang `mock-core-esb`, lưu `trace_id` vào `outbox_event`. Hai service tuyệt đối không truy cập chéo DB của nhau. |

---

## 3. API Contract

### 3.1. `mock-core-esb` (Port `8082`)

#### A. `POST /core/transfers` — Thực thi bút toán kép ACID
- **Headers:**
  - `X-External-Ref` *(required)*: ULID 26 ký tự (`transferId` từ `payment-service`).
  - `traceparent` *(optional)*: W3C Trace Context.
- **Request JSON:**
```json
{
  "fromAccount": "1000000001",
  "toAccount": "1000000002",
  "amount": 1500000.00,
  "currency": "VND",
  "description": "Chuyen tien noi bo"
}
```
- **Validation:** `fromAccount` & `toAccount` non-blank và khác nhau; `amount > 0` (tối đa 2 chữ số thập phân); `currency = "VND"`.
- **Response `200 OK`** (cho cả lần thực thi đầu tiên và lần replay cùng `X-External-Ref` với payload khớp):
```json
{
  "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
  "externalRef": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
  "fromAccount": "1000000001",
  "toAccount": "1000000002",
  "amount": 1500000.00,
  "currency": "VND",
  "status": "POSTED",
  "processedAt": "2026-12-06T04:30:01.123Z",
  "idempotentReplay": false
}
```
- **Error Responses (RFC 9457 `ProblemDetail`):**

| HTTP Status | `code` | Điều kiện |
| :--- | :--- | :--- |
| `400 Bad Request` | `VALIDATION_ERROR` | Thiếu `X-External-Ref`, `amount <= 0`, `fromAccount == toAccount`, sai định dạng. |
| `404 Not Found` | `CORE_ACCOUNT_NOT_FOUND` | `fromAccount` hoặc `toAccount` không tồn tại trong `core_account`. |
| `422 Unprocessable Entity` | `CORE_INSUFFICIENT_FUNDS` | `core_account.balance < amount` tại thời điểm trừ tiền. |
| `422 Unprocessable Entity` | `CORE_ACCOUNT_INACTIVE` | Một trong hai tài khoản không ở trạng thái `ACTIVE` (VD: `FROZEN`, `CLOSED`). |
| `422 Unprocessable Entity` | `CORE_EXTERNAL_REF_CONFLICT` | `X-External-Ref` đã tồn tại nhưng khác `(fromAccount, toAccount, amount)`. |
| `503 Service Unavailable` | `CORE_SYSTEM_UNAVAILABLE` | Chaos mode đang là `CORE_DOWN` (không đụng vào DB). |

#### B. `GET /core/transfers?ref={externalRef}` — Truy vấn trạng thái giao dịch tại Core
- **Query Param:** `ref` *(required)* — `external_ref` (= `transferId`).
- **Response `200 OK`:** Cùng cấu trúc JSON như `POST /core/transfers` (không cần `idempotentReplay`).
- **Response `404 Not Found`:** `ProblemDetail` với `code = "CORE_TXN_NOT_FOUND"`.
- **Lưu ý Chaos:** Khi Chaos mode là `CORE_DOWN`, trả `503`. Khi là `TIMEOUT_AFTER_DEBIT`, endpoint `GET` **không** bị delay sau commit (chỉ áp dụng cho lệnh ghi `POST /core/transfers`) để Reconciler hoặc kiểm thử có thể inquiry xác nhận tiền đã trừ.

#### C. `GET /core/accounts` & `GET /core/accounts/{accountNo}` — Tra cứu tài khoản Core (hỗ trợ kiểm thử & UI)
- **Response `200 OK`** (`GET /core/accounts/{accountNo}`):
```json
{
  "accountNo": "1000000001",
  "ownerName": "Nguyen Van A",
  "balance": 500000000.00,
  "currency": "VND",
  "status": "ACTIVE",
  "updatedAt": "2026-12-06T04:30:01.123Z"
}
```
- **Response `404 Not Found`:** `code = "CORE_ACCOUNT_NOT_FOUND"`.

#### D. `GET /chaos/config` & `POST /chaos/config` — Điều khiển tiêm lỗi
- **Request JSON (`POST /chaos/config`):**
```json
{
  "mode": "TIMEOUT_AFTER_DEBIT",
  "delayMs": 5000
}
```
- **Các chế độ `mode` hỗ trợ:**
  - `NORMAL`: Không tiêm lỗi, `delayMs = 0`.
  - `HIGH_LATENCY`: Ngủ `delayMs` **trước** khi thực thi bút toán, rồi xử lý bình thường.
  - `TIMEOUT_AFTER_DEBIT`: Thực thi và **COMMIT** bút toán ACID vào `core_db` trước, **sau đó** mới ngủ `delayMs` (mặc định `5000ms` > read timeout `3000ms` của `payment-service`) rồi mới trả HTTP `200` — khiến `payment-service` bị `SocketTimeoutException` dù tiền đã trừ tại Core.
  - `CORE_DOWN`: Trả ngay `503 Service Unavailable` (`CORE_SYSTEM_UNAVAILABLE`), không thực hiện bất kỳ thay đổi DB nào.
- **Validation:** `delayMs` nằm trong `[0, 60000]`. Trạng thái Chaos lưu in-memory (`AtomicReference<ChaosConfig>`), thread-safe, mặc định khi khởi động là `NORMAL`.
- **Response `200 OK`:** Trả về cấu hình hiện hành (`mode`, `delayMs`, `updatedAt`).

---

### 3.2. `payment-service` (Port `8081`)

#### A. `POST /api/v1/transfers` — Khởi tạo lệnh chuyển tiền đồng bộ
- **Headers:**
  - `Idempotency-Key` *(required)*: UUID v4 chuẩn (regex version 4).
  - `X-User-Id` *(required)*: Định danh người dùng gọi API (non-blank, tối đa 64 ký tự).
  - `traceparent` *(optional)*: W3C Trace Context.
- **Request JSON:**
```json
{
  "fromAccount": "1000000001",
  "toAccount": "1000000002",
  "amount": 1500000.00,
  "currency": "VND",
  "description": "Thanh toan hoa don"
}
```
- **Validation:**
  - `Idempotency-Key` phải là UUID v4 hợp lệ.
  - `X-User-Id` không được trống.
  - `fromAccount`, `toAccount`: non-blank, `fromAccount != toAccount`, độ dài 6–32 ký tự số/chữ.
  - `amount`: `> 0`, tối đa 17 chữ số phần nguyên, tối đa 2 chữ số thập phân (`@Digits(integer = 17, fraction = 2)`).
  - `currency`: mặc định `"VND"` (nếu truyền thì phải là `"VND"`).
  - `description`: tối đa 255 ký tự.
- **Tính `request_hash`:** SHA-256 (hex 64 ký tự) của chuỗi canonical: `fromAccount + "|" + toAccount + "|" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString() + "|" + currency + "|" + Objects.toString(description, "")`.

- **Response `200 OK` (Transfer `SUCCESS` hoặc Idempotent Replay của `200`):**
  - Header bổ sung khi replay: `X-Idempotent-Replayed: true`.
```json
{
  "transferId": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
  "status": "SUCCESS",
  "fromAccount": "1000000001",
  "toAccount": "1000000002",
  "amount": 1500000.00,
  "fee": 0.00,
  "currency": "VND",
  "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
  "createdAt": "2026-12-06T04:30:00.900Z",
  "updatedAt": "2026-12-06T04:30:01.180Z"
}
```

- **Response `202 Accepted` (Transfer `PENDING_VERIFY` — Timeout / I/O error sau khi gửi sang Core):**
```json
{
  "transferId": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
  "status": "PENDING_VERIFY",
  "fromAccount": "1000000001",
  "toAccount": "1000000002",
  "amount": 1500000.00,
  "fee": 0.00,
  "currency": "VND",
  "coreTxnId": null,
  "message": "Transfer outcome is being verified with Core Banking. Poll GET /api/v1/transfers/{id} for final status.",
  "createdAt": "2026-12-06T04:30:00.900Z",
  "updatedAt": "2026-12-06T04:30:03.920Z"
}
```

- **Error Responses (RFC 9457 `ProblemDetail`):**
```json
{
  "type": "https://finflow.io/problems/idempotency-key-reused",
  "title": "Idempotency Key Reused With Different Payload",
  "status": 422,
  "detail": "Idempotency-Key was already used for a different transfer request.",
  "code": "IDEMPOTENCY_KEY_REUSED",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

| HTTP Status | `code` | Extra Headers | Mô tả |
| :--- | :--- | :--- | :--- |
| `400 Bad Request` | `VALIDATION_ERROR` | — | Thiếu/sai header (`Idempotency-Key` không phải UUID v4, thiếu `X-User-Id`) hoặc body không hợp lệ. |
| `409 Conflict` | `IDEMPOTENCY_IN_PROGRESS` | `Retry-After: 2` | Request cùng `(user_id, idem_key)` và cùng `request_hash` đang được xử lý song song. |
| `409 Conflict` | `ACCOUNT_LOCK_CONTENTION` | `Retry-After: 1` | Không lấy được Redisson lock cho `fromAccount` trong thời gian chờ (`waitTime`). |
| `422 Unprocessable Entity` | `IDEMPOTENCY_KEY_REUSED` | — | Trùng `(user_id, idem_key)` nhưng khác `request_hash`. |
| `422 Unprocessable Entity` | `INSUFFICIENT_FUNDS` | — | Core từ chối do không đủ số dư. Transfer → `FAILED`. |
| `422 Unprocessable Entity` | `ACCOUNT_NOT_FOUND` | — | Core báo tài khoản nguồn/đích không tồn tại. Transfer → `FAILED`. |
| `422 Unprocessable Entity` | `ACCOUNT_INACTIVE` | — | Core báo tài khoản bị khóa/đóng. Transfer → `FAILED`. |
| `503 Service Unavailable` | `CORE_CIRCUIT_OPEN` | `Retry-After: 10` | Resilience4j CircuitBreaker đang `OPEN` (chưa gửi sang Core). Transfer → `FAILED`. |
| `503 Service Unavailable` | `CORE_BULKHEAD_FULL` | `Retry-After: 5` | Resilience4j Bulkhead đã đầy (chưa gửi sang Core). Transfer → `FAILED`. |
| `503 Service Unavailable` | `CORE_UNAVAILABLE` | `Retry-After: 10` | Core trả về `503` tường minh hoặc từ chối kết nối (`ConnectException` trước khi gửi). Transfer → `FAILED`. |

#### B. `GET /api/v1/transfers/{id}` — Tra cứu chi tiết giao dịch
- **Path Param:** `id` — ULID 26 ký tự.
- **Response `200 OK`:** Trả về `TransferResponse` (gồm `transferId`, `status`, `fromAccount`, `toAccount`, `amount`, `fee`, `currency`, `coreTxnId`, `failCode`, `checkAttempts`, `createdAt`, `updatedAt`).
- **Response `404 Not Found`:** `code = "TRANSFER_NOT_FOUND"`.

#### C. `GET /api/v1/transfers/{id}/xray` — Transaction X-Ray (bản Phase 1)
- Trả về bức tranh kiểm tra nội bộ từ `payment_db`: thông tin `transfer`, metadata `idempotency_key` (`status`, `responseCode`), và danh sách `outbox_event` đã phát sinh (`id`, `topic`, `eventType`, `status`, `traceId`, `createdAt`).
- *(Phase 2–4 sẽ mở rộng thêm timeline từ Reconciler, Notification và Audit Hash Chain.)*

---

## 4. Data Model (Flyway DDL, Indexes, Constraints)

### 4.1. `core_db` (`mock-core-esb`)

#### `V1__init_core_schema.sql`
```sql
CREATE TABLE core_account (
    account_no  VARCHAR(32)    PRIMARY KEY,
    owner_name  VARCHAR(128)   NOT NULL,
    balance     NUMERIC(19, 2) NOT NULL CHECK (balance >= 0),
    currency    CHAR(3)        NOT NULL DEFAULT 'VND',
    status      VARCHAR(16)    NOT NULL DEFAULT 'ACTIVE'
                               CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    version     BIGINT         NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE TABLE core_ledger_entry (
    id           CHAR(26)       PRIMARY KEY,
    external_ref CHAR(26)       NOT NULL UNIQUE,
    core_txn_id  VARCHAR(64)    NOT NULL UNIQUE,
    from_account VARCHAR(32)    NOT NULL REFERENCES core_account (account_no),
    to_account   VARCHAR(32)    NOT NULL REFERENCES core_account (account_no),
    amount       NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    currency     CHAR(3)        NOT NULL DEFAULT 'VND',
    description  VARCHAR(255),
    status       VARCHAR(16)    NOT NULL DEFAULT 'POSTED'
                                CHECK (status IN ('POSTED', 'REVERSED')),
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT chk_core_ledger_distinct_accounts CHECK (from_account <> to_account)
);

CREATE INDEX idx_core_ledger_from_created ON core_ledger_entry (from_account, created_at DESC);
CREATE INDEX idx_core_ledger_to_created   ON core_ledger_entry (to_account, created_at DESC);
CREATE INDEX idx_core_ledger_created_at   ON core_ledger_entry (created_at);
```

#### `V2__seed_core_accounts.sql`
Seed sẵn 5 tài khoản mẫu hoạt động (số dư lớn phục vụ demo & load test) và 1 tài khoản bị đóng băng để test negative case:
- `1000000001` — `Nguyen Van A` — `500,000,000.00 VND` (`ACTIVE`)
- `1000000002` — `Tran Thi B` — `500,000,000.00 VND` (`ACTIVE`)
- `1000000003` — `Le Van C` — `200,000,000.00 VND` (`ACTIVE`)
- `1000000004` — `Pham Thi D` — `100,000,000.00 VND` (`ACTIVE`)
- `1000000005` — `Hoang Van E` — `50,000,000.00 VND` (`ACTIVE`)
- `1000000099` — `Frozen Test Account` — `10,000,000.00 VND` (`FROZEN`)

### 4.2. `payment_db` (`payment-service`)

#### `V1__init_payment_schema.sql`
*(Chỉ tạo các bảng phục vụ Phase 1; bảng `transfer_approval` và `recon_exception` sẽ được thêm bằng `V2__...` và `V3__...` ở Phase 2 & 3.)*

```sql
CREATE TABLE idempotency_key (
    user_id       VARCHAR(64) NOT NULL,
    idem_key      UUID        NOT NULL,
    request_hash  CHAR(64)    NOT NULL,
    status        VARCHAR(16) NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    transfer_id   CHAR(26),
    response_code INT,
    response_body JSONB,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, idem_key)
);

CREATE TABLE transfer (
    id             CHAR(26)       PRIMARY KEY,
    user_id        VARCHAR(64)    NOT NULL,
    idem_key       UUID           NOT NULL,
    from_account   VARCHAR(32)    NOT NULL,
    to_account     VARCHAR(32)    NOT NULL,
    amount         NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    fee            NUMERIC(19, 2) NOT NULL DEFAULT 0.00 CHECK (fee >= 0),
    currency       CHAR(3)        NOT NULL DEFAULT 'VND',
    description    VARCHAR(255),
    status         VARCHAR(24)    NOT NULL CHECK (status IN (
                       'PROCESSING', 'PENDING_VERIFY', 'MANUAL_REVIEW', 'SUCCESS', 'FAILED'
                   )),
    core_txn_id    VARCHAR(64),
    fail_code      VARCHAR(64),
    next_check_at  TIMESTAMPTZ,
    check_attempts INT            NOT NULL DEFAULT 0,
    version        BIGINT         NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT chk_transfer_distinct_accounts CHECK (from_account <> to_account),
    CONSTRAINT uq_transfer_user_idem UNIQUE (user_id, idem_key)
);

CREATE INDEX idx_transfer_reconcile ON transfer (status, next_check_at)
    WHERE status IN ('PROCESSING', 'PENDING_VERIFY');
CREATE INDEX idx_transfer_from_created ON transfer (from_account, created_at DESC);

CREATE TABLE outbox_event (
    id           CHAR(26)    PRIMARY KEY,
    aggregate_id CHAR(26)    NOT NULL,
    topic        VARCHAR(64) NOT NULL,
    event_key    VARCHAR(64) NOT NULL,
    event_type   VARCHAR(64) NOT NULL,
    payload      JSONB       NOT NULL,
    trace_id     VARCHAR(64),
    status       VARCHAR(16) NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'SENT')),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at      TIMESTAMPTZ
);

CREATE INDEX idx_outbox_pending ON outbox_event (status, created_at)
    WHERE status = 'NEW';
CREATE INDEX idx_outbox_aggregate ON outbox_event (aggregate_id, created_at);
```

---

## 5. Transaction Boundaries (TX1 / TX2) & Concurrency Control

### 5.1. Ranh giới Transaction cho `POST /api/v1/transfers`
Tuyệt đối **KHÔNG** bọc `@Transactional` quanh lời gọi HTTP sang `mock-core-esb`. Luồng điều phối (`TransferOrchestrationService`, không gắn `@Transactional`) chạy theo 4 bước tuần tự:

1. **Bước 0 — Acquire Redisson Lock (ngoài DB transaction):**
   - Lock key: `finflow:lock:account:{fromAccount}`.
   - Dùng `RLock.tryLock(waitTime = 2s, leaseTime = 15s, TimeUnit.SECONDS)` (không dùng `synchronized` để tránh virtual-thread pinning).
   - Nếu không lấy được lock trong 2s → trả `409 Conflict` (`ACCOUNT_LOCK_CONTENTION`).
   - Nếu Redis gặp sự cố tạm thời (không kết nối được): log cảnh báo `WARN` và **vẫn tiếp tục** (fail-open cho lock giảm contention) vì `mock-core-esb` mới là Source of Truth đảm bảo tính đúng đắn số dư.
   - Luôn `unlock()` trong khối `finally` (chỉ khi `lock.isHeldByCurrentThread()`).

2. **Bước 1 — `TX1` (`@Transactional`, `TransferTxService.beginTransfer`):**
   - Thực hiện `INSERT INTO idempotency_key (user_id, idem_key, request_hash, status, ...) VALUES (...) ON CONFLICT (user_id, idem_key) DO NOTHING`.
   - Nếu `rowsAffected == 0` (key đã tồn tại): đọc bản ghi hiện có:
     - `existing.requestHash != incoming.requestHash` → ném `IdempotencyKeyReusedException` (`422`).
     - `existing.status == IN_PROGRESS` → ném `IdempotencyInProgressException` (`409`).
     - `existing.status == COMPLETED` → trả về ngay kết quả đã lưu (`response_code`, `response_body`, kèm flag `replayed = true`), bỏ qua Bước 2 & 3.
   - Nếu `rowsAffected == 1`:
     - Sinh `transferId` (ULID).
     - `INSERT INTO transfer` với `status = 'PROCESSING'`, `version = 0`, `next_check_at = now() + 30s` *(cột `next_check_at` đảm bảo nếu tiến trình crash giữa TX1 và TX2, Reconciler ở Phase 2 sẽ phát hiện bản ghi `PROCESSING` quá hạn và tự đi đối chiếu với Core)*.
     - Cập nhật `idempotency_key.transfer_id = transferId`.
     - `INSERT INTO outbox_event` (`topic = 'transfer.events'`, `event_type = 'TRANSFER_INITIATED'`).
   - **Commit `TX1`** → trả DB connection ngay lập tức về HikariCP pool.

3. **Bước 2 — Gọi `mock-core-esb` (KHÔNG có `@Transactional`):**
   - Gọi `POST {coreBaseUrl}/core/transfers` bằng Spring `RestClient` (chạy trên Virtual Threads).
   - Timeout tường minh trên HTTP client: `connectTimeout = 1000ms`, `readTimeout = 3000ms`.
   - Header gửi đi: `X-External-Ref: {transferId}`, `traceparent` (tự động propagate bởi Micrometer Tracing / Observation).
   - Thứ tự bọc Resilience4j (từ ngoài vào trong): **Bulkhead → CircuitBreaker → RestClient**. **Tuyệt đối không dùng `@Retry`.**
   - Cấu hình Resilience4j đề xuất (có thể override qua `application.yml`):
     - **Bulkhead (`coreTransfer`):** `maxConcurrentCalls = 20`, `maxWaitDuration = 500ms`.
     - **CircuitBreaker (`coreTransfer`):** `slidingWindowType = COUNT_BASED`, `slidingWindowSize = 10`, `minimumNumberOfCalls = 5`, `failureRateThreshold = 50`, `waitDurationInOpenState = 10s`, `permittedNumberOfCallsInHalfOpenState = 3`.
     - **Phân loại ngoại lệ CircuitBreaker:**
       - `recordExceptions`: `CoreUnavailableException` (HTTP 5xx, `ConnectException`), `CoreTimeoutException` (`SocketTimeoutException` / `ResourceAccessException`).
       - `ignoreExceptions`: `CoreBusinessRejectedException` (HTTP 400 / 404 / 422 từ Core — lỗi nghiệp vụ người dùng không được làm mở cầu dao).

4. **Bước 3 — `TX2` (`@Transactional`, `TransferTxService.finalizeTransfer`):**
   - Kiểm tra `TransferStatus.PROCESSING.canTransitionTo(targetStatus)` (ném `IllegalStateTransitionException` nếu vi phạm).
   - Thực thi conditional update với Optimistic Lock:
     ```sql
     UPDATE transfer
     SET status = :targetStatus,
         core_txn_id = :coreTxnId,
         fail_code = :failCode,
         next_check_at = :nextCheckAt,
         version = version + 1,
         updated_at = now()
     WHERE id = :transferId
       AND status = 'PROCESSING'
       AND version = :expectedVersion
     ```
     *(Nếu `updatedRows != 1`, ném `OptimisticLockingFailureException`.)*
   - Cập nhật `idempotency_key`: `status = 'COMPLETED'`, `response_code = :httpStatus`, `response_body = :responseJson`, `updated_at = now()`.
   - `INSERT INTO outbox_event`:
     - 1 bản ghi vào topic `transfer.events` (`TRANSFER_COMPLETED` | `TRANSFER_FAILED` | `TRANSFER_PENDING_VERIFY`).
     - 1 bản ghi vào topic `audit.events` (`TRANSFER_AUDIT_RECORD`).
   - **Commit `TX2`**.

### 5.2. Cơ chế ACID trong `mock-core-esb` (`POST /core/transfers`)
- Kiểm tra Chaos mode trước khi mở transaction:
  - Nếu `CORE_DOWN` → trả `503` ngay.
  - Nếu `HIGH_LATENCY` → `Thread.sleep(delayMs)` (trên Virtual Thread, không block OS thread) trước khi mở DB transaction.
- Bên trong 1 DB transaction ngắn (`@Transactional`):
  1. Kiểm tra `core_ledger_entry` theo `external_ref`:
     - Nếu đã tồn tại: kiểm tra `(from_account, to_account, amount)` có khớp không. Khớp → trả về `200 OK` (`idempotentReplay = true`). Không khớp → ném `422 CORE_EXTERNAL_REF_CONFLICT`.
  2. Khóa 2 tài khoản theo thứ tự `account_no` tăng dần để tránh deadlock:
     ```sql
     SELECT account_no, balance, status, version
     FROM core_account
     WHERE account_no IN (:firstAcc, :secondAcc)
     ORDER BY account_no ASC
     FOR UPDATE
     ```
     *(Với `firstAcc = min(from, to)`, `secondAcc = max(from, to)`.)*
  3. Xác thực đủ 2 tài khoản tồn tại (`404 CORE_ACCOUNT_NOT_FOUND`) và cả 2 đều `ACTIVE` (`422 CORE_ACCOUNT_INACTIVE`).
  4. Thực thi trừ tiền có điều kiện (chốt cuối Source of Truth):
     ```sql
     UPDATE core_account
     SET balance = balance - :amount, version = version + 1, updated_at = now()
     WHERE account_no = :fromAccount AND balance >= :amount
     ```
     Nếu `rowsUpdated == 0` → rollback, trả `422 CORE_INSUFFICIENT_FUNDS`.
  5. Cộng tiền tài khoản đích:
     ```sql
     UPDATE core_account
     SET balance = balance + :amount, version = version + 1, updated_at = now()
     WHERE account_no = :toAccount
     ```
  6. `INSERT INTO core_ledger_entry` (ULID `id`, `external_ref`, `core_txn_id`, `status = 'POSTED'`). Nếu xảy ra race condition trùng `UNIQUE(external_ref)` → bắt `DataIntegrityViolationException`, đọc lại bản ghi đã commit và trả về idempotent replay.
  7. **Commit transaction.**
- **Sau khi commit DB:** Nếu Chaos mode là `TIMEOUT_AFTER_DEBIT` → `Thread.sleep(delayMs)` rồi mới trả HTTP `200 OK`.

### 5.3. Xử lý khi Process Crash giữa `TX1` và `TX2`
- `TX1` đã commit nên `transfer` ở trạng thái `PROCESSING` (với `next_check_at = created_at + 30s`) và `idempotency_key` ở trạng thái `IN_PROGRESS` (đã gắn `transfer_id`).
- Nếu client retry ngay với cùng `Idempotency-Key` → nhận `409 Conflict` (`IDEMPOTENCY_IN_PROGRESS`), tránh gửi trùng lệnh mới sang Core.
- Sau 30s (`next_check_at <= now()`), Reconciler (Phase 2) quét các bản ghi `PROCESSING` quá hạn, gọi `GET /core/transfers?ref={transferId}`:
  - Core trả `200 POSTED` → cập nhật `transfer` → `SUCCESS`, `idempotency_key` → `COMPLETED (200)`, phát `outbox_event`.
  - Core trả `404` → cập nhật `transfer` → `FAILED` (`CRASH_RECOVERY_NOT_FOUND`), `idempotency_key` → `COMPLETED (503)`, phát `outbox_event`.

---

## 6. State Machine (`TransferStatus`)

| Trạng thái | Trạng thái kế tiếp hợp lệ (`canTransitionTo`) | Ai kích hoạt | Phase |
| :--- | :--- | :--- | :--- |
| `PROCESSING` | `SUCCESS`, `FAILED`, `PENDING_VERIFY` | `payment-service` (TX2) hoặc Reconciler (stale recovery) | Phase 1 / Phase 2 |
| `PENDING_VERIFY` | `SUCCESS`, `FAILED`, `MANUAL_REVIEW` | Reconciler worker (`SKIP LOCKED`) | Phase 2 |
| `MANUAL_REVIEW` | `SUCCESS`, `FAILED` | Operator / Admin sau đối soát thủ công | Phase 2 / 3 |
| `SUCCESS` | *(Terminal — không cho phép chuyển tiếp)* | — | — |
| `FAILED` | *(Terminal — không cho phép chuyển tiếp)* | — | — |

Mọi lời gọi chuyển trạng thái trái phép (VD: `SUCCESS → FAILED`, `FAILED → SUCCESS`, `PENDING_VERIFY → PROCESSING`) đều phải ném `IllegalStateTransitionException` trước khi chạy SQL.

---

## 7. Sequence Diagrams

### 7.1. Happy Path (`POST /api/v1/transfers` → `200 OK`)

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant P as payment-service (8081)
    participant R as Redis (Redisson)
    participant PDB as payment_db
    participant E as mock-core-esb (8082)
    participant CDB as core_db

    C->>P: POST /api/v1/transfers (Idempotency-Key, X-User-Id)
    P->>R: tryLock("finflow:lock:account:{from}", 2s, 15s)
    R-->>P: Lock acquired

    rect rgb(235, 245, 255)
        Note over P,PDB: TX1 (Short DB Transaction)
        P->>PDB: INSERT idempotency_key(IN_PROGRESS) ON CONFLICT DO NOTHING
        P->>PDB: INSERT transfer(PROCESSING, next_check_at=+30s)
        P->>PDB: INSERT outbox_event(TRANSFER_INITIATED, status=NEW)
        PDB-->>P: TX1 Committed (Connection released)
    end

    Note over P,E: Outside @Transactional — Bulkhead + CircuitBreaker (No Retry)
    P->>E: POST /core/transfers (X-External-Ref=transferId, traceparent)

    rect rgb(235, 255, 235)
        Note over E,CDB: Core ACID Transaction
        E->>CDB: SELECT core_account ORDER BY account_no ASC FOR UPDATE
        E->>CDB: UPDATE core_account SET balance = balance - amt WHERE account_no = from AND balance >= amt
        E->>CDB: UPDATE core_account SET balance = balance + amt WHERE account_no = to
        E->>CDB: INSERT core_ledger_entry(external_ref, core_txn_id, POSTED)
        CDB-->>E: Committed
    end

    E-->>P: 200 OK (coreTxnId, status=POSTED)

    rect rgb(235, 245, 255)
        Note over P,PDB: TX2 (Short DB Transaction)
        P->>PDB: UPDATE transfer SET status=SUCCESS, core_txn_id=..., version=version+1 WHERE id=? AND status=PROCESSING AND version=0
        P->>PDB: UPDATE idempotency_key SET status=COMPLETED, response_code=200, response_body=...
        P->>PDB: INSERT outbox_event(TRANSFER_COMPLETED) + outbox_event(TRANSFER_AUDIT_RECORD)
        PDB-->>P: TX2 Committed
    end

    P->>R: unlock("finflow:lock:account:{from}")
    P-->>C: 200 OK (TransferResponse)
```

### 7.2. Failure Path — `TIMEOUT_AFTER_DEBIT` (`202 Accepted` → `PENDING_VERIFY`)

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant P as payment-service (8081)
    participant PDB as payment_db
    participant E as mock-core-esb (8082)
    participant CDB as core_db

    Note over E: Chaos Config = TIMEOUT_AFTER_DEBIT (delayMs = 5000)
    C->>P: POST /api/v1/transfers (Idempotency-Key)
    P->>PDB: TX1: INSERT idempotency_key + transfer(PROCESSING) + outbox(INITIATED) → Commit

    P->>E: POST /core/transfers (X-External-Ref=transferId, readTimeout=3000ms)
    E->>CDB: ACID Debit + Credit + INSERT core_ledger_entry → COMMITTED!
    Note over E: Sleep 5000ms (after DB commit)

    P--xE: SocketTimeoutException after 3000ms
    Note over P: Timeout != Failed! Do NOT retry POST!

    rect rgb(255, 248, 225)
        Note over P,PDB: TX2 (Mark PENDING_VERIFY)
        P->>PDB: UPDATE transfer SET status=PENDING_VERIFY, next_check_at=now()+5s, version=version+1 WHERE status=PROCESSING AND version=0
        P->>PDB: UPDATE idempotency_key SET status=COMPLETED, response_code=202, response_body=...
        P->>PDB: INSERT outbox_event(TRANSFER_PENDING_VERIFY) + outbox_event(TRANSFER_AUDIT_RECORD)
        PDB-->>P: TX2 Committed
    end

    P-->>C: 202 Accepted (transferId, status=PENDING_VERIFY)
    Note over P,E: Phase 2 Reconciler will poll GET /core/transfers?ref={transferId} and transition PENDING_VERIFY -> SUCCESS
```

---

## 8. Failure-Mode Matrix

| Tình huống lỗi (Failure) | Cách phát hiện (Detection) | Phản ứng hệ thống (System Reaction) | Trạng thái cuối `transfer` | HTTP Response |
| :--- | :--- | :--- | :--- | :--- |
| **`TIMEOUT_AFTER_DEBIT`** (Core đã trừ tiền nhưng delay > 3s) | `SocketTimeoutException` / `ResourceAccessException` sau khi đã gửi request | Ghi nhận failure cho CircuitBreaker; TX2 chuyển `PENDING_VERIFY`, đặt `next_check_at = now() + 5s`, lưu outbox `TRANSFER_PENDING_VERIFY` | `PENDING_VERIFY` | `202 Accepted` (kèm `transferId`) |
| **`HIGH_LATENCY` < readTimeout** (VD: 1.5s) | Core phản hồi `200` trong ngưỡng 3s | Hoàn tất bình thường ở TX2; kết nối DB không bị giữ trong 1.5s chờ | `SUCCESS` | `200 OK` |
| **`HIGH_LATENCY` > readTimeout** (VD: 5s) | `SocketTimeoutException` sau 3s | Giống timeout sau gửi (không chắc Core đã nhận/xử lý chưa) → TX2 đặt `PENDING_VERIFY` | `PENDING_VERIFY` | `202 Accepted` |
| **`CORE_DOWN` (Core trả `503`)** | HTTP `503` từ `mock-core-esb` | Ghi nhận failure cho CircuitBreaker; TX2 đánh dấu `FAILED` (`fail_code = CORE_UNAVAILABLE`), lưu outbox `TRANSFER_FAILED` | `FAILED` | `503 Service Unavailable` + `Retry-After: 10` |
| **Connection Refused (Core sập tiến trình)** | `ConnectException` (chưa gửi được dữ liệu) | Ghi nhận failure cho CircuitBreaker; TX2 đánh dấu `FAILED` (`CORE_UNAVAILABLE`) | `FAILED` | `503 Service Unavailable` + `Retry-After: 10` |
| **Circuit Breaker `OPEN`** | `CallNotPermittedException` trước khi gọi HTTP | Không gọi Core; TX2 đánh dấu `FAILED` (`CORE_CIRCUIT_OPEN`) | `FAILED` | `503 Service Unavailable` + `Retry-After: 10` |
| **Bulkhead Full** | `BulkheadFullException` trước khi gọi HTTP | Không gọi Core; TX2 đánh dấu `FAILED` (`CORE_BULKHEAD_FULL`) | `FAILED` | `503 Service Unavailable` + `Retry-After: 5` |
| **Core từ chối nghiệp vụ (`422` / `404`)** | HTTP `422` (`INSUFFICIENT_FUNDS`, `ACCOUNT_INACTIVE`) hoặc `404` | **Bỏ qua** (không tính lỗi cho CircuitBreaker); TX2 đánh dấu `FAILED` với `fail_code` tương ứng | `FAILED` | `422 Unprocessable Entity` |
| **Trùng `Idempotency-Key`, cùng payload, đã xong** | `idempotency_key` đã tồn tại với `status = COMPLETED` và `request_hash` khớp | Không gọi Core, không tạo transfer mới; trả lại `(response_code, response_body)` đã lưu | *(Không đổi)* | Stored status + `X-Idempotent-Replayed: true` |
| **Trùng `Idempotency-Key`, khác payload** | `idempotency_key` tồn tại nhưng `request_hash` khác | Từ chối ngay ở TX1, không đụng `transfer` hay Core | *(Không tạo)* | `422 Unprocessable Entity` (`IDEMPOTENCY_KEY_REUSED`) |
| **Trùng `Idempotency-Key`, đang chạy song song** | `idempotency_key` tồn tại với `status = IN_PROGRESS` | Từ chối ngay ở TX1 | *(Request gốc vẫn `PROCESSING`)* | `409 Conflict` (`IDEMPOTENCY_IN_PROGRESS`) |
| **Nhiều request khác key từ cùng `fromAccount`** | Redisson `tryLock` tuần tự hóa; nếu hết `waitTime` → `409`. Nếu cùng vào Core → `FOR UPDATE` + `balance >= amt` | Chống race condition, số dư không bao giờ âm | Từng lệnh `SUCCESS` hoặc `FAILED` | `200` / `409` / `422` |
| **Chuyển chéo song song `A→B` và `B→A`** | Core khóa `ORDER BY account_no ASC FOR UPDATE` | Không bao giờ xảy ra PostgreSQL deadlock; tổng số dư `A + B` bảo toàn | `SUCCESS` | `200 OK` |
| **Crash tiến trình giữa TX1 và TX2** | `transfer` kẹt ở `PROCESSING` quá `next_check_at` (+30s) | Request retry cùng key nhận `409`; Phase 2 Reconciler gọi `GET /core/transfers?ref={id}` để chốt trạng thái | `PROCESSING` → *(Reconciler chốt)* | Client mất kết nối / retry nhận `409` |
| **Core nhận trùng `X-External-Ref`** | `UNIQUE(external_ref)` trong `core_ledger_entry` | Core không trừ tiền lần 2; trả lại `coreTxnId` cũ (`idempotentReplay = true`) | `POSTED` (chỉ 1 bút toán) | `200 OK` |

---

## 9. Events (Transactional Outbox)

Trong Phase 1, `payment-service` ghi bản ghi vào bảng `outbox_event` với `status = 'NEW'` trong cùng DB transaction (`TX1` và `TX2`). Phase 3 sẽ bổ sung Outbox Relay đọc bảng này và phát lên Kafka.

### 9.1. Danh sách Event

| Topic | Kafka Key (`event_key`) | `event_type` | Phát sinh tại |
| :--- | :--- | :--- | :--- |
| `transfer.events` | `transferId` | `TRANSFER_INITIATED` | `TX1` |
| `transfer.events` | `transferId` | `TRANSFER_COMPLETED` | `TX2` (`SUCCESS`) |
| `transfer.events` | `transferId` | `TRANSFER_FAILED` | `TX2` (`FAILED`) |
| `transfer.events` | `transferId` | `TRANSFER_PENDING_VERIFY` | `TX2` (`PENDING_VERIFY`) |
| `audit.events` | `transferId` | `TRANSFER_AUDIT_RECORD` | `TX2` (mọi kết quả) |

### 9.2. Payload Schema (`outbox_event.payload` — JSONB)

#### `transfer.events`
```json
{
  "eventId": "01JEX5K9T0Z9Y8X7W6V5U4T3S2",
  "eventType": "TRANSFER_COMPLETED",
  "occurredAt": "2026-12-06T04:30:01.180Z",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "transferId": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
  "userId": "user-001",
  "fromAccountMasked": "****0001",
  "toAccountMasked": "****0002",
  "amount": 1500000.00,
  "fee": 0.00,
  "currency": "VND",
  "status": "SUCCESS",
  "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
  "failCode": null
}
```

#### `audit.events`
```json
{
  "eventId": "01JEX5K9T1A1B2C3D4E5F6G7H8",
  "eventType": "TRANSFER_AUDIT_RECORD",
  "occurredAt": "2026-12-06T04:30:01.181Z",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "actorId": "user-001",
  "aggregateType": "TRANSFER",
  "aggregateId": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
  "action": "TRANSFER_FINALIZED",
  "fromStatus": "PROCESSING",
  "toStatus": "SUCCESS",
  "amount": 1500000.00,
  "currency": "VND",
  "fromAccountMasked": "****0001",
  "toAccountMasked": "****0002",
  "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
  "failCode": null
}
```
> **Lưu ý PII:** Payload outbox dùng `fromAccountMasked` / `toAccountMasked` (`****1234`) để tránh rò rỉ số tài khoản đầy đủ vào notification, audit log hay Kafka UI.

---

## 10. Observability

### 10.1. Metrics (Micrometer → `/actuator/prometheus`)
- **Custom business metrics (`payment-service`):**
  - `finflow.transfer.total` (Counter, tags: `status` = `SUCCESS|FAILED|PENDING_VERIFY`, `fail_code` = `NONE|INSUFFICIENT_FUNDS|CORE_CIRCUIT_OPEN|...`).
  - `finflow.transfer.idempotency.replayed` (Counter).
  - `finflow.transfer.duration` (Timer, histogram buckets bật sẵn).
  - `finflow.core.call.duration` (Timer, tags: `outcome` = `SUCCESS|BUSINESS_ERROR|TIMEOUT|UNAVAILABLE`).
- **Custom metrics (`mock-core-esb`):**
  - `finflow.core.ledger.posted` (Counter, tags: `replay` = `true|false`).
  - `finflow.core.chaos.mode` (Gauge hoặc Info tag để Grafana hiển thị trạng thái Chaos hiện tại).
- **Platform metrics (tự động):**
  - `resilience4j_circuitbreaker_state`, `resilience4j_circuitbreaker_calls_seconds`, `resilience4j_bulkhead_available_concurrent_calls`.
  - `hikaricp_connections_active`, `hikaricp_connections_pending` (chứng minh TX1/TX2 ngắn).

### 10.2. Structured Logging & PII Masking
- Utility `AccountMasker.mask(accountNo)` → trả về `****` + 4 ký tự cuối (nếu độ dài ≤ 4 thì trả `****`).
- Mọi log line trong cả 2 service phải kèm `traceId` (MDC), `transferId`, và **chỉ log số tài khoản đã mask**:
  - `INFO`: `Transfer initiated transferId={} userId={} from={} to={} amount={} {}`
  - `INFO`: `Transfer finalized transferId={} status={} coreTxnId={} failCode={} durationMs={}`
  - `WARN`: `Core call timed out — marking PENDING_VERIFY transferId={} error={}`
  - `WARN`: `Core call rejected by resilience transferId={} reason={}`

### 10.3. Distributed Tracing
- Propagate chuẩn W3C `traceparent` qua HTTP header từ `payment-service` → `mock-core-esb`.
- `payment-service` đọc `traceId` hiện hành từ `Tracer.currentSpan().context().traceId()` và lưu vào `outbox_event.trace_id`.

---

## 11. Acceptance Tests (Given / When / Then)

Tất cả integration test chạy bằng **Testcontainers** (`PostgreSQLContainer("postgres:16-alpine")` + Redis container cho `payment-service`), không dùng H2.

### 11.1. Functional & Validation Tests
1. **Happy Path Transfer (`transfer_validRequest_succeedsAndWritesOutbox`):**
   - **Given:** Tài khoản `1000000001` có `500,000,000.00`, `1000000002` có `500,000,000.00`, Chaos mode = `NORMAL`.
   - **When:** Gửi `POST /api/v1/transfers` chuyển `1,500,000.00` với `Idempotency-Key` UUID v4 hợp lệ.
   - **Then:** HTTP `200 OK`, `status = SUCCESS`, `coreTxnId != null`; tại `core_db`, `1000000001 = 498,500,000.00`, `1000000002 = 501,500,000.00`, có đúng 1 dòng `core_ledger_entry`; tại `payment_db`, `outbox_event` có 3 dòng `NEW` (`TRANSFER_INITIATED`, `TRANSFER_COMPLETED`, `TRANSFER_AUDIT_RECORD`).

2. **Idempotency Replay & Payload Mismatch (`transfer_reusedIdempotencyKey_replaysOrRejects422`):**
   - **Given:** Một giao dịch đã hoàn tất (`SUCCESS`) với key `K1`, `amount = 100,000.00`.
   - **When (a):** Gửi lại y hệt payload với key `K1`.
   - **Then (a):** HTTP `200 OK`, header `X-Idempotent-Replayed: true`, cùng `transferId` & `coreTxnId`, số dư tại Core **không** bị trừ thêm.
   - **When (b):** Gửi lại với key `K1` nhưng đổi `amount = 200,000.00`.
   - **Then (b):** HTTP `422 Unprocessable Entity` với `code = IDEMPOTENCY_KEY_REUSED`.

3. **Core Business Rejection Does Not Trip Circuit Breaker (`transfer_insufficientFunds_returns422AndKeepsBreakerClosed`):**
   - **Given:** Tài khoản `1000000005` có `50,000,000.00`.
   - **When:** Gửi 10 request liên tiếp chuyển `60,000,000.00` (10 `Idempotency-Key` khác nhau).
   - **Then:** Cả 10 request trả `422` (`INSUFFICIENT_FUNDS`), `transfer.status = FAILED`, số dư không đổi, và Resilience4j CircuitBreaker vẫn ở trạng thái `CLOSED`.

### 11.2. Concurrency Tests
4. **Concurrent Duplicate Requests — Same Idempotency-Key (`transfer_20ParallelSameKey_debitedExactlyOnce`):**
   - **Given:** 20 virtual threads cùng giữ một `Idempotency-Key = K2` và cùng payload `1,000,000.00`.
   - **When:** Bắn đồng thời bằng `CountDownLatch`.
   - **Then:** Đúng 1 request thực thi tới Core và trả `200 OK`; 19 request còn lại nhận `409 Conflict` (`IDEMPOTENCY_IN_PROGRESS`) hoặc `200 OK` (`X-Idempotent-Replayed: true`); số dư tài khoản nguồn giảm đúng `1,000,000.00` và chỉ có **1** dòng `core_ledger_entry`.

5. **Concurrent Debits — Insufficient Total Balance (`transfer_20ParallelDifferentKeys_neverNegativeBalance`):**
   - **Given:** Tài khoản nguồn có đúng `10,000,000.00`.
   - **When:** Bắn song song 20 request với 20 `Idempotency-Key` khác nhau, mỗi request `1,000,000.00`.
   - **Then:** Tối đa 10 giao dịch `SUCCESS`, các giao dịch còn lại `FAILED` (`INSUFFICIENT_FUNDS`) hoặc `409` (`ACCOUNT_LOCK_CONTENTION`); số dư cuối cùng `>= 0` và thỏa bất biến `initialBalance - finalBalance == sum(SUCCESS amounts)`.

6. **Bidirectional Deadlock Avoidance (`coreTransfer_parallelReverseTransfers_zeroDeadlocksAndSumInvariant`):**
   - **Given:** Tài khoản `A = 100,000,000.00`, `B = 100,000,000.00`.
   - **When:** Bắn song song 20 lệnh `A → B` và 20 lệnh `B → A` (mỗi lệnh `100,000.00`).
   - **Then:** Cả 40 lệnh đều `200 OK` (0 deadlock), và `balance(A) + balance(B) == 200,000,000.00`.

### 11.3. Chaos Tests
7. **Chaos `TIMEOUT_AFTER_DEBIT` (`transfer_timeoutAfterDebit_returns202PendingVerifyAndCoreCommitted`):**
   - **Given:** Gọi `POST /chaos/config` trên `mock-core-esb` với `{"mode": "TIMEOUT_AFTER_DEBIT", "delayMs": 5000}` (lớn hơn `readTimeout = 3000ms` của `payment-service`).
   - **When:** Gửi `POST /api/v1/transfers`.
   - **Then:** `payment-service` trả `202 Accepted` với `status = PENDING_VERIFY`, `transfer` trong `payment_db` ở trạng thái `PENDING_VERIFY` có `next_check_at != null`, `outbox_event` có `TRANSFER_PENDING_VERIFY`; đồng thời `GET /core/transfers?ref={transferId}` trên `mock-core-esb` trả `200 OK` (`status = POSTED`) chứng minh tiền đã trừ và sẵn sàng cho Phase 2 Reconciler chốt `SUCCESS`.

8. **Chaos `CORE_DOWN` + Circuit Breaker Trip (`transfer_coreDown_tripsCircuitBreakerAndFailsFast503`):**
   - **Given:** Gọi `POST /chaos/config` với `{"mode": "CORE_DOWN", "delayMs": 0}`.
   - **When:** Gửi đủ số request để vượt ngưỡng `minimumNumberOfCalls` (5) với failure rate ≥ 50%, sau đó gửi thêm 1 request mới.
   - **Then:** CircuitBreaker chuyển sang `OPEN`; request kế tiếp fail-fast trong `< 50ms` với HTTP `503 Service Unavailable`, header `Retry-After`, `code = CORE_CIRCUIT_OPEN`, `transfer.status = FAILED`, không phát sinh HTTP call sang `mock-core-esb`.

9. **Short DB Transaction Verification (`transfer_duringHighLatency_dbConnectionReleased`):**
   - **Given:** `HIGH_LATENCY` với `delayMs = 2000`, HikariCP pool size nhỏ (VD: 2).
   - **When:** Bắn song song 5 request (vượt quá pool size 2).
   - **Then:** Cả 5 request đều hoàn tất `200 OK` mà không gặp `HikariPool - Connection is not available`, chứng minh DB connection đã được trả về pool giữa TX1 và TX2.

---

## 12. Open Questions (Cần xác nhận trước khi code Phase 1)

1. **Ngưỡng Maker-Checker (> 50,000,000 VND) trong Phase 1:**
   - Trong Phase 2 mới có bảng `transfer_approval` và API `/api/v1/approvals`. Trong Phase 1, `POST /api/v1/transfers` nên **cho phép mọi số tiền** (để dễ test) và bật kiểm tra ngưỡng > 50M VND ở Phase 2, hay chặn ngay > 50M VND từ Phase 1? *(Đề xuất: cho phép mọi số tiền trong Phase 1, thêm config `finflow.transfer.maker-checker-threshold` mặc định tắt hoặc áp dụng khi sang Phase 2.)*
2. **Hành vi `Idempotency-Key` khi gặp `503 Service Unavailable` (`CORE_CIRCUIT_OPEN` / `CORE_BULKHEAD_FULL` / `CORE_UNAVAILABLE`):**
   - Theo thiết kế hiện tại: `transfer` chuyển `FAILED` và `idempotency_key` chuyển `COMPLETED (503)` — client muốn thử lại sau khi Core hồi phục phải tạo `Idempotency-Key` mới (tránh bất kỳ rủi ro nhầm lẫn nào giữa 2 lần gọi có `transferId` khác nhau). Bạn đồng ý giữ nguyên cách này (khuyến nghị), hay muốn cho phép tái sử dụng cùng `Idempotency-Key` sau `503`?
3. **Thư viện Resilience4j & Redisson trên Spring Boot 4.2:**
   - Vì dự án đang dùng Spring Boot `4.2.0` (Jakarta EE 11 / Spring Framework 7), các starter `resilience4j-spring-boot3` và `redisson-spring-boot-starter` cần được kiểm tra tương thích với Boot 4 auto-configuration; nếu starter Boot 3 không tương thích, sẽ dùng trực tiếp core libraries (`io.github.resilience4j:resilience4j-circuitbreaker`, `resilience4j-bulkhead`, `resilience4j-micrometer` và `org.redisson:redisson`) cấu hình bằng `@Configuration` thuần Spring. *(Đề xuất: ưu tiên dùng core libraries + explicit `@Configuration` để tránh lỗi auto-config trên Boot 4.2 và dễ kiểm soát tường minh.)*
