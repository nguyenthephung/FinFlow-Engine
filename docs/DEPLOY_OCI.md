# Deploy FinFlow Engine: Cloudflare Pages / Vercel + Oracle Cloud (OCI) Always Free + Caddy HTTPS

Kiến trúc triển khai chuẩn Production với chi phí **\$0/tháng**:

| Tầng | Nền tảng | Nhiệm vụ |
|---|---|---|
| **Frontend (`frontend/`)** | **Cloudflare Pages** hoặc **Vercel** | Auto-build từ GitHub, CDN toàn cầu, HTTPS miễn phí |
| **API Gateway & SSL** | **Caddy 2** (trong `docker-compose.prod.yml`) | Reverse proxy 4 microservice + WebSocket `/ws`, tự động cấp & gia hạn SSL Let's Encrypt |
| **Backend + Infra** | **OCI Always Free** (`VM.Standard.A1.Flex`, ARM64 24 GB RAM) | 4 Spring Boot Java 21 (`-Xmx384m` mỗi service) + Postgres 16 + Redis 7 + Kafka KRaft + MinIO WORM |
| **Observability (Tùy chọn)** | Docker Compose `--profile observability` | Prometheus, Grafana, Kafka UI — mặc định tắt nếu VPS < 8 GB RAM, bật trên OCI 24 GB RAM |

---

## Bước 1: Tạo VM Oracle Cloud (OCI) Always Free

1. Đăng nhập [Oracle Cloud Console](https://cloud.oracle.com/) → **Compute** → **Instances** → **Create instance**.
2. Cấu hình:
   - **Name:** `finflow-engine`
   - **Image:** `Canonical Ubuntu 24.04` bản **aarch64 (ARM)**.
   - **Shape:** **Change shape** → **Ampere** → **`VM.Standard.A1.Flex`**:
     - **OCPUs:** `4` (hoặc `2`)
     - **Memory:** `24 GB` (hoặc `12 GB`)
   - **Networking:** Bật **Assign a public IPv4 address**.
   - **SSH keys:** Tải Private Key về máy (vd `~/Downloads/oci-finflow.key`).
   - **Boot volume:** Tick custom size → **`100 GB`** (Always Free miễn phí tới 200 GB).
3. Nhấn **Create**, chờ trạng thái **Running** và copy **Public IP** (vd `140.x.x.x`).

> **Mẹo nếu báo `"Out of host capacity"`:** Đổi **Availability Domain** (AD-1/2/3), giảm tạm xuống `2 OCPU / 12 GB`, hoặc nâng cấp Pay-As-You-Go (vẫn \$0 nếu dùng trong hạn mức Always Free).

---

## Bước 2: Trỏ tên miền miễn phí (DuckDNS / `.id.vn` / `.xyz`) về IP OCI

Caddy cần tên miền trỏ đúng về `<OCI_PUBLIC_IP>` để tự động cấp chứng chỉ SSL Let's Encrypt:

- **Cách 1 — DuckDNS (miễn phí 100%, 30 giây):**
  1. Vào [duckdns.org](https://www.duckdns.org/), đăng nhập bằng GitHub/Google.
  2. Tạo subdomain (vd `finflow-api` → được tên miền `finflow-api.duckdns.org`).
  3. Dán `<OCI_PUBLIC_IP>` vào ô `current ip` → nhấn **update ip**.
- **Cách 2 — Tên miền `.id.vn` / `.xyz` riêng:**
  - Tạo 1 bản ghi **A record**: `api` (hoặc `@`) → `<OCI_PUBLIC_IP>` (nếu dùng Cloudflare DNS, để **DNS only / mây xám** ở lần đầu để Caddy cấp SSL Let's Encrypt xong xuôi).

Kiểm tra DNS đã nhận chưa trên máy Mac:
```bash
dig +short finflow-api.duckdns.org
# Phải trả về đúng <OCI_PUBLIC_IP>
```

---

## Bước 3: Mở cổng `80` & `443` trên OCI Security List và Ubuntu `iptables`

### 3.1. OCI VCN Security List
Vào Instance → **Primary VNIC** → **Subnet** → **Default Security List** → **Ingress Rules** → **Add Ingress Rules**:
- Rule 1: Source `0.0.0.0/0`, Protocol `TCP`, Destination Port `80` (ACME HTTP-01 challenge & redirect HTTPS).
- Rule 2: Source `0.0.0.0/0`, Protocol `TCP`, Destination Port `443` (HTTPS + WSS).

*(Không mở cổng `5432`, `6379`, `9092`, `8081–8084`, `3001`, `8090`, `9001`, `9090` ra internet!)*

### 3.2. SSH vào VM, mở `iptables` Ubuntu & cài Docker

```bash
chmod 400 ~/Downloads/oci-finflow.key
ssh -i ~/Downloads/oci-finflow.key ubuntu@<OCI_PUBLIC_IP>
```

Chạy trên VM OCI:
```bash
# 1. Mở cổng 80 & 443 trên firewall mặc định của Ubuntu OCI
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 80 -j ACCEPT
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 443 -j ACCEPT
sudo apt-get update && sudo apt-get install -y iptables-persistent ca-certificates curl git make
sudo netfilter-persistent save

# 2. Cài Docker Engine & Docker Compose v2
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER
newgrp docker
docker --version && docker compose version
```

---

## Bước 4: Deploy Backend + Infra + Caddy trên VPS OCI

```bash
git clone <URL_REPO_GITHUB_CUA_BAN> finflow-engine
cd finflow-engine
```

### 4.1. Tạo file `.env` (thay `finflow-api.duckdns.org` bằng tên miền của bạn)

```bash
cat > .env <<EOF
COMPOSE_PROJECT_NAME=finflow-prod

# Domain API cho Caddy tự cấp SSL Let's Encrypt
API_DOMAIN=finflow-api.duckdns.org

# Ban đầu để * để test nhanh; sau khi có URL Vercel/CF Pages thì khóa lại vd https://finflow-engine.pages.dev
FRONTEND_ORIGIN=*
WS_ALLOWED_ORIGIN_PATTERNS=*

# Mật khẩu ngẫu nhiên cho toàn bộ dịch vụ nội bộ
POSTGRES_USER=finflow_admin
POSTGRES_PASSWORD=$(openssl rand -hex 16)
PAYMENT_DB_PASSWORD=$(openssl rand -hex 16)
CORE_DB_PASSWORD=$(openssl rand -hex 16)
NOTIFICATION_DB_PASSWORD=$(openssl rand -hex 16)
AUDIT_DB_PASSWORD=$(openssl rand -hex 16)

REDIS_PASSWORD=$(openssl rand -hex 16)

MINIO_ROOT_USER=finflow_admin
MINIO_ROOT_PASSWORD=$(openssl rand -hex 16)
MINIO_AUDIT_BUCKET=finflow-audit-worm

GRAFANA_ADMIN_USER=admin
GRAFANA_ADMIN_PASSWORD=$(openssl rand -hex 12)

OPS_BIND_ADDR=127.0.0.1
EOF
```

### 4.2. Khởi chạy Docker Compose

- **Nếu VPS ≥ 8 GB RAM (như OCI Always Free 24 GB RAM) — bật full cả Prometheus + Grafana + Kafka UI:**
  ```bash
  make prod-up-obs
  # (tương đương: docker compose -f docker-compose.prod.yml --env-file .env --profile observability up -d --build)
  ```
- **Nếu VPS < 8 GB RAM — chạy bản gọn (tắt Prometheus, Grafana, Kafka UI, mỗi Spring Boot giới hạn `-Xmx384m`):**
  ```bash
  make prod-up
  # (tương đương: docker compose -f docker-compose.prod.yml --env-file .env up -d --build)
  ```

Chờ ~2–4 phút ở lần build đầu, kiểm tra toàn bộ container `healthy` và test HTTPS:
```bash
make prod-ps
curl -s https://finflow-api.duckdns.org/health
curl -s https://finflow-api.duckdns.org/ops/payment/actuator/health
```
Nếu trả về `ok` và `{"status":"UP",...}` qua **`https://`** là Caddy đã tự cấp SSL Let's Encrypt thành công!

---

## Bước 5: Deploy Frontend (`frontend/`) lên Cloudflare Pages hoặc Vercel

### Cách A — Cloudflare Pages (khuyên dùng)
1. Vào [Cloudflare Dashboard](https://dash.cloudflare.com/) → **Workers & Pages** → **Create** → **Pages** → **Connect to Git**.
2. Chọn repo GitHub `FinFlow Engine` và cấu hình:
   - **Production branch:** `main`
   - **Root directory (advanced):** `frontend`
   - **Build command:** `npm run build`
   - **Build output directory:** `dist`
3. Thêm **Environment variable** (Production & Preview):
   - `VITE_API_BASE_URL` = `https://finflow-api.duckdns.org` *(không có dấu `/` ở cuối)*
4. Nhấn **Save and Deploy** → sau ~30 giây bạn nhận được link HTTPS `https://<project>.pages.dev`.

### Cách B — Vercel
1. Vào [vercel.com/new](https://vercel.com/new) → Import repo GitHub `FinFlow Engine`.
2. Cấu hình:
   - **Root Directory:** `frontend`
   - **Framework Preset:** `Vite`
   - **Build Command:** `npm run build` · **Output Directory:** `dist`
3. Thêm **Environment Variable**:
   - `VITE_API_BASE_URL` = `https://finflow-api.duckdns.org`
4. Nhấn **Deploy** → nhận link HTTPS `https://<project>.vercel.app`.

### Khóa chặt CORS sau khi có URL Frontend (khuyến nghị)
Quay lại VM OCI, sửa `FRONTEND_ORIGIN` trong `.env` thành đúng URL Cloudflare Pages / Vercel (vd `https://finflow.pages.dev`) rồi reload Caddy:
```bash
sed -i 's|^FRONTEND_ORIGIN=.*|FRONTEND_ORIGIN=https://finflow.pages.dev|' .env
docker compose -f docker-compose.prod.yml --env-file .env up -d caddy
```

---

## Bước 6: Truy cập Grafana, Kafka UI, MinIO, Prometheus qua SSH Tunnel

Khi chạy với `make prod-up-obs`, các cổng quản trị chỉ lắng nghe trên `127.0.0.1` của VM. Mở terminal trên máy Mac:

```bash
ssh -i ~/Downloads/oci-finflow.key -N \
  -L 3001:127.0.0.1:3001 \
  -L 8090:127.0.0.1:8090 \
  -L 9001:127.0.0.1:9001 \
  -L 9090:127.0.0.1:9090 \
  ubuntu@<OCI_PUBLIC_IP>
```

Mở trên trình duyệt máy Mac:
- **Grafana:** http://localhost:3001 *(lấy pass bằng `grep GRAFANA_ADMIN_PASSWORD .env` trên VM)*
- **Kafka UI:** http://localhost:8090
- **MinIO Console:** http://localhost:9001
- **Prometheus:** http://localhost:9090

---

## Lệnh vận hành nhanh trên VPS

```bash
# Cập nhật code mới nhất từ GitHub
git pull origin main && make prod-up-obs   # hoặc: make prod-up

# Xem log Caddy (kiểm tra cấp SSL) hoặc 1 service cụ thể
docker compose -f docker-compose.prod.yml logs -f caddy
docker compose -f docker-compose.prod.yml logs -f payment-service

# Xem mức tiêu thụ RAM thực tế của các container
docker stats --no-stream
```
