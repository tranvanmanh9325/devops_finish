# Thiết kế: Hệ thống khám bệnh trực tuyến (đề tài 3)

Trạng thái: đã duyệt ngày 2026-12-22. Đề gốc: `De_Tai_3_Telehealth_Hospital_Management.md` trong repo hunghx/Project-MD5---Devops.

## 1. Mục đích

Đồ án môn DevOps: một hệ thống chạy thật trên VPS, có HTTPS, chứng minh được 4 tiêu chí của đề:

1. Giữ ca khám đúng, tự nhả khi quá hạn thanh toán.
2. Gọi video 1-1 ổn định giữa bác sĩ và bệnh nhân qua HTTPS/WSS.
3. Dữ liệu bệnh án được mã hóa trong database, có nhật ký truy cập đầy đủ.
4. Demo: hai người đặt cùng ca trong một giây không bị trùng; chạy trọn luồng đặt lịch → thanh toán → phòng chờ → video → kê đơn → xem đơn.

## 2. Phạm vi

**Làm:** 4 vai trò (bệnh nhân, bác sĩ, y tá, quản trị); đặt lịch; thanh toán; video; bệnh án; đơn thuốc và kho thuốc; BHYT đơn giản; thông báo; CI/CD; giám sát.

**Không làm:** Kubernetes, chạy nhiều máy, app di động, gọi video nhóm, ghi hình, kết nối BHYT thật, chứng nhận HIPAA.

**Coi là thất bại nếu:** trùng lịch; bác sĩ hoặc bệnh nhân khác đọc được bệnh án không phải của mình; secret bị đẩy lên GitHub; video chỉ chạy được khi hai máy cùng mạng.

## 3. Ràng buộc

- AWS, 2 vCPU, 8GB RAM (đề khuyến nghị 4 vCPU), Ubuntu 22.04 LTS theo đề, SSD 50GB, có tên miền thật.
- React và Java Spring Boot do người làm chọn; phiên bản mới nhất.

## 4. Các phương án đã xét

| Phương án | Được | Mất |
|---|---|---|
| **A. Gateway + 5 service như đề (đã chọn)** | Đúng đề, mỗi phần demo riêng được | Tốn RAM, khởi động chậm |
| B. Gộp còn gateway + 3 service | Nhẹ hơn, ít việc | Lệch đề |

## 5. Kiến trúc

```
Trình duyệt ── 443 ──> Nginx ─┬─ /        React (file tĩnh)
                              ├─ /api ──> gateway ─┬─ emr-service
                              ├─ /auth ─> Keycloak ├─ appointment-service
                              └─ /ws ──> signaling ├─ pharmacy-service
                                                   └─ billing-service
Trình duyệt <── 3478 / 5349 / UDP ──> Coturn
Sự kiện giữa các service: RabbitMQ
```

| Service | Trách nhiệm | Dữ liệu |
|---|---|---|
| gateway (Spring Cloud Gateway) | Định tuyến, kiểm tra JWT, giới hạn tần suất | không |
| emr-service | Hồ sơ bệnh nhân, bệnh án, nhật ký truy cập | `emr_db` |
| appointment-service | Lịch bác sĩ, giữ chỗ, xác nhận, thông báo | `appointment_db`, Redis |
| signaling-service (Node.js, WebSocket, đúng công nghệ đề yêu cầu) | Phòng chờ, trao đổi SDP/ICE, cấp mật khẩu TURN tạm | Bộ nhớ (một bản chạy) |
| pharmacy-service | Danh mục thuốc, đơn thuốc, kho | `pharmacy_db` |
| billing-service | Phí khám, BHYT, hóa đơn, thanh toán | `billing_db` |

- Một PostgreSQL, mỗi service một database và một user riêng. Migration bằng Flyway.
- Đăng nhập: Keycloak (OIDC, React dùng Authorization Code + PKCE). Mỗi service tự kiểm tra JWT, không chỉ tin gateway.
- Phân quyền theo vai trò **và** theo quan hệ: bệnh nhân chỉ xem của mình; bác sĩ chỉ xem bệnh nhân có lịch với mình; y tá xem thông tin hành chính; quản trị quản lý tài khoản và lịch, không xem nội dung bệnh án.

## 6. Đặt lịch (saga kiểu choreography)

1. Appointment đặt khóa Redis `SET slot:{id} NX EX 900`, rồi ghi lịch `PENDING_PAYMENT`.
2. PostgreSQL có unique index trên `slot_id` cho các trạng thái còn hiệu lực. Đây là chốt chặn cuối, kể cả khi Redis mất dữ liệu.
3. Appointment phát `AppointmentHeld`; Billing tạo hóa đơn.
4. Billing phát `PaymentSucceeded` hoặc `PaymentFailed`.
5. Thành công → `CONFIRMED`. Thất bại → `CANCELLED`, xóa khóa.
6. Tác vụ định kỳ chuyển lịch quá hạn sang `EXPIRED`. Thời hạn mặc định 15 phút, cấu hình được để demo (ví dụ 1 phút).
7. Tiền đến sau khi lịch đã hết hạn → phát `RefundRequested`, Billing đánh dấu hoàn tiền.

Sự kiện được ghi vào bảng outbox cùng transaction rồi mới gửi RabbitMQ. Bên nhận xử lý lặp lại không gây sai (lưu `event_id`). Message lỗi vào dead-letter queue.

## 7. Video

- Chỉ bệnh nhân và bác sĩ của lịch `CONFIRMED` vào được phòng, từ 10 phút trước giờ khám.
- Coturn dùng mật khẩu tạm thời (`use-auth-secret`), khai `external-ip=<public>/<private>`, chạy `network_mode: host`.
- Kiểm thử giữa hai mạng khác nhau và có chế độ ép đi qua TURN.
- Đề ghi Node.js hoặc Go cho service này; dùng Spring Boot theo lựa chọn của người làm, **cần hỏi giảng viên**.

## 8. Bảo mật

- Mã hóa AES-256-GCM cho cột nhạy cảm (chẩn đoán, ghi chú, kết quả, tiền sử) bằng JPA converter; lưu kèm phiên bản khóa.
- Nhật ký truy cập chỉ ghi thêm: user của database không có quyền `UPDATE`/`DELETE` trên bảng này. Ghi: ai, hồ sơ nào, hành động, lúc nào, IP.
- Mạng Docker `private-medical-net` đặt `internal: true`; database, Redis, RabbitMQ không map port ra máy chủ.
- Secret nằm trong `.env.production` trên VPS, không commit; repo chỉ có `.env.example`.
- Không ghi dữ liệu bệnh án vào log hoặc URL.
- Cổng mở: 22 (chỉ IP của người làm), 80, 443, 3478 TCP/UDP, 5349, 49152–65535 UDP. Security Group và UFW giống nhau. Lưu ý Docker map port bỏ qua UFW.

## 9. Giao diện

Một ứng dụng React (TypeScript, Vite), màn hình theo vai trò:

- Bệnh nhân: tìm bác sĩ, chọn ca, thanh toán, phòng chờ, video, xem đơn.
- Bác sĩ: lịch hôm nay, phòng khám (video bên cạnh bệnh án), kê đơn.
- Y tá: tiếp nhận, sinh hiệu. Quản trị: tài khoản, lịch, kho thuốc.

Phong cách giao diện chọn bằng skill UI UX Pro Max ở bước dựng frontend.

## 10. Triển khai và vận hành

- Một repo: `backend/` (Maven nhiều module), `frontend/`, `infra/`, `.github/workflows/`, `docs/`.
- Docker Compose trên VPS; chứng chỉ Let's Encrypt, tự gia hạn và nạp lại cho Nginx và Coturn.
- GitHub Actions: test → build image → đẩy GHCR → SSH vào VPS `pull` và `up`. Không build trên VPS. Lỗi thì quay lại tag trước.
- Giám sát: Prometheus, Grafana, Loki, Grafana Alloy (Promtail đã ngừng hỗ trợ từ 2026-03-02). Grafana chỉ vào qua SSH tunnel. Cảnh báo khi service chết, đĩa đầy, lỗi 5xx tăng.
- File đề tài 3 không yêu cầu CI/CD và giám sát; thêm vào vì đây là đồ án DevOps.
- Sao lưu PostgreSQL hằng ngày; khóa mã hóa sao lưu riêng.

Giới hạn RAM (ước tính, chưa đo): 6 service Java khoảng 2,2GB; Keycloak 0,8GB; PostgreSQL 0,6GB; RabbitMQ, Redis, Nginx, Coturn 0,5GB; giám sát 0,9GB. Tổng khoảng 5GB, thêm 4GB swap. Mỗi container Java đặt giới hạn bộ nhớ và `-XX:MaxRAMPercentage`.

## 11. Kiểm thử

- JUnit 5 và Testcontainers (PostgreSQL, Redis, RabbitMQ thật).
- Bài test đồng thời: nhiều request cùng đặt một ca, đúng một request thành công.
- Test phân quyền: người không liên quan nhận 403.
- Test đọc thẳng database thấy dữ liệu đã mã hóa.
- Playwright cho luồng demo đầy đủ.

## 12. Phiên bản dự kiến

| Thành phần | Bản |
|---|---|
| Java | 25 LTS |
| Spring Boot / Spring Cloud | 4.2.1 / 2026.0.1 |
| Maven | 3.10.3 |
| Node / React / Vite / TypeScript | 26 LTS / 19.3.1 / 8.4.5 / 7.1.2 |
| PostgreSQL / Redis / RabbitMQ / Keycloak | 19.0 / 8.12.2 / 4.4.2 / 26.8.4 |
| Nginx / Coturn | 1.30 (stable) / 4.19.2 |
| Prometheus / Grafana / Loki / Alloy | 3.17.0 / 13.4.0 / 3.7.11 / 1.23.0 |

Nguồn: endoflife.date và GitHub releases, ngày 2026-12-22. Khi dựng, nếu một bản mới không tương thích (ví dụ Keycloak với PostgreSQL 19) thì lùi một bản và ghi lý do. Không dùng image tag `latest`.

## 13. Quyết định người viết tự đưa ra (cần duyệt)

- Thanh toán dùng **cổng giả lập** (nút thành công/thất bại), để sẵn chỗ cắm VNPay sandbox sau.
- BHYT: trừ theo tỷ lệ phần trăm trên phí khám.
- Thông báo hiển thị trong app, nằm trong appointment-service; email là phần thêm sau.
- Đơn thuốc lưu PostgreSQL (đề cho phép), không dùng MongoDB.

## 14. Thứ tự làm

1. Khung dự án: repo, gateway, một service, Keycloak, Compose, CI.
2. Video và Coturn trên VPS (rủi ro nhất).
3. Đặt lịch và thanh toán.
4. Bệnh án, mã hóa, nhật ký.
5. Đơn thuốc.
6. Giám sát, sao lưu, kịch bản demo.

Cập nhật 2026-12-22: theo yêu cầu người làm, hoàn thiện mục 2–6 trên máy trước; deploy lên VPS làm sau cùng.

## 15. Để người dựng tự quyết

Cấu trúc package, tên endpoint, lược đồ bảng chi tiết, bố cục màn hình, ngưỡng cảnh báo.
