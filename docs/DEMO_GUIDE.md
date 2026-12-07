# FinFlow Engine — Kịch Bản Live Demo 5 Phút (Phỏng Vấn & Review)

Tài liệu này là kịch bản trình diễn thực tế dành cho buổi phỏng vấn với **Tech Lead / Engineering Manager / HR** — giúp bạn dẫn dắt từ **bài toán nghiệp vụ ngân hàng** sang **cơ chế hệ thống phân tán**, kết hợp trực tiếp với nút **`Demo Playbook`** tích hợp sẵn trên giao diện.

---

## 0. Chuẩn bị trước buổi demo (30 giây)

Mở 2 terminal tại thư mục gốc dự án:

```bash
# Terminal 1: Khởi động hạ tầng (Postgres, Redis, Kafka, MinIO, Prometheus, Grafana) + 4 microservices
make demo-up

# Terminal 2: Khởi động Treasury Operations Console (http://localhost:3000)
make run-frontend
```

Kiểm tra nhanh tại **http://localhost:3000**:
- Ở góc dưới Sidebar trái: cả 4 chấm sức khỏe (`8081`, `8082`, `8083`, `8084`) đều xanh **`UP`**.
- Thẻ **Real-Time Connection** hiển thị xanh **`Connected`** (WebSocket STOMP).

> **Câu mở đầu gợi ý (15 giây):**
> *"FinFlow Engine là hệ thống mô phỏng chuyển khoản ngân hàng nội bộ mà em thiết kế xoay quanh 2 bất biến tuyệt đối: **không mất tiền** và **không trừ tiền hai lần**. Hệ thống tách làm 2 mặt phẳng: Synchronous Plane cho đường đi của tiền, và Asynchronous Plane cho thông báo real-time, audit chống sửa xóa (WORM) và đối soát cuối ngày."*

---

## 1. Kịch bản 01 — Chống trừ tiền 2 lần (Double-Submit & Idempotency Storm) (~60 giây)

**Bài toán nghiệp vụ:** Khách bấm chuyển khoản liên tục khi mạng chập chờn hoặc mobile app tự retry.

1. Bấm nút **`Demo Playbook`** (góc trên bên phải) → chọn **Scenario 01 (`Load Scenario`)**.
   - Hệ thống tự điền `100,000 VND` (`****0001 → ****0002`) và sinh sẵn 1 `Idempotency-Key` (UUID v4).
2. Bấm **`Fire 5x Duplicate Requests`**.
3. Chỉ vào 2 điểm ăn tiền trên màn hình:
   - **Bảng 5x Duplicate Storm:** 1 request chính (`200`), các request song song còn lại nhận `409 IN_PROGRESS` hoặc `200 Replayed`.
   - **Thanh Before / After Balance Delta:** Hiển thị số dư tài khoản nguồn giảm **đúng `-100,000 VND`** kèm nhãn xanh **`Verified: Core debited exactly once`**.
4. Bấm thêm nút **`Submit Transfer`** 1 lần nữa (giữ nguyên key):
   - Nhận **`HTTP 200` + `Replayed`** (~15 ms) kèm giải thích: *"Trả từ cache Idempotency — Core Banking không bị trừ tiền lần 2"*.
5. Nhìn sang phải (**Live Notifications**): đúng **1 thông báo** đẩy real-time qua WebSocket STOMP.

> **Điểm nhấn kỹ thuật:** Bảo vệ đa tầng — `payment-service` khóa theo `PK(user_id, idem_key)` + SHA-256 `request_hash`, còn `mock-core-esb` khóa theo `UNIQUE(external_ref)` và trừ tiền điều kiện `WHERE balance >= :amt` kèm khóa tài khoản theo thứ tự tăng dần để tránh deadlock.

---

## 2. Kịch bản 02–05 — Các ca biên Validation & Idempotency (Tùy chọn test thêm ~45 giây)

Trong **`Demo Playbook`** (nhóm lọc **Validation & Idempotency**), bạn có thêm 4 kịch bản mẫu sẵn để người phỏng vấn tự bấm kiểm chứng các luật biên:
- **Scenario 02 — Idempotency Key Reuse (`422 IDEMPOTENCY_KEY_REUSED`):** Gửi lệnh 1 (`100,000 VND`), giữ nguyên key nhưng đổi `Amount` thành `250000.00` rồi gửi lại → chặn lệch SHA-256 `request_hash`.
- **Scenario 03 — Frozen Account (`422 ACCOUNT_FROZEN`):** Tài khoản nguồn `****0099` (`FROZEN`) → Core Banking chặn ngay, số dư giữ nguyên.
- **Scenario 04 — Insufficient Funds (`422 INSUFFICIENT_FUNDS`):** Tài khoản `****0005` (`50M VND`) gửi `30M` lần 1 (còn 20M), bấm `New Key` rồi gửi `30M` lần 2 → Core chặn thấu chi bằng `WHERE balance >= :amt`.
- **Scenario 05 — Self-Transfer (`****0001 → ****0001`):** Chặn ngay ở tầng validation của `payment-service` trước khi chạm Core.

---

## 3. Kịch bản 06 — Phê duyệt 4 mắt > 50 triệu VND (Maker-Checker) (~60 giây)

**Bài toán nghiệp vụ:** Giao dịch giá trị lớn vượt ngưỡng 50,000,000 VND phải có 2 người kiểm soát độc lập (Segregation of Duties).

1. Mở **`Demo Playbook`** → chọn **Scenario 06 (`Load Scenario`)**.
   - Vai trò trên thanh top bar tự chuyển sang **`Maker (maker-01)`**, form chuyển khoản điền `75,000,000 VND`, và form tạo yêu cầu ở **Approval Queue** tự mở sẵn.
2. *(Tùy chọn)* Bấm **`Submit Transfer`** bên trái → hệ thống chặn ngay **`HTTP 422 APPROVAL_REQUIRED`**.
3. Ở **Approval Queue** bên phải, bấm **`Create Request`** (với tư cách `maker-01`).
4. Thử bấm **`Approve`** khi vẫn đang là **`maker-01`** → backend chặn ngay **`HTTP 403 MAKER_CHECKER_SAME_USER`** (chứng minh luật phân quyền được enforce ở server, không chỉ ẩn nút trên UI).
5. Chuyển nút vai trò trên top bar sang **`Checker (checker-01)`** → bấm **`Approve`** → giao dịch được thanh toán ngay và trả về `transferId` bấm nhảy sang X-Ray được.

---

## 4. Kịch bản 07–08 — High Latency & Core Bank treo sau khi trừ tiền (`TIMEOUT_AFTER_DEBIT`) + X-Ray (~90 giây)

- *(Tùy chọn)* **Scenario 07 (`HIGH_LATENCY 1500 ms`):** Bật độ trễ 1.5s trước khi commit ở Core → gửi lệnh vẫn `200 SUCCESS` mượt mà, chứng minh tách `TX1/TX2` ngoài `@Transactional` không làm nghẽn HikariCP.

**Bài toán nghiệp vụ (Scenario 08):** Nguy hiểm nhất trong thanh toán là Core Banking đã trừ tiền nhưng phản hồi bị timeout — nếu hệ thống vội báo `FAILED` để khách chuyển lại thì khách sẽ mất tiền 2 lần.

1. Mở **`Demo Playbook`** → chọn **Scenario 08 (`Load Scenario`)**.
   - Tự chuyển sang tab **Chaos & Resilience** và chọn sẵn **`TIMEOUT_AFTER_DEBIT` (`5000 ms`)**.
2. Bấm **`Apply TIMEOUT_AFTER_DEBIT`**.
3. Chuyển sang tab **Internal Transfers**, bấm **`New Key`** (nếu cần) rồi bấm **`Submit Transfer`**.
   - Sau ~3 giây (read timeout), UI trả về **`HTTP 202` + `PENDING_VERIFY` màu vàng (amber)** — tuyệt đối không báo đỏ `FAILED`.
4. Quay lại **Chaos & Resilience**:
   - Bấm **`Reset to Normal`**.
   - Bấm **`Trigger Reconciler Run-Once`** → xem bộ đếm `resolvedSuccess: 1` (Reconciler dùng `FOR UPDATE SKIP LOCKED` hỏi lại Core theo `externalRef`, thấy đã `POSTED` nên chốt `SUCCESS` mà không trừ thêm).
5. Bấm sang tab **Transaction X-Ray**, chọn giao dịch vừa rồi → cho người phỏng vấn xem trọn **6 giai đoạn nối liền bằng `traceId`**:
   - `TX1 (Idempotency) → ESB Core Ledger → TX2/Reconciler → Outbox Relay → Notification Delivery → Audit WORM Hash Chain`.

---

## 5. Kịch bản 09 — Core Bank sập & Circuit Breaker Fail-Fast (~45 giây)

**Bài toán nghiệp vụ:** Khi Core Banking sập hẳn, không được để thread và DB connection pool bị treo dây chuyền.

1. Mở **`Demo Playbook`** → chọn **Scenario 09 (`Load Scenario`)** → bấm **`Apply CORE_DOWN`**.
2. Sang tab **Internal Transfers**, bấm gửi liên tiếp 5–6 lệnh (bấm `New Key` giữa các lần).
3. Quay lại **Chaos & Resilience** → thấy **Resilience4j Circuit Breaker** chuyển sang đỏ **`OPEN`**.
4. Gửi thêm 1 lệnh → thấy phản hồi tức thì **`HTTP 503`** kèm bộ đếm ngược **`Retry in Xs`**, `Fail-fast (503)` tăng lên và không hề gọi xuống Core.
5. Nhớ bấm **`Reset to Normal`** sau khi xong.

---

## 6. Kịch bản 10 — Audit WORM chống sửa xóa & Đối soát cuối ngày EOD T+0 (~45 giây)

**Bài toán nghiệp vụ:** Đáp ứng kiểm toán tuân thủ (không ai kể cả DBA sửa được log giao dịch) và phát hiện lệch sổ cuối ngày.

1. Mở **`Demo Playbook`** → chọn **Scenario 10 (`Load Scenario`)** (chuyển sang tab **Audit & EOD Recon**).
2. Bấm **`Run Integrity Check`** → `audit-service` tải toàn bộ file snapshot từ MinIO WORM, tính lại chuỗi `SHA-256(prevHash || canonicalPayload)` từ genesis và trả về banner xanh **`CHAIN VALID`**.
3. Bấm **`Trigger EOD Reconciliation`** → đối chiếu toàn bộ giao dịch trong ngày giữa `payment_db` và `core_db` và hiển thị tóm tắt `Matched / Exceptions`.

---

## 7. Bộ câu hỏi phỏng vấn hay gặp & Cách trả lời ngắn gọn

| Câu hỏi thường gặp | Ý trả lời trọng tâm |
|---|---|
| **Tại sao gửi trùng `Idempotency-Key` lại trả `200 Replayed` thay vì `409`?** | `409 Conflict` chỉ dùng khi request đầu tiên **đang bay dở (`IN_PROGRESS`)** để ngăn xử lý song song. Khi request đầu đã xong (`COMPLETED`), trả `200` kèm response gốc (`X-Idempotent-Replayed: true`) giúp client nhận lại kết quả an toàn khi bị rớt mạng lúc nhận response, mà không trừ tiền lần 2. |
| **Tại sao phải tách `TX1` và `TX2` thay vì bọc 1 `@Transactional`?** | Nếu bọc HTTP call xuống Core Banking trong `@Transactional`, khi Core chậm 5 giây thì toàn bộ HikariCP connection pool bị giữ chặt và chết dây chuyền toàn service. Tách `TX1` (commit ngay) → gọi HTTP ngoài transaction → `TX2` giữ thời gian giữ DB connection ở mức vài millisecond (đã chứng minh bằng `Phase1HikariPoolIT` với pool size = 2). |
| **Tại sao không dùng `@Retry` cho `POST /api/v1/transfers`?** | Retry mù trên lệnh ghi tiền là nguyên nhân kinh điển gây trừ tiền 2 lần khi timeout xảy ra sau commit. FinFlow chỉ cho phép `@Retry` trên các lệnh đọc idempotent (`GET /core/transfers?ref=...` của Reconciler). |
| **Tại sao dùng Transactional Outbox thay vì gọi `KafkaTemplate.send()` trực tiếp?** | Tránh lỗi dual-write (DB commit xong nhưng Kafka sập hoặc ngược lại). Ghi bảng `outbox_event` trong cùng DB transaction của `TX2` đảm bảo tính nguyên tử; relay worker sẽ đẩy lên Kafka theo cơ chế at-least-once, còn consumer dedupe theo `eventId` (ULID). |
| **Nếu MinIO/Audit log bị sửa 1 byte thì hệ thống phát hiện thế nào?** | Mỗi bản ghi audit tính `hash = SHA-256(prevHash || canonicalPayload)` nối chuỗi theo từng partition. API `POST /api/v1/audit/verify` đọc lại toàn bộ từ MinIO và tính lại chuỗi; chỉ cần sai 1 byte là báo **`TAMPERED`** kèm chính xác `objectKey`, `lineNumber`, `offset`, `expectedHash` và `actualHash`. |
