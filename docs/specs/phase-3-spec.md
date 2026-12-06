# Phase 3 — Asynchronous Plane (Outbox Relay, Notification, Audit WORM & EOD Reconciliation)

> **Trạng thái:** Draft — Chờ review & approve trước khi triển khai code  
> **Nguồn tham chiếu:** [00-master-blueprint.md](00-master-blueprint.md), [phase-1-spec.md](phase-1-spec.md), [phase-2-spec.md](phase-2-spec.md), [.agent/rules/01-architecture-principles.md](../../.agent/rules/01-architecture-principles.md), [.agent/rules/02-spring-boot-conventions.md](../../.agent/rules/02-spring-boot-conventions.md)

---

## 0. Context & Goal

Phase 3 hoàn thiện **Asynchronous Plane (Mặt phẳng bất đồng bộ — Sự kiện & Hậu kiểm)** cho FinFlow Engine trên toàn bộ 4 microservice, đảm bảo nguyên tắc **"không có thành phần nào ở async plane được phép di chuyển tiền"**, giao hàng sự kiện **at-least-once + idempotent consumer**, lưu vết kiểm toán **chống giả mạo (WORM + SHA-256 Hash Chain)**, và **đối soát cuối ngày T+0** giữa `payment_db` và `core_db`.

Phase 3 gồm đúng **4 phần độc lập nhưng liên kết chặt chẽ**:

1. **Phần 1 — Outbox Relay (`payment-service`, Port `8081`):** Worker quét `outbox_event` (`status = 'NEW'`) bằng `FOR UPDATE SKIP LOCKED` theo mô hình **Claim-and-Release** (tách ngắn transaction, không giữ DB connection khi gọi `KafkaTemplate.send()`), đẩy sự kiện lên `transfer.events` và `audit.events` với `key = event_key` (`transferId` / `approvalId`), propagate `traceId` / `traceparent` vào Kafka header, rồi đánh dấu `SENT`.
2. **Phần 2 — `notification-service` (Port `8083`, DB `notification_db`):** Khởi tạo Flyway `V1` (`notification_log`, `user_inbox`). Triển khai 2 Kafka consumer group độc lập đọc `transfer.events`: `noti-ws-inbox` (lưu `user_inbox` trước rồi đẩy WebSocket/STOMP) và `noti-sms-email` (giả lập gửi SMS/Email). Chống xử lý trùng bằng `UNIQUE(event_id, channel)` trên `notification_log`. Cấu hình `@RetryableTopic` + Dead Letter Topic (DLT) tách biệt cho từng consumer group.
3. **Phần 3 — `audit-service` (Port `8084`, DB `audit_db` + MinIO WORM):** Khởi tạo Flyway `V1` (`audit_batch_checkpoint`). Đọc `audit.events`, tính chuỗi băm mật mã `hash(n) = SHA256(prevHash + canonicalJson(record))` theo từng `(topic, partition)`, ghi file `.jsonl` bất biến lên bucket MinIO `finflow-audit-worm`. Cung cấp API `GET /api/v1/audit/chain` và `POST /api/v1/audit/verify` đọc lại toàn bộ chuỗi file trên MinIO để xác minh toàn vẹn (phát hiện ngay cả khi chỉ 1 byte bị sửa hoặc thiếu 1 bản ghi/file).
4. **Phần 4 — EOD Reconciliation T+0 (`mock-core-esb` + `payment-service`):** Thêm `GET /core/statements?date=YYYY-MM-DD` tại `mock-core-esb`, bảng `recon_exception` (Flyway `V3` tại `payment_db`), và job đối soát T+0 (Spring Batch / Chunk-based job + API kích hoạt thủ công `POST /api/v1/reconciliation/eod?date=YYYY-MM-DD` và API tra cứu `GET /api/v1/reconciliation/exceptions`) phát hiện đầy đủ 4 loại sai lệch: `MISSING_IN_CORE`, `MISSING_IN_PAYMENT`, `AMOUNT_MISMATCH`, `STATUS_MISMATCH`.

### Rules Touched (from `01-architecture-principles.md`)

| Rule | Áp dụng cụ thể trong Phase 3 |
| :--- | :--- |
| **1. Core is Source of Truth** | EOD Reconciliation coi sao kê `GET /core/statements?date=...` từ `mock-core-esb` là chuẩn đối chiếu cuối ngày để phát hiện sai lệch với `payment_db`. Không thành phần async nào được tự ý cộng/trừ tiền. |
| **2. Short DB Transactions** | Outbox Relay tách thành `TX-Claim` (`FOR UPDATE SKIP LOCKED` + `locked_until`) → `KafkaTemplate.send()` **ngoài** `@Transactional` → `TX-MarkSent`. `audit-service` upload MinIO **ngoài** DB transaction, chỉ mở TX ngắn cập nhật `audit_batch_checkpoint`. EOD job gọi `GET /core/statements` **ngoài** DB transaction. |
| **3. Timeout ≠ Failed** | Lỗi Kafka broker tạm thời ở Outbox Relay không làm mất bản ghi `outbox_event` — chỉ tăng `retry_count` và gia hạn `locked_until` theo backoff để thử lại. |
| **4. Idempotency at Every Layer** | Kafka consumers dedupe theo `eventId` (ULID): `notification-service` dùng `PRIMARY KEY / UNIQUE (event_id, channel)` trên `notification_log`; `audit-service` dùng `audit_batch_checkpoint (topic, partition)` + tên object cố định theo offset; EOD dùng `UNIQUE (recon_date, transfer_id, type)` trên `recon_exception`. |
| **5. Money & ID Types** | `amount` trong sao kê Core và `recon_exception` (`our_amount`, `core_amount`) dùng `BigDecimal` (`NUMERIC(19,2)`, `RoundingMode.HALF_UP`). Mọi ID (`user_inbox.id`, `recon_exception.id`, `audit_batch_checkpoint.id`) dùng **ULID** (`CHAR(26)`). |
| **6. Transactional Outbox** | `payment-service` chỉ xuất bản Kafka từ bảng `outbox_event` thông qua Outbox Relay. Kafka key = `event_key` (= `transferId` cho transfer, `approvalId` cho approval). |
| **7. PII Masking & API Hygiene** | `notification-service` và `audit-service` chỉ nhận/lưu/hiển thị số tài khoản đã mask (`****1234`). Toàn bộ REST API dùng Java `record` DTO và RFC 9457 `ProblemDetail`. |
| **8. State-Machine Integrity** | `recon_exception` quản lý trạng thái `OPEN → INVESTIGATING → RESOLVED` bằng enum `ReconExceptionStatus.canTransitionTo()` + `@Version`. EOD Reconciliation không tự ý sửa trạng thái `transfer`. |
| **Retry Policy** | EOD gọi `GET /core/statements?date=...` được phép bọc Resilience4j `Retry` (idempotent read). Kafka consumers dùng `@RetryableTopic` (backoff + DLT). |
| **Observability & Boundaries** | Propagate W3C `traceparent` + `X-Trace-Id` từ `outbox_event.trace_id` vào Kafka headers và khôi phục MDC ở `notification-service` & `audit-service`. Bốn service hoàn toàn tách biệt DB (`payment_db`, `core_db`, `notification_db`, `audit_db`). |

---

## Phần 1 — Outbox Relay (`payment-service`)

### 1.1. Kiến trúc & Ranh giới Transaction (Claim-and-Release)

`outbox_event` đã được tạo từ Phase 1 (`V1__init_payment_schema.sql`) và nhận bản ghi mới từ mọi giao dịch Phase 1 & Phase 2 (`TX1`, `TX2`, Reconciler, Manual Review, Maker-Checker).

Để **tuyệt đối không giữ DB connection** khi gọi `KafkaTemplate.send()` (Rule 2) và hỗ trợ chạy nhiều instance `payment-service` song song mà không gửi trùng ồ ạt, Outbox Relay áp dụng mô hình **3 bước Claim-and-Release**:

1. **Bước 1 — `TX-Claim` (`@Transactional`, `OutboxRelayTxService.claimBatch`):**
   - Quét tối đa `batchSize` (mặc định `50`) bản ghi `status = 'NEW'` chưa bị worker khác giữ lease (`locked_until IS NULL OR locked_until <= now()`), khóa bằng `FOR UPDATE SKIP LOCKED`, đặt lease `locked_until = now() + leaseSeconds` (mặc định `30s`):
     ```sql
     WITH due AS (
         SELECT id
         FROM outbox_event
         WHERE status = 'NEW'
           AND (locked_until IS NULL OR locked_until <= now())
         ORDER BY created_at ASC, id ASC
         LIMIT :batchSize
         FOR UPDATE SKIP LOCKED
     )
     UPDATE outbox_event o
     SET locked_until = now() + make_interval(secs => :leaseSeconds)
     FROM due
     WHERE o.id = due.id
     RETURNING o.*;
     ```
   - **Commit `TX-Claim` ngay lập tức** → trả DB connection về HikariCP pool và nhả row lock.

2. **Bước 2 — Đẩy lên Kafka (KHÔNG có `@Transactional`, `OutboxRelayService`):**
   - Với từng bản ghi đã claim (giữ đúng thứ tự `created_at ASC, id ASC` theo từng `event_key` để bảo toàn thứ tự sự kiện trên partition):
     - Xây dựng `ProducerRecord<String, String>`:
       - `topic`: `event.topic` (`transfer.events` hoặc `audit.events`).
       - `key`: `event.eventKey` (= `transferId` hoặc `approvalId`, đảm bảo mọi sự kiện của cùng 1 giao dịch vào cùng 1 partition).
       - `value`: chuỗi JSON của `event.payload`.
       - **Kafka Headers:**
         - `eventId`: `event.id` (ULID).
         - `eventType`: `event.eventType`.
         - `aggregateId`: `event.aggregateId`.
         - `X-Trace-Id`: `event.traceId` (nếu khác `null`).
         - `traceparent`: `00-{traceId}-{spanId}-01` (chuẩn W3C Trace Context để consumer nối liền trace).
     - Gọi `kafkaTemplate.send(record).get(sendTimeoutMs, TimeUnit.MILLISECONDS)` (mặc định `5000ms`, chạy trên Virtual Thread nên không block OS thread).
     - Cấu hình Kafka Producer bền vững: `acks=all`, `enable.idempotence=true`, `retries=3`, `max.in.flight.requests.per.connection=5`.
   - Gom kết quả thành 2 danh sách: `succeededIds` và `failedEntries (id, errorMessage)`.

3. **Bước 3 — `TX-MarkSent` (`@Transactional`, `OutboxRelayTxService.markOutcomes`):**
   - Với `succeededIds` (batch update):
     ```sql
     UPDATE outbox_event
     SET status = 'SENT',
         sent_at = now(),
         locked_until = NULL,
         last_error = NULL
     WHERE id IN (:succeededIds)
       AND status = 'NEW';
     ```
   - Với mỗi `failedEntry`:
     ```sql
     UPDATE outbox_event
     SET retry_count = retry_count + 1,
         locked_until = now() + make_interval(secs => :backoffSeconds),
         last_error = :truncatedError
     WHERE id = :id
       AND status = 'NEW';
     ```
     *(Backoff tăng dần theo `retry_count`: `min(5 * 2^retry_count, 300)` giây; `last_error` cắt tối đa 500 ký tự, đã lọc PII).*
   - **Commit `TX-MarkSent`**.

> **Crash Safety (At-least-once):**
> - Nếu `payment-service` crash sau `TX-Claim` và trước `KafkaTemplate.send()` → sau `leaseSeconds` (30s), `locked_until` hết hạn, worker khác tự claim lại và gửi.
> - Nếu crash **sau** khi Kafka broker đã `ack` nhưng **trước** `TX-MarkSent` → sau 30s bản ghi sẽ được gửi lại 1 lần nữa; cả `notification-service` và `audit-service` đều idempotent theo `eventId` nên không gây tác dụng phụ.

### 1.2. Data Model Update (`payment_db` — Flyway `V3__phase3_outbox_and_recon.sql`)

Không sửa `V1__init_payment_schema.sql`. Bổ sung cột lease/retry vào `outbox_event` trong cùng file migration `V3` (cùng bảng `recon_exception` ở Phần 4):

```sql
ALTER TABLE outbox_event
    ADD COLUMN locked_until TIMESTAMPTZ,
    ADD COLUMN retry_count  INT          NOT NULL DEFAULT 0,
    ADD COLUMN last_error   VARCHAR(512);

DROP INDEX IF EXISTS idx_outbox_pending;
CREATE INDEX idx_outbox_pending ON outbox_event (created_at ASC, id ASC)
    WHERE status = 'NEW';
```

### 1.3. API & Scheduler của Outbox Relay
- **Scheduler:** `@Scheduled(fixedDelayString = "${finflow.outbox.poll-interval-ms:500}")`, bật/tắt qua `finflow.outbox.enabled` (mặc định `true`).
- **Manual trigger (Demo / Ops / Test):** `POST /api/v1/outbox/relay-once`
  - **Response `200 OK`:**
    ```json
    {
      "claimed": 12,
      "sent": 12,
      "failed": 0
    }
    ```

---

## Phần 2 — `notification-service` (Port `8083`, DB `notification_db`)

### 2.1. Kiến trúc 2 Consumer Group độc lập & Idempotency

`notification-service` lắng nghe topic `transfer.events` bằng **2 consumer group hoàn toàn độc lập** để tách biệt tốc độ và cô lập lỗi giữa kênh Realtime (WebSocket/Inbox) và kênh Ngoại vi (SMS/Email):

| Consumer Group | Kênh (`channel`) | Hành vi xử lý |
| :--- | :--- | :--- |
| **`noti-ws-inbox`** | `INBOX_WS` | **Bước 1 (TX ngắn):** Chèn `notification_log(event_id, 'INBOX_WS', 'PROCESSING')` (`ON CONFLICT DO NOTHING`) + chèn `user_inbox` trong **cùng 1 DB transaction** → **Commit** (`user_inbox` là nguồn sự thật).<br>**Bước 2 (Ngoài TX):** Gửi STOMP message tới `/topic/users/{userId}/notifications` qua `SimpMessagingTemplate`.<br>**Bước 3 (TX ngắn):** Cập nhật `notification_log.status = 'SENT'`, `sent_at = now()`. *(Nếu user offline, STOMP không lỗi; user mở app sẽ đọc lại từ `GET /api/v1/inbox`.)* |
| **`noti-sms-email`** | `SMS`, `EMAIL` | Xử lý song song hoặc tuần tự 2 kênh giả lập (`SMS` và `EMAIL`) cho mỗi event `TRANSFER_COMPLETED`, `TRANSFER_FAILED`, `TRANSFER_MANUAL_REVIEW` *(bỏ qua `TRANSFER_INITIATED` để không spam SMS)*.<br>Với mỗi `channel`:<br>1. `TX-Claim`: `INSERT INTO notification_log(event_id, channel, status) VALUES (:eventId, :channel, 'PROCESSING') ON CONFLICT (event_id, channel) DO NOTHING`. Nếu `rowsAffected == 0` → đã xử lý trước đó, bỏ qua ngay (idempotent).<br>2. **Ngoài TX:** Gọi `MockSmsEmailGateway.send(...)` (log nội dung đã mask số tài khoản; hỗ trợ tiêm lỗi kiểm thử qua cấu hình/header để test retry & DLT).<br>3. `TX-Done`: Cập nhật `notification_log.status = 'SENT'`, `sent_at = now()`. Nếu lỗi → cập nhật `status = 'FAILED'` (hoặc xóa/giữ `FAILED` cho lần retry kế tiếp) và ném exception để `@RetryableTopic` đẩy sang retry topic / DLT. |

> **Chống race khi retry:** Ở `TX-Claim` của `notification_log`, nếu bản ghi đã tồn tại với `status = 'SENT'` → bỏ qua ngay (đã gửi thành công). Nếu bản ghi tồn tại với `status = 'FAILED'` (từ lần thử trước thất bại trước khi vào retry topic) → cho phép cập nhật lại `status = 'PROCESSING'`, `attempts = attempts + 1` và thực thi lại. Nếu `status = 'PROCESSING'` đang được luồng khác giữ trong cửa sổ ngắn → bỏ qua/retry.

### 2.2. Cấu hình `@RetryableTopic` + Dead Letter Topic (DLT)

Vì `noti-ws-inbox` và `noti-sms-email` cùng đọc topic `transfer.events`, cấu hình **`TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE`** kết hợp **suffix theo tên consumer group** để 2 group không dùng chung retry topic và DLT:

- **Group `noti-ws-inbox`:**
  - `attempts = "4"` (1 lần chính + 3 lần retry).
  - `backoff = @Backoff(delay = 1000, multiplier = 2.0, maxDelay = 10000)` (override được qua `application.yml` thành `100ms` trong integration test).
  - Retry topics: `transfer.events-ws-retry-0`, `transfer.events-ws-retry-1`, `transfer.events-ws-retry-2`.
  - DLT: `transfer.events-ws-dlt` → `@DltHandler` log `ERROR` (kèm `traceId`, `eventId`, `topic`, `offset`), tăng metric `finflow.notification.dlt.total`, và đánh dấu `notification_log.status = 'DLT'`.
- **Group `noti-sms-email`:**
  - `attempts = "4"` (1 lần chính + 3 lần retry).
  - `backoff = @Backoff(delay = 1000, multiplier = 2.0, maxDelay = 10000)`.
  - Retry topics: `transfer.events-sms-retry-0`, `transfer.events-sms-retry-1`, `transfer.events-sms-retry-2`.
  - DLT: `transfer.events-sms-dlt` → `@DltHandler` log `ERROR`, tăng metric `finflow.notification.dlt.total`, đánh dấu `notification_log.status = 'DLT'`.
- **Lưu ý `KAFKA_AUTO_CREATE_TOPICS_ENABLE=false` trong `infra/docker-compose.yml`:**
  - Spring Kafka `@RetryableTopic` mặc định đăng ký `NewTopic` beans với `KafkaAdmin` để tự tạo các topic retry & DLT trên broker (kể cả khi broker tắt `auto.create.topics.enable`). Đảm bảo bật `spring.kafka.admin.auto-create=true` (mặc định của Spring Boot) và khai báo trước trong `infra/docker-compose.yml` (`kafka-init`) cho môi trường local sạch sẽ.

### 2.3. Data Model (`notification_db` — Flyway `V1__init_notification_schema.sql`)

```sql
CREATE TABLE notification_log (
    event_id   CHAR(26)     NOT NULL,
    channel    VARCHAR(16)  NOT NULL CHECK (channel IN ('INBOX_WS', 'SMS', 'EMAIL')),
    status     VARCHAR(16)  NOT NULL CHECK (status IN ('PROCESSING', 'SENT', 'FAILED', 'DLT')),
    attempts   INT          NOT NULL DEFAULT 1,
    last_error VARCHAR(512),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at    TIMESTAMPTZ,
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (event_id, channel)
);

CREATE INDEX idx_notification_log_status ON notification_log (status, updated_at DESC);

CREATE TABLE user_inbox (
    id          CHAR(26)     PRIMARY KEY,
    user_id     VARCHAR(64)  NOT NULL,
    event_id    CHAR(26)     NOT NULL UNIQUE,
    transfer_id CHAR(26)     NOT NULL,
    event_type  VARCHAR(64)  NOT NULL,
    title       VARCHAR(128) NOT NULL,
    body        VARCHAR(512) NOT NULL,
    trace_id    VARCHAR(64),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    read_at     TIMESTAMPTZ
);

CREATE INDEX idx_user_inbox_user_id ON user_inbox (user_id, id DESC);
CREATE INDEX idx_user_inbox_unread  ON user_inbox (user_id, created_at DESC)
    WHERE read_at IS NULL;
```

### 2.4. API & WebSocket Contract (`notification-service` — Port `8083`)

#### A. WebSocket / STOMP Endpoint
- **Endpoint:** `/ws` (hỗ trợ cả native WebSocket và SockJS fallback `/ws-sockjs`).
- **Simple Broker prefix:** `/topic`, Application prefix: `/app`.
- **Destination nhận realtime notification:** `/topic/users/{userId}/notifications`.
- **Payload STOMP đẩy xuống client:**
  ```json
  {
    "inboxId": "01JEX7A1B2C3D4E5F6G7H8J9K0",
    "eventId": "01JEX5K9T0Z9Y8X7W6V5U4T3S2",
    "transferId": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
    "eventType": "TRANSFER_COMPLETED",
    "title": "Chuyển tiền thành công",
    "body": "Đã chuyển 1,500,000.00 VND từ ****0001 đến ****0002 (Mã GD: 01JEX5K9Q1A2B3C4D5E6F7G8H9).",
    "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
    "createdAt": "2026-12-06T06:00:01.250Z"
  }
  ```

#### B. REST APIs
1. **`GET /api/v1/inbox`** — Lấy danh sách thông báo của user (để load khi mở app hoặc offline recovery)
   - **Headers:** `X-User-Id` *(required)*.
   - **Query Params:** `unreadOnly` (default `false`), `page` (default `0`), `size` (default `20`, max `100`).
   - **Response `200 OK`:** `{ "items": [...], "unreadCount": 3, "page": 0, "size": 20, "totalElements": 15 }`.
2. **`POST /api/v1/inbox/{id}/read`** — Đánh dấu đã đọc
   - **Headers:** `X-User-Id` *(required — chỉ cho phép đánh dấu inbox của chính mình, khác user → `404 INBOX_ITEM_NOT_FOUND`)*.
   - **Response `200 OK`:** Trả về item đã cập nhật `readAt`.
3. **`GET /api/v1/notifications/logs?eventId={eventId}`** — Tra cứu trạng thái gửi đa kênh (hỗ trợ Transaction X-Ray ở Phase 4)
   - **Response `200 OK`:** Danh sách `NotificationLogResponse` (`eventId`, `channel`, `status`, `attempts`, `sentAt`, `lastError`).

---

## Phần 3 — `audit-service` (Port `8084`, DB `audit_db` + MinIO WORM)

### 3.1. Cơ chế SHA-256 Hash Chain & MinIO WORM Storage

`audit-service` tiêu thụ topic `audit.events` (consumer group `audit-worm-writer`, bật **manual ack** `AckMode.MANUAL_IMMEDIATE` và **batch listener** để gom batch hiệu quả theo từng partition).

#### A. Định nghĩa chuẩn Hash Chain (Deterministic & Verifiable)
- Mỗi `(topic, partition)` duy trì một chuỗi băm độc lập (vì Kafka đảm bảo thứ tự offset nghiêm ngặt trong nội bộ từng partition):
  - **`GENESIS_HASH`:** `"0000000000000000000000000000000000000000000000000000000000000000"` (64 ký tự `'0'`).
  - Với bản ghi thứ $n$ trên partition $p$:
    - `prevHash` = `GENESIS_HASH` (nếu là bản ghi đầu tiên `offset == firstOffset`), hoặc `hash(n-1)` của bản ghi liền trước trên cùng partition.
    - **`record`** (đối tượng JSON chuẩn hóa, **không** bao gồm trường `hash`):
      ```json
      {
        "eventId": "01JEX5K9T1A1B2C3D4E5F6G7H8",
        "eventType": "TRANSFER_AUDIT_RECORD",
        "kafkaOffset": 42,
        "kafkaPartition": 0,
        "kafkaTopic": "audit.events",
        "occurredAt": "2026-12-06T04:30:01.181Z",
        "payload": { "...canonical JSON object từ audit.events..." },
        "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
      }
      ```
    - **Quy tắc `canonicalJson(record)`:**
      1. Serialize bằng Jackson 3 (`tools.jackson.databind.json.JsonMapper`) cấu hình cố định: sắp xếp **toàn bộ key của JSON object đệ quy theo thứ tự bảng chữ cái UTF-16/lexicographical** (`SORT_PROPERTIES_ALPHABETICALLY` + `ORDER_MAP_ENTRIES_BY_KEYS`), không thụt lề/khoảng trắng thừa, không có trailing newline.
      2. Số tiền/số thực chuẩn hóa giữ nguyên biểu diễn từ payload gốc (`BigDecimal` plain string không dùng ký hiệu khoa học).
      3. Mã hóa UTF-8.
    - **Công thức băm:**
      $$\text{hash}(n) = \text{SHA-256}_{\text{hex lowercase}}\bigl(\text{prevHash} + \text{canonicalJson}(\text{record})\bigr)$$
      *(Ghép trực tiếp chuỗi `prevHash` 64 ký tự + chuỗi `canonicalJson(record)` theo UTF-8 bytes, xuất hex 64 ký tự chữ thường.)*
    - **Dòng ghi vào file `.jsonl` (NDJSON — 1 bản ghi / 1 dòng `\n`):**
      ```json
      {"prevHash":"0000...","hash":"a3f9...","record":{"eventId":"...","eventType":"...","kafkaOffset":0,"kafkaPartition":0,"kafkaTopic":"audit.events","occurredAt":"...","payload":{...},"traceId":"..."}}
      ```

#### B. Quy ước tên Object trên MinIO & Quy trình Ghi Batch
- **Bucket:** `finflow-audit-worm` (đã khởi tạo với Object Lock `GOVERNANCE 3650d` trong `infra/docker-compose.yml`).
- **Object Key cố định (zero-padded 20 chữ số để sắp xếp từ điển == thứ tự offset):**
  ```text
  audit/{topic}/{partition}/{startOffset:020d}-{endOffset:020d}.jsonl
  ```
  Ví dụ: `audit/audit.events/0/00000000000000000000-00000000000000000009.jsonl`.
- **Quy trình xử lý 1 batch của partition `p` (tách TX khỏi I/O MinIO):**
  1. **Bước 1 — Đọc checkpoint (`TX-Read` ngắn):** Đọc `audit_batch_checkpoint` theo `(topic, partition)`. Nếu chưa có → `lastOffset = -1`, `lastHash = GENESIS_HASH`. Lọc bỏ mọi record trong batch có `offset <= lastOffset` (idempotency khi Kafka rebalance/redelivery).
  2. **Bước 2 — Tính Hash Chain in-memory & Upload MinIO (KHÔNG có `@Transactional`):**
     - Lần lượt tính `hash(n)` cho từng record theo thứ tự `offset` tăng dần; gom thành nội dung `.jsonl` (UTF-8).
     - Tính thêm `fileSha256 = SHA256(fileBytes)` để lưu đối chiếu trong checkpoint.
     - Kiểm tra object đã tồn tại trên MinIO chưa (`statObject`): nếu chưa có thì `putObject` với `Content-Type: application/x-ndjson` và user metadata `x-amz-meta-first-hash`, `x-amz-meta-last-hash`, `x-amz-meta-record-count`. *(Nếu đã tồn tại do crash ở Bước 3 lần trước và khớp `fileSha256` → coi như đã upload xong, tiếp tục Bước 3.)*
  3. **Bước 3 — Lưu Checkpoint (`TX-Commit` ngắn):**
     - Upsert `audit_batch_checkpoint` cập nhật `last_offset`, `last_hash`, `last_object_key`, `total_records = total_records + batchSize`, `version = version + 1`, `updated_at = now()`.
     - Chèn 1 dòng vào `audit_batch_manifest` (lịch sử các file batch đã chốt: `object_key`, `start_offset`, `end_offset`, `first_prev_hash`, `last_hash`, `file_sha256`, `record_count`) để phục vụ `GET /api/v1/audit/chain` nhanh mà không cần scan MinIO liên tục.
  4. **Bước 4 — `acknowledgment.acknowledge()`** commit Kafka offset.

### 3.2. Data Model (`audit_db` — Flyway `V1__init_audit_schema.sql`)

```sql
CREATE TABLE audit_batch_checkpoint (
    topic           VARCHAR(128) NOT NULL,
    partition_id    INT          NOT NULL,
    last_offset     BIGINT       NOT NULL DEFAULT -1,
    last_hash       CHAR(64)     NOT NULL,
    last_object_key VARCHAR(255),
    total_records   BIGINT       NOT NULL DEFAULT 0,
    version         BIGINT       NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (topic, partition_id)
);

CREATE TABLE audit_batch_manifest (
    id              CHAR(26)     PRIMARY KEY,
    topic           VARCHAR(128) NOT NULL,
    partition_id    INT          NOT NULL,
    start_offset    BIGINT       NOT NULL,
    end_offset      BIGINT       NOT NULL,
    object_key      VARCHAR(255) NOT NULL UNIQUE,
    first_prev_hash CHAR(64)     NOT NULL,
    last_hash       CHAR(64)     NOT NULL,
    file_sha256     CHAR(64)     NOT NULL,
    record_count    INT          NOT NULL CHECK (record_count > 0),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_audit_manifest_range UNIQUE (topic, partition_id, start_offset, end_offset)
);

CREATE INDEX idx_audit_manifest_partition_offset
    ON audit_batch_manifest (topic, partition_id, start_offset ASC);
```

### 3.3. API Contract (`audit-service` — Port `8084`)

#### A. `POST /api/v1/audit/verify` — Xác minh toàn vẹn toàn bộ chuỗi file trên MinIO
- **Query Params (optional):** `topic` (mặc định `"audit.events"`), `partition` (nếu bỏ trống thì verify **tất cả** partition hiện có trên MinIO & `audit_batch_checkpoint`).
- **Thuật toán Verifier (đọc trực tiếp từ MinIO, KHÔNG tin vào DB làm kết quả cuối):**
  1. Liệt kê toàn bộ object trên MinIO dưới prefix `audit/{topic}/` (phân nhóm theo `partition`), sắp xếp tăng dần theo `object_key` (= thứ tự `startOffset`).
  2. Đối chiếu với `audit_batch_manifest` & `audit_batch_checkpoint` trong `audit_db`:
     - Phát hiện nếu có file bị xóa khỏi MinIO (`MISSING_OBJECT`).
     - Phát hiện nếu có file lạ hoặc khoảng trống offset giữa file trước và file sau (`OFFSET_GAP`).
  3. Với từng partition, đặt `expectedPrevHash = GENESIS_HASH`, duyệt từng file `.jsonl` và từng dòng `lineNumber`:
     - Parse JSON dòng → nếu corrupt JSON → báo `CORRUPT_JSON`.
     - Kiểm tra `line.prevHash == expectedPrevHash` → nếu lệch → báo `PREV_HASH_MISMATCH`.
     - Tính lại `computedHash = SHA256(line.prevHash + canonicalJson(line.record))`.
     - Kiểm tra `computedHash == line.hash` → nếu lệch (kể cả sửa **1 byte** bất kỳ trong `payload`, `amount`, `actorId`, `occurredAt`, `hash`, hay `prevHash`) → báo `HASH_MISMATCH` ngay lập tức.
     - Cập nhật `expectedPrevHash = computedHash`.
  4. Kiểm tra `expectedPrevHash` cuối cùng của partition có khớp `audit_batch_checkpoint.last_hash` không (`CHECKPOINT_HASH_MISMATCH`) và `file_sha256` từng file có khớp manifest không (`FILE_SHA256_MISMATCH`).
- **Response `200 OK` (Hợp lệ — `status = "VALID"`):**
  ```json
  {
    "status": "VALID",
    "topic": "audit.events",
    "verifiedAt": "2026-12-06T06:15:00.120Z",
    "totalFilesVerified": 6,
    "totalRecordsVerified": 42,
    "partitions": [
      {
        "partition": 0,
        "status": "VALID",
        "filesVerified": 2,
        "recordsVerified": 15,
        "headHash": "9e4c...7f1a",
        "errors": []
      }
    ]
  }
  ```
- **Response `200 OK` (Phát hiện giả mạo — `status = "TAMPERED"`):**
  *(Trả `200 OK` với `status = "TAMPERED"` để Frontend/Auditor hiển thị báo cáo chi tiết vị trí bị sửa; hoặc có thể tùy chọn `409` — xem Open Question #3.)*
  ```json
  {
    "status": "TAMPERED",
    "topic": "audit.events",
    "verifiedAt": "2026-12-06T06:16:00.450Z",
    "totalFilesVerified": 6,
    "totalRecordsVerified": 12,
    "partitions": [
      {
        "partition": 0,
        "status": "TAMPERED",
        "filesVerified": 1,
        "recordsVerified": 12,
        "headHash": null,
        "errors": [
          {
            "errorType": "HASH_MISMATCH",
            "objectKey": "audit/audit.events/0/00000000000000000000-00000000000000000009.jsonl",
            "lineNumber": 4,
            "offset": 3,
            "expectedHash": "a1b2...c3d4",
            "actualHash": "ffff...0000",
            "detail": "Computed SHA-256 does not match stored hash — record or payload was modified."
          }
        ]
      }
    ]
  }
  ```

#### B. `GET /api/v1/audit/chain` — Xem danh sách bản ghi Audit kèm `prevHash`, `hash`
- **Query Params:** `topic` (default `"audit.events"`), `partition` (optional), `aggregateId` (optional — lọc theo `transferId`/`approvalId` cho Transaction X-Ray), `limit` (default `50`, max `200`).
- **Response `200 OK`:** Trả về danh sách các bản ghi đọc từ MinIO (kèm `objectKey`, `offset`, `prevHash`, `hash`, `record`) và danh sách `checkpoints` hiện hành.

---

## Phần 4 — EOD Reconciliation T+0 (`mock-core-esb` + `payment-service`)

### 4.1. `mock-core-esb` — API Sao kê cuối ngày `GET /core/statements`

- **Endpoint:** `GET /core/statements?date=YYYY-MM-DD` (Port `8082`)
- **Query Params:**
  - `date` *(required)*: định dạng ISO `YYYY-MM-DD` (theo múi giờ UTC, khoảng `[dateT00:00:00Z, (date+1)T00:00:00Z)`).
  - `page` *(optional, default `0`)*, `size` *(optional, default `500`, max `2000`)* — hỗ trợ phân trang khi sao kê lớn.
- **Query trên `core_db`:**
  ```sql
  SELECT id, external_ref, core_txn_id, from_account, to_account, amount, currency, status, created_at
  FROM core_ledger_entry
  WHERE created_at >= :startOfDayUtc
    AND created_at <  :endOfDayUtc
  ORDER BY created_at ASC, id ASC
  ```
- **Response `200 OK`:**
  ```json
  {
    "statementDate": "2026-12-06",
    "currency": "VND",
    "totalCount": 2,
    "totalAmount": 3000000.00,
    "page": 0,
    "size": 500,
    "hasNext": false,
    "entries": [
      {
        "externalRef": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
        "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
        "fromAccount": "1000000001",
        "toAccount": "1000000002",
        "amount": 1500000.00,
        "currency": "VND",
        "status": "POSTED",
        "createdAt": "2026-12-06T04:30:01.123Z"
      }
    ]
  }
  ```
- **Error Responses (`ProblemDetail`):**
  - `400 Bad Request` (`VALIDATION_ERROR`): thiếu `date` hoặc sai định dạng `YYYY-MM-DD`.
  - `503 Service Unavailable` (`CORE_SYSTEM_UNAVAILABLE`): khi Chaos mode đang là `CORE_DOWN`.

### 4.2. `payment-service` — Data Model (`V3__phase3_outbox_and_recon.sql`)

```sql
CREATE TABLE recon_exception (
    id              CHAR(26)       PRIMARY KEY,
    recon_date      DATE           NOT NULL,
    transfer_id     CHAR(26)       NOT NULL,
    type            VARCHAR(32)    NOT NULL CHECK (type IN (
                        'MISSING_IN_CORE',
                        'MISSING_IN_PAYMENT',
                        'AMOUNT_MISMATCH',
                        'STATUS_MISMATCH'
                    )),
    our_status      VARCHAR(24),
    core_status     VARCHAR(24),
    our_amount      NUMERIC(19, 2),
    core_amount     NUMERIC(19, 2),
    core_txn_id     VARCHAR(64),
    status          VARCHAR(16)    NOT NULL DEFAULT 'OPEN' CHECK (status IN (
                        'OPEN', 'INVESTIGATING', 'RESOLVED'
                    )),
    resolution_note VARCHAR(255),
    version         BIGINT         NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT uq_recon_exception_date_transfer_type UNIQUE (recon_date, transfer_id, type)
);

CREATE INDEX idx_recon_exception_date_status ON recon_exception (recon_date DESC, status);
CREATE INDEX idx_transfer_created_at         ON transfer (created_at);
```

### 4.3. Thuật toán Đối soát EOD T+0 & Phân loại 4 loại Sai lệch

Job đối soát (`EodReconciliationService` — triển khai theo mô hình Spring Batch / chunked job có `recon_date` làm tham số, chạy được lại nhiều lần an toàn nhờ `ON CONFLICT (recon_date, transfer_id, type) DO NOTHING`):

1. **Bước 1 — Tải sao kê từ `mock-core-esb` (NGOÀI `@Transactional`):**
   - Gọi `GET {coreBaseUrl}/core/statements?date={date}&page={p}&size=500` (lặp cho tới khi `hasNext == false`), bọc Resilience4j `Retry` (`coreInquiryRetry` — lệnh đọc idempotent), propagate `traceparent`.
   - Đưa vào map `coreByRef: Map<String, CoreStatementEntry>` theo `externalRef` (= `transferId`).
2. **Bước 2 — Đọc các giao dịch trong ngày từ `payment_db` (`TX-Read` ngắn):**
   - Truy vấn toàn bộ `transfer` có `created_at >= [date 00:00:00Z]` và `created_at < [(date+1) 00:00:00Z]` → map `paymentById: Map<String, Transfer>`.
   - *(Xử lý lệch biên ngày `23:59:59Z` → `00:00:01Z`: nếu một `externalRef` có trong `coreByRef` nhưng không có trong `paymentById` của ngày `date`, kiểm tra bổ sung `findById(externalRef)` trong `payment_db` trước khi kết luận `MISSING_IN_PAYMENT` để tránh báo giả do lệch giây qua nửa đêm!)*
3. **Bước 3 — So khớp & Phân loại đúng 4 loại sai lệch:**

| Loại sai lệch (`type`) | Điều kiện phát hiện |
| :--- | :--- |
| **`MISSING_IN_CORE`** | Giao dịch tồn tại ở `payment_db` với `status = 'SUCCESS'` nhưng **không** tồn tại trong sao kê `core_db` (`coreByRef` không có `transfer.id`). *(Lưu ý: `FAILED` không có ở Core là bình thường, không báo lỗi.)* |
| **`MISSING_IN_PAYMENT`** | Bút toán tồn tại trong sao kê `core_db` (`status = 'POSTED'`) nhưng `external_ref` **không** tồn tại trong `payment_db` (kể cả sau khi tra cứu theo ID vượt biên ngày). |
| **`AMOUNT_MISMATCH`** | Tồn tại ở cả hai bên (`transfer.id == core.externalRef`) nhưng `transfer.amount.compareTo(core.amount) != 0`. |
| **`STATUS_MISMATCH`** | Tồn tại ở cả hai bên nhưng trạng thái không tương thích:<br>• `payment = FAILED` / `PENDING_VERIFY` / `PROCESSING` / `MANUAL_REVIEW` trong khi `core = POSTED`; hoặc<br>• `payment = SUCCESS` trong khi `core = REVERSED`. |

*(Lưu ý: Nếu một giao dịch đồng thời lệch cả `amount` và `status`, ghi nhận cả 2 bản ghi `AMOUNT_MISMATCH` và `STATUS_MISMATCH` nhờ khóa duy nhất `(recon_date, transfer_id, type)`.)*

4. **Bước 4 — Ghi `recon_exception` & Audit Outbox (`TX-Write` ngắn):**
   - Chèn từng exception mới bằng `INSERT INTO recon_exception (...) VALUES (...) ON CONFLICT (recon_date, transfer_id, type) DO NOTHING` (đảm bảo chạy lại EOD cho cùng 1 ngày là hoàn toàn idempotent).
   - Ghi 1 bản ghi `outbox_event` vào `audit.events` (`event_type = 'EOD_RECONCILIATION_COMPLETED'`, `event_key = reconDate`) tổng kết số lượng khớp / lệch.

### 4.4. API Contract EOD Reconciliation (`payment-service` — Port `8081`)

#### A. `POST /api/v1/reconciliation/eod?date=YYYY-MM-DD` — Kích hoạt đối soát T+0 thủ công
- **Query Param:** `date` *(optional — mặc định ngày UTC hiện tại `LocalDate.now(ZoneOffset.UTC)`)*.
- **Headers:** `X-Operator-Id` *(optional, mặc định `"MANUAL_TRIGGER"`)*.
- **Response `200 OK`:**
  ```json
  {
    "reconDate": "2026-12-06",
    "paymentTransfersChecked": 150,
    "coreEntriesChecked": 151,
    "matchedCount": 147,
    "exceptionsDetected": 4,
    "newExceptionsRecorded": 4,
    "breakdown": {
      "MISSING_IN_CORE": 1,
      "MISSING_IN_PAYMENT": 1,
      "AMOUNT_MISMATCH": 1,
      "STATUS_MISMATCH": 1
    },
    "executedAt": "2026-12-06T17:05:00.210Z"
  }
  ```
- **Error Responses (`ProblemDetail`):**
  - `400 Bad Request` (`VALIDATION_ERROR`): sai định dạng `date`.
  - `503 Service Unavailable` (`CORE_UNAVAILABLE`): không gọi được `GET /core/statements` sau khi hết retry.

#### B. `GET /api/v1/reconciliation/exceptions` — Tra cứu danh sách sai lệch đối soát
- **Query Params:** `date` (optional `YYYY-MM-DD`), `status` (optional `OPEN|INVESTIGATING|RESOLVED`), `type` (optional), `page` (default `0`), `size` (default `20`, max `100`).
- **Response `200 OK`:** Danh sách phân trang `ReconExceptionResponse`.

#### C. `PATCH /api/v1/reconciliation/exceptions/{id}` — Cập nhật trạng thái xử lý sai lệch
- **Headers:** `X-Operator-Id` *(required)*.
- **Request JSON:** `{ "status": "INVESTIGATING" | "RESOLVED", "resolutionNote": "Verified and adjusted" }`.
- **State machine (`ReconExceptionStatus.canTransitionTo`):** `OPEN → INVESTIGATING | RESOLVED`; `INVESTIGATING → RESOLVED`; `RESOLVED` là terminal. Conditional update kèm `@Version`.

---

## 5. Sequence Diagrams (Happy Path & Failure Path)

### 5.1. Happy Path — End-to-End Async Plane (Outbox Relay → Kafka → Notification + Audit WORM)

```mermaid
sequenceDiagram
    autonumber
    participant PDB as payment_db
    participant Relay as Outbox Relay (payment-service)
    participant K as Kafka (KRaft)
    participant N1 as notification-service (noti-ws-inbox)
    participant N2 as notification-service (noti-sms-email)
    participant NDB as notification_db
    participant WS as WebSocket/STOMP Client
    participant A as audit-service (audit-worm-writer)
    participant ADB as audit_db
    participant M as MinIO WORM

    rect rgb(235, 245, 255)
        Note over Relay,PDB: TX-Claim (Short DB TX)
        Relay->>PDB: SELECT ... FROM outbox_event WHERE status='NEW' AND (locked_until IS NULL OR locked_until<=now()) FOR UPDATE SKIP LOCKED
        Relay->>PDB: UPDATE outbox_event SET locked_until = now() + 30s RETURNING *
        PDB-->>Relay: Claimed batch (Conn & lock released)
    end

    Note over Relay,K: Outside @Transactional — Propagate traceparent & X-Trace-Id
    Relay->>K: Publish transfer.events (key=transferId)
    Relay->>K: Publish audit.events (key=transferId)
    K-->>Relay: Broker ACK (acks=all)

    rect rgb(235, 255, 235)
        Note over Relay,PDB: TX-MarkSent (Short DB TX)
        Relay->>PDB: UPDATE outbox_event SET status='SENT', sent_at=now(), locked_until=NULL WHERE id IN (...)
    end

    par Independent Notification Groups & Audit WORM
        K->>N1: Consume transfer.events (group: noti-ws-inbox)
        N1->>NDB: TX: INSERT notification_log(event_id, INBOX_WS) + INSERT user_inbox → Commit
        N1->>WS: STOMP send /topic/users/{userId}/notifications
        N1->>NDB: TX: UPDATE notification_log SET status='SENT', sent_at=now()
    and
        K->>N2: Consume transfer.events (group: noti-sms-email)
        N2->>NDB: TX: INSERT notification_log(event_id, SMS/EMAIL) ON CONFLICT DO NOTHING
        Note over N2: Mock SMS/Email send (masked PII)
        N2->>NDB: TX: UPDATE notification_log SET status='SENT', sent_at=now()
    and
        K->>A: Consume batch audit.events (group: audit-worm-writer)
        A->>ADB: TX-Read: SELECT audit_batch_checkpoint(topic, partition)
        Note over A,M: Outside TX — Compute SHA256(prevHash + canonicalJson(record))
        A->>M: putObject audit/audit.events/{p}/{start}-{end}.jsonl
        M-->>A: 200 OK (WORM stored)
        A->>ADB: TX-Commit: UPSERT audit_batch_checkpoint + INSERT audit_batch_manifest
        A->>K: Manual ACK offset
    end
```

### 5.2. Failure Path — Consumer Retry → DLT & Audit 1-Byte Tamper Detection

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka (transfer.events)
    participant N2 as notification-service (noti-sms-email)
    participant DLT as Kafka (transfer.events-sms-dlt)
    participant NDB as notification_db
    participant Aud as Auditor / Operator
    participant A as audit-service (8084)
    participant M as MinIO WORM

    Note over K,N2: Scenario A: SMS/Email Gateway fails permanently
    K->>N2: Deliver eventId=E1
    N2--xN2: MockGateway throws transient/permanent error
    N2->>K: @RetryableTopic -> transfer.events-sms-retry-0 (backoff 1s)
    N2->>K: Retry 1..3 exhausted -> transfer.events-sms-dlt
    DLT->>N2: @DltHandler invoked
    N2->>NDB: UPDATE notification_log SET status='DLT', last_error=...

    Note over Aud,M: Scenario B: 1-Byte Tamper Detection on MinIO
    Aud->>A: POST /api/v1/audit/verify
    A->>M: List & stream audit/audit.events/0/*.jsonl
    M-->>A: Tampered line (1 byte changed in amount)
    Note over A: Recompute SHA256(prevHash + canonicalJson(record)) != line.hash
    A-->>Aud: 200 OK { status: "TAMPERED", errors: [{ errorType: "HASH_MISMATCH", objectKey, lineNumber, expectedHash, actualHash }] }
```

---

## 6. Failure-Mode Matrix

| Tình huống lỗi (Failure) | Cách phát hiện (Detection) | Phản ứng hệ thống (System Reaction) | Trạng thái cuối |
| :--- | :--- | :--- | :--- |
| **Kafka broker down khi Outbox Relay đang gửi** | `KafkaTemplate.send().get()` timeout / `ExecutionException` | `TX-MarkSent` tăng `retry_count`, đặt `locked_until = now() + backoff`, ghi `last_error`; giữ `status = 'NEW'` | `outbox_event = NEW` (tự gửi lại khi Kafka sống) |
| **Outbox Relay crash sau Kafka ACK, trước `TX-MarkSent`** | `locked_until` hết hạn sau 30s | Worker khác claim và gửi lại (at-least-once); `notification-service` dedupe theo `PK(event_id, channel)`, `audit-service` ghi bình thường theo offset | Không trùng notification; audit bảo toàn chuỗi |
| **Nhiều instance `payment-service` chạy Outbox Relay song song** | `FOR UPDATE SKIP LOCKED` + `locked_until` | Mỗi instance claim batch hoàn toàn tách biệt, không block nhau | Gửi song song an toàn |
| **Event bị gửi lặp trên `transfer.events`** | `INSERT ... ON CONFLICT (event_id, channel) DO NOTHING` trả `0` rows | Consumer bỏ qua ngay, không ghi thêm `user_inbox`, không bắn lại WS/SMS/Email | Đúng 1 thông báo / kênh |
| **Kênh SMS/Email lỗi nhưng WebSocket/Inbox vẫn khỏe** | 2 consumer group độc lập (`noti-ws-inbox` vs `noti-sms-email`) | `noti-ws-inbox` vẫn giao realtime bình thường; chỉ `noti-sms-email` retry qua `transfer.events-sms-retry-*` → DLT | Cô lập lỗi hoàn toàn |
| **WebSocket client đang offline khi có giao dịch** | `user_inbox` đã commit trước khi đẩy STOMP | STOMP không ném lỗi; client khi mở lại gọi `GET /api/v1/inbox` nhận đủ thông báo chưa đọc | Không mất thông báo |
| **`audit-service` crash sau `putObject` MinIO, trước commit `audit_batch_checkpoint`** | Consumer khởi động lại đọc lại offset cũ; `statObject` phát hiện object đã tồn tại và khớp `fileSha256` | Bỏ qua bước upload lại, tiến hành commit `audit_batch_checkpoint` + `audit_batch_manifest` và ACK Kafka | Không trùng file, chuỗi hash liên tục |
| **Kẻ gian sửa 1 byte hoặc xóa 1 file trên MinIO** | `POST /api/v1/audit/verify` đọc trực tiếp MinIO tính lại toàn bộ chuỗi SHA-256 + kiểm tra manifest/checkpoint | Phát hiện ngay `HASH_MISMATCH` / `PREV_HASH_MISMATCH` / `MISSING_OBJECT` / `OFFSET_GAP` kèm `objectKey` và `lineNumber` | Trả báo cáo `TAMPERED` chi tiết |
| **EOD Reconciliation chạy lại 2 lần cho cùng 1 ngày** | `UNIQUE (recon_date, transfer_id, type)` + `ON CONFLICT DO NOTHING` | Không tạo bản ghi `recon_exception` trùng lặp; trả `newExceptionsRecorded = 0` | Idempotent tuyệt đối |
| **`mock-core-esb` đang `CORE_DOWN` khi chạy EOD** | `GET /core/statements` trả `503` sau khi hết Resilience4j Retry | Job EOD dừng sạch, không ghi sai lệch giả (`MISSING_IN_CORE`), trả `503 CORE_UNAVAILABLE` | Không tạo dữ liệu rác |

---

## 7. Observability & Configuration

### 7.1. Metrics (Micrometer → `/actuator/prometheus`)
- **`payment-service`:**
  - `finflow.outbox.relay.sent.total` (Counter, tag: `topic`).
  - `finflow.outbox.relay.failed.total` (Counter, tag: `topic`).
  - `finflow.outbox.pending.count` (Gauge — số bản ghi `status = 'NEW'`).
  - `finflow.recon.eod.runs.total` (Counter, tag: `outcome = SUCCESS|FAILED`).
  - `finflow.recon.eod.exceptions.total` (Counter, tag: `type = MISSING_IN_CORE|MISSING_IN_PAYMENT|AMOUNT_MISMATCH|STATUS_MISMATCH`).
- **`notification-service`:**
  - `finflow.notification.delivered.total` (Counter, tags: `channel = INBOX_WS|SMS|EMAIL`, `outcome = SENT|DUPLICATE_SKIPPED|FAILED`).
  - `finflow.notification.dlt.total` (Counter, tag: `group = noti-ws-inbox|noti-sms-email`).
- **`audit-service`:**
  - `finflow.audit.batches.written.total` (Counter, tag: `partition`).
  - `finflow.audit.records.written.total` (Counter).
  - `finflow.audit.verify.runs.total` (Counter, tag: `result = VALID|TAMPERED`).

### 7.2. Structured Logging & Trace Propagation
- Outbox Relay ghi `traceparent` và `X-Trace-Id` vào Kafka header từ `outbox_event.trace_id`.
- `notification-service` và `audit-service` dùng interceptor/helper trích xuất `X-Trace-Id` / `traceparent` từ Kafka `ConsumerRecord` headers nạp vào SLF4J `MDC` (`traceId`) trước khi log.
- Tuyệt đối không log số tài khoản gốc ở bất kỳ service nào; giữ nguyên format mask `****1234`.

### 7.3. Dependencies mới trên Spring Boot 4.2 (Maven)
- `payment-service`: `spring-boot-starter-kafka`, `spring-boot-starter-batch` (nếu chọn Spring Batch — xem Open Question #1).
- `notification-service`: `spring-boot-starter-kafka`, `spring-boot-starter-websocket`, `ulid-creator`.
- `audit-service`: `spring-boot-starter-kafka`, `io.minio:minio` (hoặc AWS SDK v2 S3 client — xem Open Question #2), `ulid-creator`.
- Test dependencies (shared / per module): `org.testcontainers:testcontainers-kafka`, `org.testcontainers:testcontainers-minio` (hoặc `GenericContainer("pgsty/minio:...")` đồng bộ với `docker-compose.yml`).

---

## 8. Acceptance Tests (Testcontainers: Kafka + MinIO + PostgreSQL 16)

Tất cả integration & E2E tests chạy trên **Testcontainers thật** (PostgreSQL 16, Apache Kafka KRaft `apache/kafka:3.8.0`, MinIO `pgsty/minio`), không dùng H2 và không mock Kafka/MinIO.

### 8.1. Phần 1 — Outbox Relay (`payment-service`)
1. **`outboxRelay_newEvents_publishesToKafkaWithKeyAndTraceHeaderAndMarksSent`:**
   - **Given:** 1 giao dịch `POST /api/v1/transfers` thành công tạo 3 bản ghi `outbox_event` (`NEW`) cho `transfer.events` và `audit.events` có gắn `trace_id`.
   - **When:** Chạy Outbox Relay (`runOnce` / scheduler).
   - **Then:** Cả 3 bản ghi trong `payment_db` chuyển `status = 'SENT'`, `sent_at != null`, `locked_until = null`. Kafka consumer đọc từ `transfer.events` và `audit.events` nhận đủ 3 message với `record.key() == transferId` và header `X-Trace-Id` / `traceparent` khớp `outbox_event.trace_id`.
2. **`outboxRelay_10ParallelWorkers_eachEventPublishedOnceWithoutBlocking` (Concurrency Test):**
   - **Given:** 30 bản ghi `outbox_event (NEW)` trong `payment_db`.
   - **When:** 10 virtual threads gọi `outboxRelayService.relayOnce()` đồng thời qua `CountDownLatch` (`batchSize = 5`).
   - **Then:** Toàn bộ 30 bản ghi chuyển `SENT`; tổng số message trên Kafka đúng 30 (không gửi trùng do `FOR UPDATE SKIP LOCKED` + `locked_until`).
3. **`outboxRelay_kafkaBrokerUnavailable_doesNotHoldDbPoolAndRetriesWhenRecovered` (Chaos Test):**
   - **Given:** HikariCP `maximum-pool-size = 2`; Kafka broker tạm dừng hoặc timeout ngắn.
   - **When:** Outbox Relay chạy 1 vòng → thất bại khi gửi Kafka.
   - **Then:** `outbox_event` giữ `status = 'NEW'`, `retry_count = 1`, `locked_until > now()`, `last_error != null`, và DB connection pool không bị cạn (`active == 0`). Khi Kafka sẵn sàng và `locked_until` hết hạn, vòng kế tiếp đẩy thành công và chuyển `SENT`.

### 8.2. Phần 2 — `notification-service`
4. **`notification_validTransferEvent_processedByBothGroupsIndependently`:**
   - **Given:** 1 event `TRANSFER_COMPLETED` (`eventId = E1`, `userId = "user-001"`) đẩy vào `transfer.events`.
   - **When:** Cả 2 consumer group `noti-ws-inbox` và `noti-sms-email` xử lý.
   - **Then:** `user_inbox` có đúng 1 bản ghi cho `user-001` (số tài khoản đã mask `****0001`), STOMP client đang subscribe `/topic/users/user-001/notifications` nhận được message realtime; `notification_log` có đúng 3 dòng `SENT` với `(E1, INBOX_WS)`, `(E1, SMS)`, `(E1, EMAIL)`.
5. **`notification_duplicateEventDeliveredTwice_dedupedByUniqueConstraint` (Idempotency Test):**
   - **Given:** Cùng 1 payload với cùng `eventId = E2` bị đẩy vào `transfer.events` 3 lần liên tiếp.
   - **When:** Cả 2 consumer group tiêu thụ cả 3 message.
   - **Then:** `user_inbox` chỉ có **đúng 1** dòng cho `E2`; `notification_log` chỉ có **đúng 1** dòng cho mỗi kênh (`INBOX_WS`, `SMS`, `EMAIL`); STOMP & Mock SMS/Email chỉ gửi **đúng 1 lần**.
6. **`notification_smsGatewayPermanentFailure_retriesAndRoutesToDltWithoutAffectingInbox` (Chaos / DLT Test):**
   - **Given:** Cấu hình Mock SMS/Email gateway luôn ném lỗi cho `userId = "user-fail-sms"`; cấu hình backoff ngắn (`100ms`) trong test.
   - **When:** Đẩy 1 event `TRANSFER_COMPLETED` (`eventId = E3`) của `user-fail-sms` vào `transfer.events`.
   - **Then:** `noti-ws-inbox` **vẫn thành công** (lưu `user_inbox` + `INBOX_WS = SENT`). `noti-sms-email` retry qua các retry topic rồi đẩy message vào `transfer.events-sms-dlt`; `@DltHandler` ghi nhận và cập nhật `notification_log.status = 'DLT'`.

### 8.3. Phần 3 — `audit-service` (SHA-256 Hash Chain + MinIO WORM)
7. **`audit_multipleBatches_writesHashChainedJsonlToMinioAndVerifiesValid`:**
   - **Given:** 15 sự kiện `audit.events` đẩy liên tiếp vào Kafka (chia thành nhiều batch, VD: `max-poll-records = 5`).
   - **When:** `audit-service` tiêu thụ và ghi các file `.jsonl` lên MinIO bucket `finflow-audit-worm`, cập nhật `audit_batch_checkpoint`.
   - **Then:** MinIO chứa các file đúng đường dẫn `audit/audit.events/{p}/{start:020d}-{end:020d}.jsonl`; gọi `POST /api/v1/audit/verify` trả `200 OK` với `status = "VALID"` và `totalRecordsVerified = 15`.
8. **`audit_singleByteTamperedInMinioObject_verifierDetectsImmediately` (Security / Tamper Test):**
   - **Given:** Chuỗi 2 file `.jsonl` hợp lệ đã ghi trên MinIO (đã verify `VALID`).
   - **When:** Tải file đầu tiên xuống, sửa **đúng 1 byte** trong trường `amount` (VD: `1500000.00` → `1500000.01`) rồi ghi đè lại lên MinIO (dùng quyền bypass governance trong test hoặc bucket test cho phép ghi đè để mô phỏng kẻ tấn công có quyền hạ tầng).
   - **Then:** Gọi `POST /api/v1/audit/verify` trả ngay `status = "TAMPERED"` với `errorType = "HASH_MISMATCH"` (và `FILE_SHA256_MISMATCH`), chỉ đích danh `objectKey`, `lineNumber`, `expectedHash`, và `actualHash`.
9. **`audit_missingBatchFileOrDeletedLine_verifierDetectsGap`:**
   - **Given:** Chuỗi 2 file `.jsonl` hợp lệ trên MinIO.
   - **When:** Xóa file thứ nhất khỏi MinIO.
   - **Then:** `POST /api/v1/audit/verify` trả `status = "TAMPERED"` với `MISSING_OBJECT` / `PREV_HASH_MISMATCH`.

### 8.4. Phần 4 — EOD Reconciliation T+0
10. **`eodRecon_allMatched_recordsZeroExceptions`:**
    - **Given:** 5 giao dịch `SUCCESS` (khớp hoàn toàn với `core_ledger_entry`) và 2 giao dịch `FAILED` (không có ở Core) trong cùng ngày `D`.
    - **When:** Gọi `POST /api/v1/reconciliation/eod?date={D}`.
    - **Then:** HTTP `200 OK`, `matchedCount = 5`, `exceptionsDetected = 0`, bảng `recon_exception` trống.
11. **`eodRecon_fourDiscrepancyTypes_detectsAllAndIsIdempotentOnRerun`:**
    - **Given:** Trong ngày `D`, cố tình tạo 4 sai lệch giữa `payment_db` và `core_db`:
      1. Lệnh T1: `payment_db = SUCCESS`, không có trong `core_db` → `MISSING_IN_CORE`.
      2. Lệnh T2: có trong `core_db (POSTED)`, không có trong `payment_db` → `MISSING_IN_PAYMENT`.
      3. Lệnh T3: cả hai đều `SUCCESS`/`POSTED`, nhưng `payment.amount = 1,000,000.00` vs `core.amount = 1,200,000.00` → `AMOUNT_MISMATCH`.
      4. Lệnh T4: `payment.status = FAILED`, nhưng `core.status = POSTED` → `STATUS_MISMATCH`.
    - **When (a):** Gọi `POST /api/v1/reconciliation/eod?date={D}`.
    - **Then (a):** HTTP `200 OK`, `exceptionsDetected = 4`, `newExceptionsRecorded = 4`, `breakdown` có đúng `1` cho mỗi loại; `GET /api/v1/reconciliation/exceptions?date={D}` trả đủ 4 dòng ở trạng thái `OPEN`.
    - **When (b):** Gọi lại `POST /api/v1/reconciliation/eod?date={D}` lần 2.
    - **Then (b):** `newExceptionsRecorded = 0`, bảng `recon_exception` vẫn chỉ có đúng 4 dòng (không trùng lặp).

---

## 9. Open Questions (Cần xác nhận trước khi code Phase 3)

1. **Cơ chế triển khai EOD Reconciliation Job (`payment-service`) trên Spring Boot 4.2:**
   - **Phương án A (Đề xuất):** Triển khai bằng **Spring Batch** (`spring-boot-starter-batch` + `JobLauncher` chạy `eodReconciliationJob` với `reconDate` làm `JobParameters`, có thể chạy kèm bảng metadata `BATCH_*` trong `payment_db` hoặc in-memory job repository nếu muốn giữ `payment_db` gọn) để bám sát blueprint (`Spring Batch T+0`).
   - **Phương án B:** Triển khai bằng service thuần (`EodReconciliationService` + `@Scheduled` cron cuối ngày + `POST /api/v1/reconciliation/eod`) mà không kéo thêm `spring-boot-starter-batch` & 9 bảng `BATCH_*` vào `payment_db`.
   - Bạn ưu tiên Phương án A (Spring Batch thật) hay Phương án B (service thuần gọn nhẹ)?

2. **Thư viện S3/MinIO client cho `audit-service` trên Java 21 / Spring Boot 4.2:**
   - **Đề xuất:** Dùng **AWS SDK for Java v2 (`software.amazon.awssdk:s3`)** cấu hình `endpointOverride` + `forcePathStyle(true)` trỏ tới MinIO (rất ổn định trên Java 21, hỗ trợ đầy đủ S3 Object Lock / `BypassGovernanceRetention`, không xung đột dependency OkHttp/Jackson với Boot 4.2), hoặc dùng **`io.minio:minio`**. Bạn ưu tiên SDK nào?

3. **HTTP status của `POST /api/v1/audit/verify` khi phát hiện `TAMPERED`:**
   - **Đề xuất trong spec (Mục 3.3.A):** Luôn trả `200 OK` với body `{ "status": "TAMPERED", "partitions": [...], "errors": [...] }` (giúp Frontend/UI và script kiểm thử dễ parse báo cáo kiểm toán mà không bị coi là lỗi HTTP). Bạn đồng ý `200 OK` hay muốn trả `409 Conflict` khi `TAMPERED`?

4. **Thứ tự triển khai code Phase 3:**
   - Vì Phase 3 trải rộng trên cả 4 service, đề xuất chia làm 3 bước implement tuần tự (mỗi bước build + test xanh):
     - **Part 1:** Outbox Relay (`payment-service` + Flyway `V3`) + EOD Reconciliation (`mock-core-esb` `GET /core/statements` + `payment-service` EOD job).
     - **Part 2:** `notification-service` (Flyway `V1`, 2 consumer groups, WebSocket/STOMP, `@RetryableTopic` + DLT).
     - **Part 3:** `audit-service` (Flyway `V1`, SHA-256 Hash Chain → MinIO WORM, Verifier API) + Full Phase 3 Testcontainers E2E & Security Audit.
   - Bạn có muốn giữ đúng thứ tự 3 phần này sau khi duyệt spec không?
