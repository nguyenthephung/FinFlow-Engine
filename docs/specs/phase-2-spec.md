# Phase 2 — Reconciler Worker (`SKIP LOCKED`) & Maker-Checker (`payment-service`)

> **Trạng thái:** Draft — Chờ review & approve trước khi triển khai code  
> **Nguồn tham chiếu:** [00-master-blueprint.md](00-master-blueprint.md), [phase-1-spec.md](phase-1-spec.md), [.agent/rules/01-architecture-principles.md](../../.agent/rules/01-architecture-principles.md), [.agent/rules/02-spring-boot-conventions.md](../../.agent/rules/02-spring-boot-conventions.md)

---

## 1. Context & Goal

Phase 2 mở rộng **`payment-service` (Port `8081`, DB `payment_db`)** với 2 năng lực cốt lõi của hệ thống thanh toán ngân hàng chịu tải cao, đảm bảo tuyệt đối 2 bất biến **Zero money loss** và **Zero duplicate debit**:

1. **Reconciler Worker (Bộ tự phục hồi giao dịch treo):**
   - Định kỳ quét các giao dịch `PENDING_VERIFY` (do `TIMEOUT_AFTER_DEBIT` / lỗi mạng sau khi gửi) và `PROCESSING` quá hạn (do crash tiến trình giữa `TX1` và `TX2`) bằng `SELECT ... FOR UPDATE SKIP LOCKED` để hỗ trợ chạy nhiều instance `payment-service` song song mà không tranh chấp hay xử lý trùng.
   - Áp dụng mô hình **Claim-and-Release (Lease)** để tuyệt đối **không giữ DB transaction / row lock** khi gọi HTTP sang `mock-core-esb`.
   - Gọi `GET /core/transfers?ref={transferId}` (đã triển khai ở Phase 1) có bọc **Resilience4j Retry** (exponential backoff + jitter, chỉ áp dụng cho lệnh đọc `GET`) theo lịch backoff tăng dần giữa các vòng quét.
   - Tự động chốt giao dịch về `SUCCESS` (nếu Core trả `POSTED`) hoặc `FAILED` (nếu Core trả `404` sau cửa sổ an toàn / `REVERSED`), hoặc leo thang sang `MANUAL_REVIEW` nếu vượt quá số vòng thử tối đa.
   - Bổ sung **Manual Review Resolution API** để Operator đối soát và chốt tay (`SUCCESS` / `FAILED`) các giao dịch ở trạng thái `MANUAL_REVIEW`.

2. **Maker-Checker Workflow (Duyệt 4 mắt cho lệnh > 50,000,000 VND):**
   - Áp dụng ngưỡng `50,000,000.00 VND`: mọi lệnh chuyển tiền `amount > 50,000,000.00` đi qua endpoint công khai `POST /api/v1/transfers` sẽ bị chặn (`422 APPROVAL_REQUIRED`) và phải đi qua luồng Maker-Checker.
   - Thêm bảng `transfer_approval` qua Flyway **`V2__add_transfer_approval.sql`**.
   - Quản lý máy trạng thái chặt chẽ `DRAFT → PENDING_APPROVAL → APPROVED | REJECTED | RETURNED` (và `RETURNED → PENDING_APPROVAL` khi Maker sửa và gửi duyệt lại).
   - Chặn cứng **`checkerId != makerId`** ở cả tầng ứng dụng (`403 Forbidden`) lẫn tầng Database (`CHECK` constraint + `WHERE maker_id <> :checkerId`).
   - Sử dụng **Redisson distributed lock** (`finflow:lock:approval:{id}`) kết hợp **`@Version` Optimistic Locking** và conditional SQL `UPDATE` để đảm bảo khi 2 Checker duyệt cùng lúc chỉ **đúng 1 người thắng**, người còn lại nhận `409 Conflict`.
   - Sau khi `APPROVED` được commit, đẩy lệnh vào **luồng chuyển tiền đồng bộ của Phase 1** (`TransferOrchestrationService`) bên ngoài transaction duyệt, dùng `transfer_idem_key` cố định gắn với `transfer_approval` để đảm bảo idempotency tuyệt đối.

### Phạm vi ngoài Phase 2 (Out of Scope)
- **Phase 3:** Outbox Relay poller đẩy `outbox_event` lên Kafka, `notification-service`, `audit-service` (SHA-256 Hash Chain → MinIO), Spring Batch đối soát cuối ngày T+0 (`recon_exception`).
- **Phase 4:** Frontend Fintech Command Center UI (Maker-Checker Studio, Manual Review queue).
- Không thay đổi schema hay business logic của `mock-core-esb` (đã có sẵn `GET /core/transfers?ref={externalRef}` từ Phase 1).

---

## 2. Rules Touched (from `01-architecture-principles.md`)

| Rule | Áp dụng cụ thể trong Phase 2 |
| :--- | :--- |
| **1. Core is Source of Truth** | Reconciler luôn hỏi `mock-core-esb` (`GET /core/transfers?ref={transferId}`) làm nguồn sự thật để chốt `PENDING_VERIFY` / stale `PROCESSING`. Maker-Checker sau khi `APPROVED` đẩy sang Phase 1 để Core chốt số dư ACID. |
| **2. Short DB Transactions (Tách TX)** | **Reconciler:** Tách thành `TX-Claim` (`FOR UPDATE SKIP LOCKED` + gia hạn lease `next_check_at`) → gọi HTTP `GET /core/transfers` **ngoài** `@Transactional` → `TX-Finalize` (conditional `UPDATE` + `outbox_event`).<br>**Maker-Checker Approve:** Tách thành `TX-Approve` (chốt `APPROVED` + `outbox_event`) → gọi `TransferOrchestrationService` (Phase 1) **ngoài** `@Transactional` → `TX-Link` (gắn `transfer_id`). |
| **3. Timeout ≠ Failed** | Reconciler không bao giờ vội đánh dấu `FAILED` khi inquiry bị timeout / `503` — chỉ tăng `check_attempts`, dời `next_check_at` theo backoff tăng dần, và chuyển `MANUAL_REVIEW` khi hết lượt. Khi Core trả `404` cho `PENDING_VERIFY` quá sớm (trong grace window khi `HIGH_LATENCY` có thể đang xử lý), tiếp tục chờ vòng sau. |
| **4. Idempotency at Every Layer** | Mỗi `transfer_approval` sinh sẵn 1 `transfer_idem_key` (UUID v4, `UNIQUE`) ngay khi tạo; khi `APPROVED` đẩy sang Phase 1 luôn dùng key này làm `Idempotency-Key` → đảm bảo 1 phiếu duyệt chỉ sinh tối đa 1 giao dịch và 1 bút toán tại Core. |
| **5. Money & ID Types** | `transfer_approval.id` là **ULID** (`CHAR(26)`), `amount` là `BigDecimal` (`RoundingMode.HALF_UP`, scale 2) / `NUMERIC(19,2)`. Ngưỡng `50,000,000.00` so sánh bằng `BigDecimal.compareTo(...) > 0`. |
| **6. Transactional Outbox** | Mọi chuyển trạng thái của Reconciler, Manual Review, và Maker-Checker đều ghi `outbox_event` (`status = 'NEW'`) trong cùng DB transaction (`TX-Finalize` / `TX-Approve` / `TX-Decision`). Không gọi `KafkaTemplate.send()`. |
| **7. PII Masking & API Hygiene** | Log và `outbox_event.payload` luôn mask số tài khoản (`****1234`) qua `AccountMasker`. Controller chỉ nhận/trả Java `record` DTO; mọi lỗi tuân thủ RFC 9457 `ProblemDetail` kèm `code` và `traceId`. |
| **8. State-Machine Integrity** | `TransferStatus.canTransitionTo()` kiểm soát mọi chuyển trạng thái Reconciler / Manual Review. Thêm enum `ApprovalStatus.canTransitionTo()` cho Maker-Checker. Mọi câu `UPDATE` trạng thái đều kèm `WHERE id = :id AND status = :expected AND version = :version`. |
| **Retry Policy** | Dùng Resilience4j `Retry` (exponential backoff + jitter) **duy nhất** cho lệnh đọc idempotent `GET /core/transfers?ref={transferId}` trong Reconciler. Tuyệt đối **không** retry `POST /core/transfers`. |
| **Observability & Boundaries** | Propagate W3C `traceparent` cho mỗi lệnh inquiry từ Reconciler; mỗi vòng quét Reconciler tạo trace/correlation ID mới và lưu vào `outbox_event.trace_id`. `payment-service` chỉ truy cập `payment_db`. |

---

## 3. API Contract (`payment-service` — Port `8081`)

### 3.1. Cập nhật hành vi API Phase 1: `POST /api/v1/transfers`
- Nếu `finflow.maker-checker.enabled = true` (mặc định `true` từ Phase 2) và `request.amount.compareTo(thresholdVnd) > 0` (với `thresholdVnd = 50000000.00`):
  - Chặn ngay trước khi lấy lock / mở `TX1`.
  - Trả **`422 Unprocessable Entity`** (`ProblemDetail`):
    ```json
    {
      "type": "https://finflow.io/problems/approval-required",
      "title": "Maker-Checker Approval Required",
      "status": 422,
      "detail": "Transfers above 50,000,000.00 VND require Maker-Checker approval via POST /api/v1/approvals.",
      "code": "APPROVAL_REQUIRED",
      "thresholdVnd": 50000000.00,
      "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
    }
    ```

---

### 3.2. Reconciler & Manual Review APIs

#### A. `GET /api/v1/transfers/manual-review` — Danh sách giao dịch chờ Operator chốt tay
- **Query Params:** `page` (default `0`), `size` (default `20`, max `100`).
- **Response `200 OK`:**
```json
{
  "items": [
    {
      "transferId": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
      "userId": "user-001",
      "status": "MANUAL_REVIEW",
      "fromAccount": "1000000001",
      "toAccount": "1000000002",
      "amount": 1500000.00,
      "fee": 0.00,
      "currency": "VND",
      "coreTxnId": null,
      "failCode": "RECON_MAX_ATTEMPTS_EXCEEDED",
      "checkAttempts": 5,
      "createdAt": "2026-12-06T04:30:00.900Z",
      "updatedAt": "2026-12-06T04:34:05.120Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1
}
```

#### B. `POST /api/v1/transfers/{id}/manual-resolve` — Operator chốt tay giao dịch `MANUAL_REVIEW`
- **Headers:**
  - `X-Operator-Id` *(required)*: Định danh Operator thực hiện đối soát thủ công (non-blank, max 64 ký tự).
  - `traceparent` *(optional)*: W3C Trace Context.
- **Request JSON:**
```json
{
  "resolution": "SUCCESS",
  "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
  "reason": "Verified on Core Banking ledger statement #2026-12-06"
}
```
- **Validation:**
  - `resolution`: bắt buộc, chỉ nhận `"SUCCESS"` hoặc `"FAILED"`.
  - `coreTxnId`: bắt buộc (non-blank, max 64 ký tự) khi `resolution == "SUCCESS"`; phải `null`/rỗng khi `resolution == "FAILED"`.
  - `reason`: bắt buộc (non-blank, max 255 ký tự).
- **Response `200 OK`:** Trả về `TransferResponse` với trạng thái mới (`SUCCESS` hoặc `FAILED`), `coreTxnId` (nếu `SUCCESS`) hoặc `failCode = "MANUAL_RESOLVED_FAILED"` (nếu `FAILED`).
- **Error Responses (`ProblemDetail`):**

| HTTP Status | `code` | Điều kiện |
| :--- | :--- | :--- |
| `400 Bad Request` | `VALIDATION_ERROR` | Thiếu `X-Operator-Id`, sai `resolution`, thiếu `coreTxnId` khi chốt `SUCCESS`, hoặc thiếu `reason`. |
| `404 Not Found` | `TRANSFER_NOT_FOUND` | Không tìm thấy `transfer` theo `id`. |
| `409 Conflict` | `INVALID_TRANSFER_STATE` | `transfer` không ở trạng thái `MANUAL_REVIEW` (VD: đã được chốt trước đó hoặc bị concurrent update). |

#### C. `POST /api/v1/reconciler/run-once` — Kích hoạt 1 chu kỳ quét Reconciler thủ công (Ops / Demo / Test)
- **Headers:** `X-Operator-Id` *(optional, mặc định `"MANUAL_TRIGGER"`)*.
- **Mục đích:** Hỗ trợ Chaos Playground UI và integration test chạy ngay 1 vòng quét mà không cần chờ lịch `@Scheduled`.
- **Response `200 OK`:**
```json
{
  "claimed": 2,
  "resolvedSuccess": 1,
  "resolvedFailed": 0,
  "rescheduled": 1,
  "escalatedManualReview": 0,
  "skippedConcurrent": 0
}
```

---

### 3.3. Maker-Checker Approval APIs

#### A. `POST /api/v1/approvals` — Maker tạo phiếu duyệt lệnh > 50,000,000 VND
- **Headers:**
  - `X-User-Id` *(required)*: `makerId` (non-blank, max 64 ký tự).
- **Request JSON:**
```json
{
  "fromAccount": "1000000001",
  "toAccount": "1000000002",
  "amount": 75000000.00,
  "currency": "VND",
  "description": "Thanh toan hop dong mua thiet bi",
  "submitImmediately": false
}
```
- **Validation:**
  - `fromAccount`, `toAccount`: non-blank, khác nhau, khớp `^[A-Za-z0-9]{6,32}$`.
  - `amount`: `> 50,000,000.00` (`@Digits(integer = 17, fraction = 2)`). Nếu `amount <= 50,000,000.00` → trả `422` (`APPROVAL_THRESHOLD_NOT_MET`).
  - `currency`: mặc định `"VND"` (chỉ hỗ trợ `"VND"`).
  - `description`: tối đa 255 ký tự.
  - `submitImmediately`: mặc định `false` (tạo ở trạng thái `DRAFT`). Nếu `true`, chuyển thẳng sang `PENDING_APPROVAL` và gán `submitted_at = now()`.
- **Response `201 Created`:**
```json
{
  "approvalId": "01JEX6A1B2C3D4E5F6G7H8J9K0",
  "makerId": "maker-01",
  "checkerId": null,
  "fromAccount": "1000000001",
  "toAccount": "1000000002",
  "amount": 75000000.00,
  "currency": "VND",
  "description": "Thanh toan hop dong mua thiet bi",
  "status": "DRAFT",
  "decisionReason": null,
  "transferId": null,
  "version": 0,
  "createdAt": "2026-12-06T05:00:00.100Z",
  "updatedAt": "2026-12-06T05:00:00.100Z",
  "submittedAt": null,
  "decidedAt": null
}
```

#### B. `PUT /api/v1/approvals/{id}` — Maker chỉnh sửa phiếu ở trạng thái `DRAFT` hoặc `RETURNED`
- **Headers:** `X-User-Id` *(required)* — phải trùng `approval.makerId` (nếu khác → `403 APPROVAL_MAKER_MISMATCH`).
- **Request JSON:** `{ "fromAccount", "toAccount", "amount", "currency", "description" }` (cùng rule validation như `POST`, `amount > 50,000,000.00`).
- **Response `200 OK`:** Trả về `ApprovalResponse` đã cập nhật (`version` tăng 1).
- **Lỗi trạng thái:** Nếu không ở `DRAFT` hoặc `RETURNED` → `409 Conflict` (`INVALID_APPROVAL_STATE`).

#### C. `POST /api/v1/approvals/{id}/submit` — Maker gửi phiếu đi duyệt (`DRAFT` / `RETURNED` → `PENDING_APPROVAL`)
- **Headers:** `X-User-Id` *(required)* — phải trùng `approval.makerId` (nếu khác → `403 APPROVAL_MAKER_MISMATCH`).
- **Response `200 OK`:** `ApprovalResponse` với `status = "PENDING_APPROVAL"`, `submittedAt != null`.

#### D. `POST /api/v1/approvals/{id}/approve` — Checker duyệt phiếu & kích hoạt chuyển tiền Phase 1
- **Headers:**
  - `X-User-Id` *(required)*: `checkerId` (non-blank, max 64 ký tự). **Bắt buộc `checkerId != approval.makerId`**.
- **Request JSON *(optional body)*:**
```json
{
  "reason": "Checked invoice #INV-2026-88, approved"
}
```
- **Response `200 OK` (Duyệt thành công & chuyển tiền `SUCCESS`):**
```json
{
  "approval": {
    "approvalId": "01JEX6A1B2C3D4E5F6G7H8J9K0",
    "makerId": "maker-01",
    "checkerId": "checker-01",
    "fromAccount": "1000000001",
    "toAccount": "1000000002",
    "amount": 75000000.00,
    "currency": "VND",
    "description": "Thanh toan hop dong mua thiet bi",
    "status": "APPROVED",
    "decisionReason": "Checked invoice #INV-2026-88, approved",
    "transferId": "01JEX6B9Z8Y7X6W5V4U3T2S1R0",
    "version": 3,
    "createdAt": "2026-12-06T05:00:00.100Z",
    "updatedAt": "2026-12-06T05:02:11.450Z",
    "submittedAt": "2026-12-06T05:00:10.000Z",
    "decidedAt": "2026-12-06T05:02:10.900Z"
  },
  "transfer": {
    "transferId": "01JEX6B9Z8Y7X6W5V4U3T2S1R0",
    "status": "SUCCESS",
    "fromAccount": "1000000001",
    "toAccount": "1000000002",
    "amount": 75000000.00,
    "fee": 0.00,
    "currency": "VND",
    "coreTxnId": "CORE-01JEX6B9Q1W2E3R4T5Y6U7I8O9",
    "failCode": null,
    "createdAt": "2026-12-06T05:02:10.950Z",
    "updatedAt": "2026-12-06T05:02:11.400Z"
  }
}
```
- **Response `202 Accepted` (Duyệt thành công nhưng chuyển tiền sang Core bị timeout → `PENDING_VERIFY`):**
  - Cùng cấu trúc `ApprovalExecutionResponse` với `approval.status = "APPROVED"` và `transfer.status = "PENDING_VERIFY"` (Reconciler sẽ tự chốt sau).
- **Response khi duyệt thành công nhưng Core từ chối nghiệp vụ (`422`) hoặc Core sập (`503`):**
  - Phiếu duyệt **vẫn giữ trạng thái `APPROVED`** và đã gắn `transferId` (không rollback phê duyệt để bảo toàn audit trail).
  - Trả về HTTP status tương ứng (`422` hoặc `503` + `Retry-After`) theo chuẩn RFC 9457 `ProblemDetail`, bổ sung trường `approvalId` và `transferId` để client/UI biết lệnh đã duyệt nhưng thực thi thất bại.

#### E. `POST /api/v1/approvals/{id}/reject` — Checker từ chối phiếu (`PENDING_APPROVAL → REJECTED`)
- **Headers:** `X-User-Id` *(required)* — `checkerId != makerId`.
- **Request JSON:** `{ "reason": "Duplicate invoice" }` (`reason` bắt buộc, non-blank, max 255).
- **Response `200 OK`:** `ApprovalResponse` với `status = "REJECTED"`.

#### F. `POST /api/v1/approvals/{id}/return` — Checker trả lại phiếu cho Maker sửa (`PENDING_APPROVAL → RETURNED`)
- **Headers:** `X-User-Id` *(required)* — `checkerId != makerId`.
- **Request JSON:** `{ "reason": "Wrong beneficiary description, please update" }` (`reason` bắt buộc, non-blank, max 255).
- **Response `200 OK`:** `ApprovalResponse` với `status = "RETURNED"`.

#### G. `GET /api/v1/approvals` & `GET /api/v1/approvals/{id}` — Tra cứu phiếu duyệt
- `GET /api/v1/approvals?status=PENDING_APPROVAL&makerId=maker-01&page=0&size=20` → `200 OK` (danh sách phân trang).
- `GET /api/v1/approvals/{id}` → `200 OK` (`ApprovalResponse`) hoặc `404 Not Found` (`APPROVAL_NOT_FOUND`).

#### H. Tổng hợp mã lỗi Maker-Checker (`ProblemDetail`)

| HTTP Status | `code` | Extra Headers | Điều kiện |
| :--- | :--- | :--- | :--- |
| `400 Bad Request` | `VALIDATION_ERROR` | — | Thiếu `X-User-Id`, sai định dạng tài khoản/số tiền, thiếu `reason` khi reject/return. |
| `403 Forbidden` | `MAKER_CHECKER_SAME_USER` | — | `checkerId` trùng với `makerId` khi gọi `approve` / `reject` / `return`. |
| `403 Forbidden` | `APPROVAL_MAKER_MISMATCH` | — | Người gọi `PUT` hoặc `submit` không phải `makerId` tạo phiếu. |
| `404 Not Found` | `APPROVAL_NOT_FOUND` | — | Không tìm thấy `transfer_approval` theo `id`. |
| `409 Conflict` | `APPROVAL_LOCK_CONTENTION` | `Retry-After: 1` | Không lấy được Redisson lock `finflow:lock:approval:{id}` trong `waitTime` (2s). |
| `409 Conflict` | `APPROVAL_ALREADY_DECIDED` | — | Phiếu đã được Checker khác duyệt/từ chối/trả lại (chặn bởi state check hoặc `@Version`). |
| `409 Conflict` | `INVALID_APPROVAL_STATE` | — | Chuyển trạng thái không hợp lệ (VD: `submit` phiếu đang `APPROVED`, hoặc `PUT` phiếu đang `PENDING_APPROVAL`). |
| `422 Unprocessable Entity` | `APPROVAL_REQUIRED` | — | Gọi `POST /api/v1/transfers` với `amount > 50,000,000.00`. |
| `422 Unprocessable Entity` | `APPROVAL_THRESHOLD_NOT_MET` | — | Tạo/sửa phiếu duyệt với `amount <= 50,000,000.00`. |

---

## 4. Data Model (Flyway DDL, Indexes, Constraints)

Không sửa `V1__init_payment_schema.sql` (đã applied ở Phase 1). Bảng `transfer` ở `V1` đã có sẵn `next_check_at`, `check_attempts`, `version`, và partial index `idx_transfer_reconcile ON transfer (status, next_check_at) WHERE status IN ('PROCESSING', 'PENDING_VERIFY')`.

### `V2__add_transfer_approval.sql` (`payment_db`)
```sql
CREATE TABLE transfer_approval (
    id                CHAR(26)       PRIMARY KEY,
    maker_id          VARCHAR(64)    NOT NULL,
    checker_id        VARCHAR(64),
    from_account      VARCHAR(32)    NOT NULL,
    to_account        VARCHAR(32)    NOT NULL,
    amount            NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    currency          CHAR(3)        NOT NULL DEFAULT 'VND',
    description       VARCHAR(255),
    status            VARCHAR(24)    NOT NULL CHECK (status IN (
                          'DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'RETURNED'
                      )),
    decision_reason   VARCHAR(255),
    transfer_id       CHAR(26)       UNIQUE REFERENCES transfer (id),
    transfer_idem_key UUID           NOT NULL UNIQUE,
    version           BIGINT         NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    submitted_at      TIMESTAMPTZ,
    decided_at        TIMESTAMPTZ,
    CONSTRAINT chk_approval_distinct_accounts CHECK (from_account <> to_account),
    CONSTRAINT chk_approval_checker_not_maker CHECK (checker_id IS NULL OR checker_id <> maker_id)
);

CREATE INDEX idx_approval_status_created ON transfer_approval (status, created_at DESC);
CREATE INDEX idx_approval_maker_created  ON transfer_approval (maker_id, created_at DESC);

-- Hỗ trợ danh sách MANUAL_REVIEW cho Operator
CREATE INDEX idx_transfer_manual_review ON transfer (updated_at DESC)
    WHERE status = 'MANUAL_REVIEW';
```

### Giải thích thiết kế schema
- **`chk_approval_checker_not_maker`:** Ràng buộc cứng ở mức PostgreSQL (`checker_id IS NULL OR checker_id <> maker_id`) làm lớp phòng vệ thứ hai bên cạnh kiểm tra trong Java domain.
- **`transfer_idem_key UUID NOT NULL UNIQUE`:** Được sinh bằng UUID v4 ngay khi tạo phiếu duyệt. Khi phiếu được `APPROVED`, `payment-service` truyền key này vào `TransferOrchestrationService` làm `Idempotency-Key`. Kể cả trong trường hợp lỗi hạ tầng cần khôi phục thực thi cho 1 phiếu `APPROVED` chưa gắn `transfer_id`, `idempotency_key` của Phase 1 vẫn bảo đảm không bao giờ tạo 2 giao dịch.
- **`transfer_id CHAR(26) UNIQUE REFERENCES transfer(id)`:** Khóa ngoại 1-1 trỏ tới giao dịch Phase 1 tương ứng.

---

## 5. Transaction Boundaries & Concurrency Control

### 5.1. Reconciler Worker — Claim-and-Release (`FOR UPDATE SKIP LOCKED`)

Tuyệt đối **KHÔNG** giữ transaction `FOR UPDATE SKIP LOCKED` trong lúc gọi `GET /core/transfers?ref={transferId}`. Mỗi chu kỳ quét chạy theo 3 bước tách biệt:

1. **Bước 1 — `TX-Claim` (`@Transactional`, `ReconcilerTxService.claimDueTransfers`):**
   - Chạy câu query nguyên tử chọn tối đa `batchSize` (mặc định `20`) bản ghi quá hạn và gia hạn lease `next_check_at = now() + leaseSeconds` (mặc định `30s`) để các worker/instance khác không bốc trùng trong thời gian inquiry:
     ```sql
     WITH due AS (
         SELECT id
         FROM transfer
         WHERE status IN ('PENDING_VERIFY', 'PROCESSING')
           AND next_check_at <= now()
         ORDER BY next_check_at ASC
         LIMIT :batchSize
         FOR UPDATE SKIP LOCKED
     )
     UPDATE transfer t
     SET next_check_at = now() + make_interval(secs => :leaseSeconds),
         version = t.version + 1,
         updated_at = now()
     FROM due
     WHERE t.id = due.id
     RETURNING t.*;
     ```
   - **Commit `TX-Claim`** ngay lập tức → nhả DB connection về HikariCP pool và nhả row lock.
   - *(Nếu worker crash ngay sau `TX-Claim` và trước `TX-Finalize`, sau `leaseSeconds` (30s) `next_check_at` lại đến hạn và worker khác tự động bốc lại mà không mất giao dịch.)*

2. **Bước 2 — Gọi Inquiry sang `mock-core-esb` (KHÔNG có `@Transactional`):**
   - Với từng `Transfer` đã claim, gọi `GET {coreBaseUrl}/core/transfers?ref={transferId}` bằng `RestClient` (`connectTimeout = 1000ms`, `readTimeout = 3000ms`), propagate W3C `traceparent`.
   - **Bọc Resilience4j `Retry` (`coreInquiry`)** *(chỉ dùng core library `resilience4j-retry` cấu hình bằng `@Configuration` thuần Spring Boot 4.2, nhất quán với Phase 1)*:
     - `maxAttempts = 3` (1 lần gọi chính + tối đa 2 lần retry trong cùng 1 vòng quét).
     - `IntervalFunction.ofExponentialRandomBackoff(initialInterval = 200ms, multiplier = 2.0, randomizationFactor = 0.5)` (exponential backoff + jitter).
     - `retryExceptions`: `CoreUnavailableException` (HTTP 5xx, `ConnectException`), `CoreTimeoutException` (`SocketTimeoutException` / `ResourceAccessException`).
     - `ignoreExceptions`: `CoreTxnNotFoundException` (HTTP `404` — không retry liên tiếp trong vài trăm ms).
   - **Phân loại kết quả Inquiry:**
     - **Core trả `200 OK` với `status == "POSTED"`** → Đích: **`SUCCESS`** (lưu `coreTxnId`).
     - **Core trả `200 OK` với `status == "REVERSED"`** → Đích: **`FAILED`** (`failCode = "CORE_TXN_REVERSED"`).
     - **Core trả `404 CORE_TXN_NOT_FOUND`:**
       - Kiểm tra cửa sổ an toàn `notFoundGraceSeconds` (mặc định `15s`, tính từ `transfer.createdAt`):
         - Nếu `now() < transfer.createdAt + notFoundGraceSeconds` *(VD: lệnh vừa timeout do `HIGH_LATENCY` dài hơn 3s nhưng Core vẫn đang ngủ trước khi trừ tiền)* → **chưa kết luận `FAILED`**, xử lý như chưa xác định (tăng `check_attempts`, hẹn lại `next_check_at`).
         - Nếu `now() >= transfer.createdAt + notFoundGraceSeconds` → Đích: **`FAILED`** (`failCode = "CORE_TXN_NOT_FOUND"` nếu từ `PENDING_VERIFY`, hoặc `"CRASH_RECOVERY_NOT_FOUND"` nếu từ `PROCESSING`).
     - **Core lỗi `5xx` / timeout / mạng sau khi hết 3 lần `@Retry` nội bộ:**
       - Tính `nextAttempt = transfer.checkAttempts + 1`.
       - Nếu `nextAttempt >= maxAttempts` (mặc định `5`):
         - Nếu trạng thái hiện tại là `PENDING_VERIFY` → Đích: **`MANUAL_REVIEW`** (`failCode = "RECON_MAX_ATTEMPTS_EXCEEDED"`, `next_check_at = NULL`).
         - Nếu trạng thái hiện tại là `PROCESSING` → Chuyển `PROCESSING → PENDING_VERIFY` trước (theo `TransferStatus.canTransitionTo()`), đặt `check_attempts = nextAttempt`, hẹn lại vòng tiếp theo (hoặc nếu vòng sau vẫn fail sẽ sang `MANUAL_REVIEW`).
       - Nếu `nextAttempt < maxAttempts`:
         - Giữ `PENDING_VERIFY` (hoặc chuyển `PROCESSING → PENDING_VERIFY` để thống nhất luồng đối soát), tăng `check_attempts = nextAttempt`, đặt `next_check_at = now() + backoffSchedule[nextAttempt - 1]`.
         - **Lịch backoff tăng dần mặc định (`finflow.reconciler.backoff-seconds`):** `[5, 15, 30, 60, 120]` giây (tất cả đều override được qua `application.yml` để test chạy nhanh).

3. **Bước 3 — `TX-Finalize` (`@Transactional`, `ReconcilerTxService.applyReconciliationOutcome`):**
   - Kiểm tra `currentStatus.canTransitionTo(targetStatus)` (khi có đổi trạng thái).
   - Thực thi conditional update bảo vệ bằng `status` và `version` (của bản ghi sau `TX-Claim`):
     ```sql
     UPDATE transfer
     SET status = :targetStatus,
         core_txn_id = :coreTxnId,
         fail_code = :failCode,
         check_attempts = :newAttempts,
         next_check_at = :nextCheckAt,
         version = version + 1,
         updated_at = now()
     WHERE id = :transferId
       AND status = :expectedStatus
       AND version = :claimedVersion
     ```
   - Nếu `updatedRows == 0`: bản ghi đã bị luồng khác thay đổi (VD: `TX2` ban đầu vừa kịp hoàn tất cho một lệnh `PROCESSING` chậm) → log `WARN` và bỏ qua, **không** ghi outbox trùng.
   - **Đồng bộ `idempotency_key`:**
     - Với `PROCESSING` (crash giữa `TX1` và `TX2`), `idempotency_key` đang kẹt ở `IN_PROGRESS`. Khi Reconciler chốt `SUCCESS` / `FAILED` / `PENDING_VERIFY`, cập nhật `idempotency_key` sang `COMPLETED` với `response_code` (`200` / `503` / `202`) và `response_body` tương ứng để client retry không bị kẹt `409` mãi mãi.
     - Với `PENDING_VERIFY → SUCCESS`, cập nhật `idempotency_key` sang `COMPLETED (200)` kèm `coreTxnId` để client retry cùng `Idempotency-Key` nhận kết quả chốt cuối thay vì `202` cũ.
   - Ghi `outbox_event` khi có chuyển trạng thái (chốt `SUCCESS` / `FAILED` / `MANUAL_REVIEW` hoặc `PROCESSING → PENDING_VERIFY`):
     - `transfer.events` (`TRANSFER_COMPLETED` | `TRANSFER_FAILED` | `TRANSFER_MANUAL_REVIEW` | `TRANSFER_PENDING_VERIFY`).
     - `audit.events` (`TRANSFER_AUDIT_RECORD`, `actorId = "SYSTEM_RECONCILER"`).
   - **Commit `TX-Finalize`**.

---

### 5.2. Maker-Checker — `POST /api/v1/approvals/{id}/approve`

Đảm bảo **2 Checker duyệt cùng lúc chỉ đúng 1 người thắng** và **không giữ DB transaction qua lời gọi Core**:

1. **Bước 0 — Acquire Redisson Lock (ngoài DB transaction):**
   - Lock key: `finflow:lock:approval:{approvalId}`.
   - `RLock.tryLock(waitTime = 2s, leaseTime = 15s, TimeUnit.SECONDS)` (Virtual Thread safe, không dùng `synchronized`).
   - Không lấy được lock trong 2s → ném `ApprovalLockContentionException` (`409 Conflict`, `Retry-After: 1`).
   - Fail-open nếu Redis tạm gián đoạn (log `WARN`), vì PostgreSQL `@Version` + conditional `UPDATE` đảm bảo tính đúng đắn cuối cùng.
   - Luôn `unlock()` trong khối `finally` khi `isHeldByCurrentThread()`.

2. **Bước 1 — `TX-Approve` (`@Transactional`, `ApprovalTxService.approve`):**
   - Đọc `transfer_approval` theo `id` → nếu không tồn tại ném `404 APPROVAL_NOT_FOUND`.
   - Kiểm tra `Objects.equals(approval.getMakerId(), checkerId)` → nếu trùng ném `403 MAKER_CHECKER_SAME_USER`.
   - Kiểm tra `approval.getStatus().canTransitionTo(ApprovalStatus.APPROVED)`:
     - Nếu đang là `APPROVED` / `REJECTED` / `RETURNED` → ném `409 APPROVAL_ALREADY_DECIDED`.
     - Nếu đang là `DRAFT` → ném `409 INVALID_APPROVAL_STATE`.
   - Conditional SQL update với Optimistic Lock + phòng vệ `maker_id <> :checkerId`:
     ```sql
     UPDATE transfer_approval
     SET status = 'APPROVED',
         checker_id = :checkerId,
         decision_reason = :reason,
         decided_at = now(),
         version = version + 1,
         updated_at = now()
     WHERE id = :approvalId
       AND status = 'PENDING_APPROVAL'
       AND version = :expectedVersion
       AND maker_id <> :checkerId
     ```
     Nếu `updatedRows != 1` → ném `409 APPROVAL_ALREADY_DECIDED` (Checker thứ 2 thua cuộc).
   - `INSERT INTO outbox_event` (`topic = 'audit.events'`, `event_key = approvalId`, `event_type = 'APPROVAL_APPROVED'`).
   - **Commit `TX-Approve`** → trả DB connection về pool.

3. **Bước 2 — Đẩy vào luồng chuyển tiền đồng bộ Phase 1 (KHÔNG có `@Transactional`):**
   - Gọi `TransferOrchestrationService.executeApprovedTransfer(command)` *(phương thức nội bộ bỏ qua chốt chặn 50M của public API, giữ nguyên toàn bộ quy trình Phase 1)* với:
     - `userId = approval.getMakerId()`
     - `idempotencyKey = approval.getTransferIdemKey()`
     - `fromAccount`, `toAccount`, `amount`, `currency`, `description` từ `approval`.
   - Luồng Phase 1 thực thi đầy đủ: Redisson `finflow:lock:account:{fromAccount}` → `TX1` → `POST /core/transfers` (Bulkhead + CircuitBreaker, no Retry) → `TX2`.

4. **Bước 3 — `TX-Link` (`@Transactional`, `ApprovalTxService.linkTransfer`):**
   - Cập nhật `transfer_approval SET transfer_id = :transferId, version = version + 1, updated_at = now() WHERE id = :approvalId AND transfer_id IS NULL`.
   - **Commit `TX-Link`**.

5. **Bước 4 — Nhả Redisson Lock `finflow:lock:approval:{approvalId}`.**

> **Ghi chú về thứ tự khóa (Deadlock-free):** `approve` luôn khóa theo thứ tự cố định: `finflow:lock:approval:{approvalId}` (ngoài) → `finflow:lock:account:{fromAccount}` (trong, do Phase 1 nắm giữ). Không có luồng nào khóa ngược thứ tự `account → approval`, nên tuyệt đối không thể xảy ra distributed lock deadlock.

---

## 6. State Machines

### 6.1. `TransferStatus` (Mở rộng thực thi Phase 2 trên Enum Phase 1)

| Trạng thái | Trạng thái kế tiếp hợp lệ (`canTransitionTo`) | Ai kích hoạt trong Phase 2 |
| :--- | :--- | :--- |
| `PROCESSING` | `SUCCESS`, `FAILED`, `PENDING_VERIFY` | Phase 1 `TX2`, hoặc **Reconciler** (khi `next_check_at <= now()` do crash giữa TX1 & TX2) |
| `PENDING_VERIFY` | `SUCCESS`, `FAILED`, `MANUAL_REVIEW` | **Reconciler** (`SKIP LOCKED` + `GET /core/transfers`) |
| `MANUAL_REVIEW` | `SUCCESS`, `FAILED` | **Operator** qua `POST /api/v1/transfers/{id}/manual-resolve` |
| `SUCCESS` | *(Terminal)* | — |
| `FAILED` | *(Terminal)* | — |

### 6.2. `ApprovalStatus` (Mới trong Phase 2)

| Trạng thái | Trạng thái kế tiếp hợp lệ (`canTransitionTo`) | Ai kích hoạt | Điều kiện bắt buộc |
| :--- | :--- | :--- | :--- |
| `DRAFT` | `PENDING_APPROVAL` | Maker (`POST /{id}/submit` hoặc `submitImmediately=true`) | `actorId == makerId` |
| `PENDING_APPROVAL` | `APPROVED`, `REJECTED`, `RETURNED` | Checker (`approve` / `reject` / `return`) | `actorId != makerId`, Redisson lock + `@Version` |
| `RETURNED` | `PENDING_APPROVAL` | Maker (`POST /{id}/submit` sau khi sửa `PUT /{id}`) | `actorId == makerId` |
| `APPROVED` | *(Terminal)* | — | Đẩy sang Phase 1 sync transfer ngay sau commit |
| `REJECTED` | *(Terminal)* | — | — |

Mọi chuyển trạng thái ngoài bảng trên phải ném `IllegalStateTransitionException` trước khi chạy SQL.

---

## 7. Sequence Diagrams

### 7.1. Reconciler Happy Path (`TIMEOUT_AFTER_DEBIT` → `PENDING_VERIFY` → `SUCCESS`)

```mermaid
sequenceDiagram
    autonumber
    participant W as Reconciler Worker
    participant PDB as payment_db
    participant E as mock-core-esb (8082)

    Note over W: Scheduled tick (or POST /api/v1/reconciler/run-once)
    rect rgb(235, 245, 255)
        Note over W,PDB: TX-Claim (Short DB Transaction)
        W->>PDB: SELECT id FROM transfer WHERE status IN ('PENDING_VERIFY','PROCESSING') AND next_check_at <= now() ORDER BY next_check_at ASC LIMIT 20 FOR UPDATE SKIP LOCKED
        W->>PDB: UPDATE transfer SET next_check_at = now() + 30s, version = version + 1 RETURNING *
        PDB-->>W: Claimed [transferId, version=2] — TX Committed (Lock & Conn released)
    end

    Note over W,E: Outside @Transactional — Resilience4j Retry (coreInquiry, exp backoff + jitter)
    W->>E: GET /core/transfers?ref={transferId} (traceparent)
    E-->>W: 200 OK (coreTxnId="CORE-...", status="POSTED")

    rect rgb(235, 255, 235)
        Note over W,PDB: TX-Finalize (Short DB Transaction)
        W->>PDB: UPDATE transfer SET status='SUCCESS', core_txn_id='CORE-...', next_check_at=NULL, version=3 WHERE id=? AND status='PENDING_VERIFY' AND version=2
        W->>PDB: INSERT outbox_event(TRANSFER_COMPLETED) + outbox_event(TRANSFER_AUDIT_RECORD, actor=SYSTEM_RECONCILER)
        PDB-->>W: TX-Finalize Committed
    end
```

### 7.2. Reconciler Failure Path (`CORE_DOWN` → Exhaust Retries → `MANUAL_REVIEW` → Operator Resolve)

```mermaid
sequenceDiagram
    autonumber
    participant W as Reconciler Worker
    participant PDB as payment_db
    participant E as mock-core-esb (8082)
    participant Op as Operator

    Note over E: Chaos Mode = CORE_DOWN (503)
    loop Attempts 1..5 (backoff: 5s, 15s, 30s, 60s, 120s)
        W->>PDB: TX-Claim (FOR UPDATE SKIP LOCKED + lease 30s) -> Commit
        Note over W,E: Resilience4j Retry (3 attempts w/ exp backoff + jitter)
        W->>E: GET /core/transfers?ref={transferId}
        E-->>W: 503 Service Unavailable
        W->>PDB: TX-Finalize: check_attempts++, if < 5 set next_check_at = now() + backoff; if == 5 set status = MANUAL_REVIEW + outbox(TRANSFER_MANUAL_REVIEW)
    end

    Note over Op,PDB: Operator verifies Core ledger out-of-band
    Op->>PDB: POST /api/v1/transfers/{id}/manual-resolve (X-Operator-Id, resolution=SUCCESS, coreTxnId, reason)
    rect rgb(235, 255, 235)
        Note over Op,PDB: Short DB Transaction
        Op->>PDB: UPDATE transfer SET status='SUCCESS', core_txn_id=?, version=version+1 WHERE id=? AND status='MANUAL_REVIEW' AND version=?
        Op->>PDB: INSERT outbox_event(TRANSFER_COMPLETED) + outbox_event(TRANSFER_AUDIT_RECORD, actor=X-Operator-Id)
    end
```

### 7.3. Maker-Checker Happy Path & Concurrent Dual-Checker Race

```mermaid
sequenceDiagram
    autonumber
    participant M as Maker (maker-01)
    participant C1 as Checker 1 (checker-01)
    participant C2 as Checker 2 (checker-02)
    participant P as payment-service
    participant R as Redis (Redisson)
    participant PDB as payment_db
    participant E as mock-core-esb

    M->>P: POST /api/v1/approvals (amount=75,000,000, submitImmediately=false)
    P->>PDB: INSERT transfer_approval(status=DRAFT, transfer_idem_key=UUID)
    P-->>M: 201 Created (approvalId, status=DRAFT)

    M->>P: POST /api/v1/approvals/{id}/submit
    P->>PDB: UPDATE transfer_approval SET status=PENDING_APPROVAL, version=1
    P-->>M: 200 OK (status=PENDING_APPROVAL)

    par Concurrent Approval Race
        C1->>P: POST /api/v1/approvals/{id}/approve (X-User-Id: checker-01)
    and
        C2->>P: POST /api/v1/approvals/{id}/approve (X-User-Id: checker-02)
    end

    P->>R: C1 tryLock("finflow:lock:approval:{id}") -> Acquired
    P->>R: C2 tryLock("finflow:lock:approval:{id}") -> Waiting...

    rect rgb(235, 245, 255)
        Note over P,PDB: TX-Approve (C1 — Short DB TX)
        P->>PDB: UPDATE transfer_approval SET status=APPROVED, checker_id=checker-01, version=2 WHERE id=? AND status=PENDING_APPROVAL AND version=1 AND maker_id<>'checker-01'
        P->>PDB: INSERT outbox_event(APPROVAL_APPROVED)
        PDB-->>P: TX-Approve Committed
    end

    Note over P,E: Outside TX-Approve — Execute Phase 1 Sync Transfer (Idempotency-Key = transfer_idem_key)
    P->>E: POST /core/transfers (X-External-Ref=transferId)
    E-->>P: 200 OK (coreTxnId, POSTED)
    P->>PDB: TX-Link: UPDATE transfer_approval SET transfer_id=? WHERE id=? AND transfer_id IS NULL

    P->>R: C1 unlock("finflow:lock:approval:{id}")
    P-->>C1: 200 OK (approval=APPROVED, transfer=SUCCESS)

    R-->>P: C2 acquires lock (or times out -> 409 APPROVAL_LOCK_CONTENTION)
    P->>PDB: C2 reads transfer_approval -> status is already APPROVED
    P->>R: C2 unlock("finflow:lock:approval:{id}")
    P-->>C2: 409 Conflict (APPROVAL_ALREADY_DECIDED)
```

---

## 8. Failure-Mode Matrix

| Tình huống lỗi (Failure) | Cách phát hiện (Detection) | Phản ứng hệ thống (System Reaction) | Trạng thái cuối | HTTP / Output |
| :--- | :--- | :--- | :--- | :--- |
| **`TIMEOUT_AFTER_DEBIT` ở Phase 1** | Reconciler quét `PENDING_VERIFY` có `next_check_at <= now()` | `TX-Claim` → `GET /core/transfers?ref={id}` trả `200 POSTED` → `TX-Finalize` chốt `SUCCESS` + outbox `TRANSFER_COMPLETED` | `transfer = SUCCESS` | *(Background worker)* |
| **Crash tiến trình giữa `TX1` và `TX2`** | Reconciler quét `PROCESSING` có `next_check_at <= now()` (+30s) | `GET /core/transfers?ref={id}`: nếu `200 POSTED` → `SUCCESS` + `idempotency_key=COMPLETED(200)`; nếu `404` → `FAILED(CRASH_RECOVERY_NOT_FOUND)` + `idempotency_key=COMPLETED(503)` | `SUCCESS` hoặc `FAILED` | *(Background worker)* |
| **`HIGH_LATENCY` dài > 3s, Reconciler gọi inquiry khi Core chưa commit** | `GET /core/transfers` trả `404`, nhưng `now() < created_at + notFoundGraceSeconds` (15s) | Không chốt `FAILED` vội; tăng `check_attempts`, hẹn lại `next_check_at` để vòng sau hỏi lại | `PENDING_VERIFY` (chờ vòng sau) | *(Background worker)* |
| **Core `503` / `CORE_DOWN` trong lúc Reconciler inquiry** | `CoreUnavailableException` / `CoreTimeoutException` | Resilience4j `Retry` thử lại 3 lần (exp backoff + jitter); vẫn lỗi → tăng `check_attempts`, dời `next_check_at` theo `[5s,15s,30s,60s,120s]` | `PENDING_VERIFY` → đến lần 5 chuyển `MANUAL_REVIEW` | *(Background worker)* |
| **Nhiều instance Reconciler chạy song song** | PostgreSQL `FOR UPDATE SKIP LOCKED` + lease `next_check_at = now() + 30s` | Mỗi bản ghi chỉ bị đúng 1 worker claim trong cửa sổ lease; worker khác bỏ qua ngay không bị block | Không trùng inquiry, không trùng outbox | *(Background worker)* |
| **Reconciler crash giữa `TX-Claim` và `TX-Finalize`** | `next_check_at` hết hạn sau `leaseSeconds` (30s) | Worker khác tự động claim lại bản ghi ở chu kỳ tiếp theo | Tự phục hồi | *(Background worker)* |
| **Xung đột `TX-Finalize` của Reconciler với `TX2` đến muộn** | Conditional `UPDATE ... WHERE status = :expected AND version = :claimedVersion` trả `0` rows | Log `WARN`, hủy ghi outbox ở nhánh thua | Giữ kết quả của nhánh thắng | *(Không lỗi dữ liệu)* |
| **2 Operator cùng chốt tay 1 lệnh `MANUAL_REVIEW`** | Conditional `UPDATE ... WHERE status = 'MANUAL_REVIEW' AND version = :v` | Đúng 1 Operator thắng (`200 OK`), người thứ 2 nhận `409 INVALID_TRANSFER_STATE` | `SUCCESS` hoặc `FAILED` (chỉ 1 bộ outbox) | `200 OK` vs `409 Conflict` |
| **Gửi lệnh > 50M trực tiếp qua `POST /api/v1/transfers`** | `amount.compareTo(50_000_000.00) > 0` | Chặn ngay ở tầng API/application trước khi mở TX1 | Không tạo `transfer` | `422` (`APPROVAL_REQUIRED`) |
| **Maker tự duyệt phiếu của mình (`checkerId == makerId`)** | Kiểm tra trong `ApprovalTxService` + DB constraint `chk_approval_checker_not_maker` | Chặn cứng ở cả Java lẫn SQL | Phiếu giữ nguyên `PENDING_APPROVAL` | `403 Forbidden` (`MAKER_CHECKER_SAME_USER`) |
| **2 Checker bấm `approve` cùng lúc** | Redisson lock `finflow:lock:approval:{id}` + `@Version` + `WHERE status = 'PENDING_APPROVAL' AND version = :v` | Đúng 1 Checker thắng và kích hoạt chuyển tiền; Checker còn lại nhận `409 APPROVAL_ALREADY_DECIDED` (hoặc `409 APPROVAL_LOCK_CONTENTION` nếu hết 2s chờ lock) | `APPROVED` (đúng 1 `transfer`, 1 bút toán Core) | `200`/`202` vs `409 Conflict` |
| **Redis sập khi 2 Checker bấm `approve` cùng lúc** | Redisson fail-open → cả 2 vào `TX-Approve` | PostgreSQL `@Version` + `WHERE status = 'PENDING_APPROVAL' AND version = :v` vẫn bảo đảm chỉ 1 Checker update được `1 row` | `APPROVED` (đúng 1 `transfer`, 1 bút toán Core) | `200`/`202` vs `409 Conflict` |
| **Duyệt `APPROVED` thành công nhưng Core bị `TIMEOUT_AFTER_DEBIT`** | Phase 1 `TransferOrchestrationService` trả `202 PENDING_VERIFY` | `TX-Link` gắn `transfer_id`; phiếu duyệt giữ `APPROVED`; Reconciler sẽ tự chốt `transfer` → `SUCCESS` | `approval = APPROVED`, `transfer = PENDING_VERIFY` | `202 Accepted` |
| **Duyệt `APPROVED` thành công nhưng Core từ chối (`422` / `503`)** | Phase 1 trả `FAILED` (`INSUFFICIENT_FUNDS` / `CORE_CIRCUIT_OPEN`) | `TX-Link` gắn `transfer_id`; phiếu duyệt giữ `APPROVED` (bảo toàn audit trail) | `approval = APPROVED`, `transfer = FAILED` | `422` / `503` (`ProblemDetail` có `approvalId`, `transferId`) |
| **Crash tiến trình giữa `TX-Approve` và Bước 2 (gọi Phase 1)** | `transfer_approval` ở trạng thái `APPROVED` nhưng `transfer_id IS NULL` | Không bị mất dữ liệu hay trừ tiền trùng; phiếu có sẵn `transfer_idem_key` (UUID v4) để Operator/recovery re-dispatch an toàn | `APPROVED` (`transfer_id = NULL`, chờ recovery) | Client mất kết nối |

---

## 9. Events (Transactional Outbox)

Tất cả sự kiện Phase 2 tiếp tục ghi vào bảng `outbox_event` (`status = 'NEW'`) trong cùng DB transaction, giữ nguyên quy tắc **mask số tài khoản (`****1234`)**.

### 9.1. Danh sách Event mới / bổ sung

| Topic | Kafka Key (`event_key`) | `event_type` | Phát sinh tại |
| :--- | :--- | :--- | :--- |
| `transfer.events` | `transferId` | `TRANSFER_COMPLETED` | Reconciler `TX-Finalize` (`SUCCESS`) hoặc Manual Resolve (`SUCCESS`) |
| `transfer.events` | `transferId` | `TRANSFER_FAILED` | Reconciler `TX-Finalize` (`FAILED`) hoặc Manual Resolve (`FAILED`) |
| `transfer.events` | `transferId` | `TRANSFER_MANUAL_REVIEW` | Reconciler `TX-Finalize` (hết `maxAttempts` → `MANUAL_REVIEW`) |
| `audit.events` | `transferId` | `TRANSFER_AUDIT_RECORD` | Reconciler (`actorId = SYSTEM_RECONCILER`, `action = TRANSFER_RECONCILED` / `TRANSFER_ESCALATED_MANUAL_REVIEW`) & Manual Resolve (`actorId = operatorId`, `action = TRANSFER_MANUAL_RESOLVED`) |
| `audit.events` | `approvalId` | `APPROVAL_CREATED` | Maker tạo phiếu (`POST /api/v1/approvals`) |
| `audit.events` | `approvalId` | `APPROVAL_SUBMITTED` | Maker gửi duyệt (`submit` hoặc `submitImmediately=true`) |
| `audit.events` | `approvalId` | `APPROVAL_APPROVED` | Checker duyệt (`TX-Approve`) |
| `audit.events` | `approvalId` | `APPROVAL_REJECTED` | Checker từ chối (`reject`) |
| `audit.events` | `approvalId` | `APPROVAL_RETURNED` | Checker trả lại (`return`) |

### 9.2. Payload Schema mẫu (`audit.events` cho Maker-Checker)
```json
{
  "eventId": "01JEX6B9T1A1B2C3D4E5F6G7H8",
  "eventType": "APPROVAL_APPROVED",
  "occurredAt": "2026-12-06T05:02:10.900Z",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "actorId": "checker-01",
  "aggregateType": "TRANSFER_APPROVAL",
  "aggregateId": "01JEX6A1B2C3D4E5F6G7H8J9K0",
  "action": "APPROVAL_APPROVED",
  "makerId": "maker-01",
  "checkerId": "checker-01",
  "fromStatus": "PENDING_APPROVAL",
  "toStatus": "APPROVED",
  "amount": 75000000.00,
  "currency": "VND",
  "fromAccountMasked": "****0001",
  "toAccountMasked": "****0002",
  "reason": "Checked invoice #INV-2026-88, approved"
}
```
*(Payload `transfer.events` và `TRANSFER_AUDIT_RECORD` giữ nguyên schema của Phase 1.)*

---

## 10. Configuration & Observability

### 10.1. Cấu hình `application.yml` (`finflow.*`)
```yaml
finflow:
  reconciler:
    enabled: ${RECONCILER_ENABLED:true}
    poll-interval-ms: ${RECONCILER_POLL_INTERVAL_MS:3000}
    batch-size: ${RECONCILER_BATCH_SIZE:20}
    lease-seconds: ${RECONCILER_LEASE_SECONDS:30}
    max-attempts: ${RECONCILER_MAX_ATTEMPTS:5}
    not-found-grace-seconds: ${RECONCILER_NOT_FOUND_GRACE_SECONDS:15}
    backoff-seconds: [5, 15, 30, 60, 120]
    retry:
      max-attempts: ${RECONCILER_INQUIRY_RETRY_MAX_ATTEMPTS:3}
      initial-interval-ms: ${RECONCILER_INQUIRY_RETRY_INITIAL_MS:200}
      multiplier: ${RECONCILER_INQUIRY_RETRY_MULTIPLIER:2.0}
      randomization-factor: ${RECONCILER_INQUIRY_RETRY_JITTER:0.5}
  maker-checker:
    enabled: ${MAKER_CHECKER_ENABLED:true}
    threshold-vnd: ${MAKER_CHECKER_THRESHOLD_VND:50000000.00}
```

### 10.2. Metrics (Micrometer → `/actuator/prometheus`)
- **Reconciler:**
  - `finflow.reconciler.cycles.total` (Counter).
  - `finflow.reconciler.resolved.total` (Counter, tags: `outcome` = `SUCCESS|FAILED|RESCHEDULED|MANUAL_REVIEW|SKIPPED_CONCURRENT`).
  - `finflow.reconciler.cycle.duration` (Timer).
  - `finflow.transfer.manual_resolved.total` (Counter, tags: `resolution` = `SUCCESS|FAILED`).
  - Platform Resilience4j Retry metrics tự động: `resilience4j_retry_calls_total` (tags: `name="coreInquiry"`, `kind="successful_with_retry|failed_with_retry|..."`).
- **Maker-Checker:**
  - `finflow.approval.decisions.total` (Counter, tags: `decision` = `APPROVED|REJECTED|RETURNED|SELF_APPROVAL_BLOCKED|CONCURRENT_CONFLICT`).

### 10.3. Structured Logging & Tracing
- Mọi log line tuân thủ PII masking (`AccountMasker.mask(...)`) và có `traceId` (MDC):
  - `INFO`: `Reconciler claimed count={} batchSize={}`
  - `INFO`: `Reconciler resolved transferId={} from={} to={} coreTxnId={} attempts={}`
  - `WARN`: `Reconciler escalated transferId={} to MANUAL_REVIEW attempts={} lastError={}`
  - `INFO`: `Manual review resolved transferId={} operatorId={} resolution={} coreTxnId={}`
  - `INFO`: `Approval decision approvalId={} status={} makerId={} checkerId={} amount={} from={} to={}`
  - `WARN`: `Self-approval blocked approvalId={} userId={}`

---

## 11. Acceptance Tests (Given / When / Then)

Tất cả integration & E2E tests chạy trên **Testcontainers** (PostgreSQL 16 + Redis 7 + real `mock-core-esb` process), không dùng H2.

### 11.1. Reconciler & Manual Review Tests
1. **Chaos `TIMEOUT_AFTER_DEBIT` → Reconciler Auto-Recovers to `SUCCESS` (`reconciler_timeoutAfterDebit_recoversPendingVerifyToSuccess`):**
   - **Given:** `mock-core-esb` bật `TIMEOUT_AFTER_DEBIT` (`delayMs = 5000`). Gửi `POST /api/v1/transfers` → nhận `202 Accepted`, `transfer.status = PENDING_VERIFY`, Core đã trừ tiền (`POSTED`).
   - **When:** Chuyển `mock-core-esb` về `NORMAL` (hoặc giữ nguyên vì `GET /core/transfers` không bị delay), cho `next_check_at <= now()` và kích hoạt Reconciler.
   - **Then:** `transfer.status` chuyển thành `SUCCESS` với đúng `coreTxnId`; `outbox_event` sinh thêm `TRANSFER_COMPLETED` + `TRANSFER_AUDIT_RECORD` (`actorId = SYSTEM_RECONCILER`); số dư tại Core không bị trừ thêm lần 2.

2. **Stale `PROCESSING` Crash Recovery (`reconciler_staleProcessing_recoversBothPostedAndNotFound`):**
   - **Given:** Chèn trực tiếp 2 bản ghi `PROCESSING` quá hạn (`next_check_at = now() - 60s`, `idempotency_key.status = IN_PROGRESS`): lệnh A đã có `POSTED` tại Core, lệnh B không tồn tại tại Core (`404`).
   - **When:** Chạy Reconciler.
   - **Then:** Lệnh A → `SUCCESS`, `idempotency_key` → `COMPLETED (200)`. Lệnh B → `FAILED` (`CRASH_RECOVERY_NOT_FOUND`), `idempotency_key` → `COMPLETED (503)`.

3. **Chaos `CORE_DOWN` → Exponential Backoff + Escalate to `MANUAL_REVIEW` + Operator Resolve (`reconciler_coreDownMaxAttempts_escalatesToManualReviewAndOperatorResolves`):**
   - **Given:** `mock-core-esb` bật `CORE_DOWN` (`503`); có 1 giao dịch `PENDING_VERIFY`. Cấu hình test `max-attempts = 3`, backoff ngắn (`[0, 0, 0]`).
   - **When:** Chạy Reconciler đủ 3 vòng (mỗi vòng Resilience4j `Retry` thử lại inquiry).
   - **Then:** Sau vòng 3, `transfer.status = MANUAL_REVIEW`, `check_attempts = 3`, `outbox_event` có `TRANSFER_MANUAL_REVIEW`.
   - **When (b):** Operator gọi `POST /api/v1/transfers/{id}/manual-resolve` với `X-Operator-Id: ops-01`, `resolution = FAILED`, `reason = "Confirmed not posted on core"`.
   - **Then (b):** HTTP `200 OK`, `transfer.status = FAILED`, `outbox_event` có `TRANSFER_FAILED` + `TRANSFER_AUDIT_RECORD` (`actorId = ops-01`). Gọi lại lần 2 → `409 Conflict`.

4. **Concurrent Reconciler Workers (`SKIP LOCKED`) (`reconciler_10ParallelWorkers_eachTransferProcessedOnce`):**
   - **Given:** 10 giao dịch `PENDING_VERIFY` đến hạn trong `payment_db` (Core đã `POSTED`).
   - **When:** Bắn đồng thời 10 luồng gọi `reconcilerService.runOnce()` qua `CountDownLatch`.
   - **Then:** Cả 10 giao dịch đều chuyển `SUCCESS`, mỗi giao dịch chỉ có **đúng 1** `outbox_event` loại `TRANSFER_COMPLETED` (không trùng lặp, không deadlock).

### 11.2. Maker-Checker Tests
5. **Threshold Enforcement (`transfer_above50Million_rejectedWith422ApprovalRequired`):**
   - **Given:** `finflow.maker-checker.enabled = true`, `threshold = 50,000,000.00`.
   - **When:** Gửi `POST /api/v1/transfers` với `amount = 50,000,000.01`.
   - **Then:** HTTP `422 Unprocessable Entity`, `code = APPROVAL_REQUIRED`, không tạo bản ghi `transfer`. (Trong khi `amount = 50,000,000.00` vẫn đi qua bình thường.)

6. **Full Maker-Checker Lifecycle: `DRAFT → RETURNED → PENDING_APPROVAL → APPROVED → Core POSTED` (`approval_returnEditResubmitApprove_executesPhase1Transfer`):**
   - **Given:** Maker `maker-01` tạo phiếu `75,000,000.00` (`DRAFT`), gọi `submit` (`PENDING_APPROVAL`).
   - **When:** Checker `checker-01` gọi `return` (`RETURNED`); Maker sửa description (`PUT`) và `submit` lại (`PENDING_APPROVAL`); Checker `checker-01` gọi `approve`.
   - **Then:** HTTP `200 OK`, `approval.status = APPROVED`, `approval.transferId != null`, `transfer.status = SUCCESS`, số dư tài khoản nguồn tại `core_db` giảm đúng `75,000,000.00`, đầy đủ `outbox_event` audit trail.

7. **Hard Block `checkerId == makerId` (`approval_selfApproval_blocked403AndDbConstraint`):**
   - **Given:** Phiếu ở trạng thái `PENDING_APPROVAL` do `maker-01` tạo.
   - **When:** `maker-01` gọi `approve`, `reject`, hoặc `return`.
   - **Then:** Cả 3 đều trả `403 Forbidden` (`MAKER_CHECKER_SAME_USER`), phiếu giữ nguyên `PENDING_APPROVAL`, không phát sinh chuyển tiền. (Thêm 1 test SQL trực tiếp chứng minh `chk_approval_checker_not_maker` từ chối `UPDATE` với `checker_id = maker_id`.)

8. **Concurrency Test — 10 Checkers Approve Simultaneously (`approval_10ParallelCheckers_onlyOneWinsAndDebitedOnce`):**
   - **Given:** 1 phiếu `PENDING_APPROVAL` số tiền `60,000,000.00` từ `1000000001` sang `1000000002`.
   - **When:** 10 Checker khác nhau (`checker-01`..`checker-10`) cùng bấm `POST /api/v1/approvals/{id}/approve` đồng thời bằng `CountDownLatch`.
   - **Then:** **Đúng 1** Checker nhận `200 OK` (`APPROVED` + `transfer.status = SUCCESS`); **9** Checker còn lại nhận `409 Conflict` (`APPROVAL_ALREADY_DECIDED` hoặc `APPROVAL_LOCK_CONTENTION`); trong `core_db` chỉ có **đúng 1** dòng `core_ledger_entry`, số dư `1000000001` giảm đúng `60,000,000.00`.

---

## 12. Open Questions (Cần xác nhận trước khi code Phase 2)

1. **Tác động tới Phase 1 Acceptance Test #3 (`transfer_insufficientFunds_returns422AndKeepsBreakerClosed`):**
   - Ở Phase 1, test #3 gửi `60,000,000.00 VND` từ tài khoản `1000000005` (số dư `50,000,000.00`) trực tiếp vào `POST /api/v1/transfers`. Khi Phase 2 bật ngưỡng `> 50,000,000.00`, lệnh `60M` sẽ bị chặn `422 APPROVAL_REQUIRED` trước khi tới Core.
   - **Đề xuất:** Trong `Phase1AcceptanceIT`, cập nhật test #3 (VD: chuyển `40M` hai lần hoặc dùng tài khoản `1000000099` / tạo mức chuyển `<= 50M` vượt số dư sau khi rút bớt, hoặc truyền `finflow.maker-checker.enabled=false` riêng cho bộ test Phase 1). Bạn ưu tiên phương án nào?

2. **HTTP status khi `POST /api/v1/approvals/{id}/approve` duyệt thành công (`APPROVED`) nhưng Core từ chối nghiệp vụ (`422 INSUFFICIENT_FUNDS`) hoặc Core sập (`503`):**
   - **Đề xuất trong spec (Mục 3.3.D):** Giữ `approval.status = APPROVED` + gắn `transferId`, và trả HTTP `422`/`503` (`ProblemDetail` có kèm `approvalId` và `transferId`) để đồng nhất với Phase 1.
   - Phương án thay thế: luôn trả `200 OK` kèm body `{ approval: { status: "APPROVED" }, transfer: { status: "FAILED", failCode: "..." } }`. Bạn thích phương án nào hơn?

3. **Cấu hình Resilience4j `Retry` cho `GET /core/transfers`:**
   - Nhất quán với Phase 1 trên Spring Boot 4.2, dùng core library `resilience4j-retry` cấu hình bằng `@Configuration` thuần Spring (`Retry.decorateSupplier(...)` với `IntervalFunction.ofExponentialRandomBackoff`) thay vì annotation `@Retry` của Spring Boot starter (vốn có thể xung đột AOP trên Boot 4.2). Xác nhận tiếp tục theo hướng core library này?
