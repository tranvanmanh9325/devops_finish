# devops_finish

Hệ thống khám bệnh trực tuyến (đồ án DevOps, đề tài 3).

React → Nginx → API Gateway → 4 service Spring Boot; signaling qua WebSocket (Node.js, thư mục `signaling/`); Keycloak, PostgreSQL,
Redis, RabbitMQ, Coturn. Thiết kế: `docs/superpowers/specs/`.

## Chạy trên máy

Cần Docker (và bash, openssl; trên Windows dùng Git Bash).

```bash
bash infra/make-env.sh --demo     # tạo .env với mật khẩu ngẫu nhiên và bật tài khoản demo
docker compose --env-file .env -f infra/compose.yml up -d --build --wait
```

Mở http://localhost. Tài khoản `patient1`, `patient2`, `doctor1`, `nurse1`, `admin1`, mật khẩu là `SEED_USER_PASSWORD` trong `.env`.

## Kịch bản demo

1. `admin1`: thêm thuốc vào kho.
2. `doctor1`: khai tên, chuyên khoa; mở ca bắt đầu trong vòng 10 phút tới.
3. `patient1`: ghi tiền sử, đặt ca, thanh toán (cổng giả lập), vào phòng khám.
4. `doctor1`: mở phòng khám, gọi video, ghi bệnh án, kê đơn, kết thúc ca.
5. `nurse1`: nhập sinh hiệu, bảo hiểm (BHYT hoặc BHTN), phát thuốc.
6. `patient1`: xem và in hóa đơn ở mục Hóa đơn.
7. `admin1`: xem nhật ký truy cập bệnh án và đơn thuốc.

Ca khám được xác nhận thì có sẵn một đơn thuốc nháp cho bác sĩ, và cả hai bên được nhắc trước giờ khám 60 phút
(`app.remind-before`). Danh sách ca trống được lưu tạm trong Redis tối đa 30 giây. Cùng một lượt đọc đơn thuốc
lặp lại trong một phút chỉ ghi nhật ký một lần.

Chạy demo ngay sau `infra/smoke-test.sh` thì đợi 1 phút: smoke test cố ý làm `nurse1` bị khóa tạm.

Thêm `?relay=1` vào địa chỉ phòng khám (cả hai bên) để ép video đi qua TURN.

| Muốn chứng minh | Cách làm |
|---|---|
| Không trùng lịch | `patient1` và `patient2` cùng bấm đặt một ca trên hai trình duyệt, hoặc `bash infra/demo-double-booking.sh` (máy local) |
| Tự nhả ca khi quá hạn | đặt `APP_HOLD=1m` trong `.env`, chạy lại `up -d`, đặt ca rồi không trả tiền |
| Bệnh án được mã hóa | `docker compose --env-file .env -f infra/compose.yml exec postgres psql -U postgres -d emr_db -c "select diagnosis from medical_record"` |
| Toàn bộ luồng, video qua TURN | `cd frontend && npm ci && npx playwright install chromium && npx playwright test` |

## Kiểm thử

```bash
cd backend && ./mvnw -B test            # JDK 25 và Docker (Testcontainers)
cd frontend && npm test && npm run build
bash infra/smoke-test.sh                # cần hệ thống đang chạy; cố ý khóa nurse1 vài phút
```

## Giám sát

```bash
docker compose --env-file .env -f infra/compose.yml --profile monitoring up -d
```

Grafana: http://127.0.0.1:3000, user `admin`, mật khẩu `GRAFANA_ADMIN_PASSWORD`. Trên VPS vào qua SSH tunnel.
Cảnh báo hiện trong Grafana và Prometheus, chưa gửi email hay tin nhắn.

## Sao lưu

```bash
bash infra/backup.sh                          # backups/telehealth-<giờ>.tar.enc
bash infra/restore.sh <file> --verify         # khôi phục thử vào PostgreSQL tạm
bash infra/restore.sh <file> --replace        # GHI ĐÈ database đang chạy
```

`EMR_ENCRYPTION_KEYS` và `BACKUP_PASSPHRASE` phải cất riêng: mất khóa thì không đọc lại được bệnh án.

## Khi có sự kiện xử lý thất bại

Sự kiện thử lại hết lượt nằm trong hàng đợi `telehealth.dead` (cảnh báo `DeadLetters`). Sửa nguyên nhân rồi chạy
`bash infra/replay-dead.sh`.

## Deploy lên VPS

Thêm tài khoản thử còn thiếu và đặt lại mật khẩu theo `SEED_USER_PASSWORD` (tối thiểu 8 ký tự): `infra/demo-users.sh`, thêm `--ask` để gõ mật khẩu mới.

Trên máy Ubuntu đã có Docker, Compose và Certbot, với tên miền trỏ về IP của máy:

```bash
infra/deploy.sh ten.mien.cua.ban
```

Script tạo `.env.production`, xin chứng chỉ Let's Encrypt (tức là chấp nhận điều khoản của họ), mở UFW, build,
chạy với `infra/compose.prod.yml` (HTTPS, Coturn trên mạng host), đặt lịch gia hạn chứng chỉ và sao lưu hằng ngày.
Firewall của nhà cung cấp cần mở: 22, 80, 443, 3478 (TCP/UDP), 5349 (TCP), 49152-65535 (UDP).

Bản trên VPS bật tài khoản thử. Mật khẩu là `SEED_USER_PASSWORD` trong `.env.production`. Grafana chỉ mở trên máy chủ,
xem qua SSH: `ssh -L 3000:127.0.0.1:3000 ubuntu@<IP>`.
