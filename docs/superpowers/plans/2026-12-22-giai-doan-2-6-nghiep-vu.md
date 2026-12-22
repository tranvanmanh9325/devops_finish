# Kế hoạch giai đoạn 2–6: hoàn thiện hệ thống, deploy sau cùng

**Spec:** `docs/superpowers/specs/2026-12-22-telehealth-design.md`. Người làm yêu cầu ngày 2026-12-22: hoàn thiện mọi thứ trước, deploy VPS sau cùng. Thực hiện trực tiếp, TDD.

## Ràng buộc chung

- Group `vn.telehealth`; không commit thẳng vào `main`; không dùng image tag `latest`; không commit `.env*` trừ `.env.example`.
- Chỉ Nginx mở cổng ra ngoài. Coturn mở cổng TURN. Grafana chỉ bind `127.0.0.1`.
- Mỗi service tự kiểm tra JWT. Không ghi dữ liệu bệnh án vào log, URL hoặc message.
- Chạy Maven bằng `JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-25.0.5.8-hotspot"`.

## Quyết định

- Module `backend/common`: bảo mật JWT, lỗi API, outbox/inbox RabbitMQ, dùng chung cho các service.
- `emr-service` dùng JPA (converter mã hóa theo spec); service khác dùng `JdbcClient`.
- `emr` và `pharmacy` biết quan hệ bác sĩ–bệnh nhân qua sự kiện `appointment.confirmed`.
- `signaling` hỏi `appointment-service` bằng chính token của người dùng.
- Database tạo bằng service một lần `db-init`, chạy lại được, nên không cần xóa volume cũ.
- App kết nối `emr_db` bằng user `emr_app`, không phải chủ bảng, để nhật ký chỉ ghi thêm.
- Nginx ghi đè `X-Forwarded-For` và gửi `X-Real-IP` để IP trong nhật ký không giả được.
- Tài khoản do quản trị tạo trong Keycloak.

## Việc

### 1. common + appointment-service + billing-service
API (qua gateway, tiền tố `/api/appointments`, `/api/billing`):

- `PUT /doctors/me` (DOCTOR: tên, chuyên khoa); `GET /doctors`; `PUT /doctors/{id}/fee` (ADMIN).
- `POST /slots` (DOCTOR cho mình, ADMIN cho bất kỳ); `GET /slots?doctorId=`.
- `POST /` (PATIENT giữ chỗ) → 201, trùng → 409; `GET /mine`; `GET /{id}` (người trong cuộc, y tá); `POST /{id}/cancel`; `POST /{id}/complete` (DOCTOR); `GET /today` (NURSE, ADMIN); `GET /notifications`.
- `GET /invoices/mine`; `POST /invoices/{appointmentId}/pay {success}`; `PUT /insurance/{patientId} {cardNumber, percent}` (NURSE, ADMIN).

Test (Testcontainers PostgreSQL, Redis, RabbitMQ): 20 request cùng đặt một ca chỉ 1 thành công, cả khi Redis bị xóa; quá hạn → `EXPIRED` và đặt lại được; thanh toán thành công → `CONFIRMED`; thất bại → `CANCELLED`; tiền đến trễ → hoàn tiền; sự kiện gửi lặp không đổi kết quả; BHYT trừ đúng phần trăm; bệnh nhân khác không xem được lịch.

### 2. emr-service
`/api/emr`: `GET|PUT /patients/{id}`, `PUT /appointments/{id}/vitals` (NURSE), `POST /records`, `GET /patients/{id}/records`, `GET /audit` (ADMIN).
Test: đọc thẳng database thấy bản mã; bác sĩ không có lịch và bệnh nhân khác nhận 403; quản trị không đọc được nội dung; mọi lần đọc, ghi, bị từ chối đều có nhật ký; `emr_app` không `UPDATE`/`DELETE` được nhật ký; đổi khóa vẫn đọc được dữ liệu cũ.

### 3. pharmacy-service
`/api/pharmacy`: `GET|POST /drugs`, `PUT /drugs/{id}/stock`, `POST /prescriptions` (DOCTOR có quan hệ), `GET /prescriptions/mine`, `GET /prescriptions` (NURSE), `POST /prescriptions/{id}/dispense`.
Test: kê đơn ngoài quan hệ → 403; phát thuốc trừ kho; thiếu kho → 409 và không trừ gì; phát hai lần → 409.

### 4. signaling-service và Coturn
`/ws/signaling`: tin đầu `{type:"auth",token,appointmentId}`; trả `joined` kèm ICE server và mật khẩu TURN tạm; chuyển tiếp `offer`, `answer`, `ice`.
Test: người ngoài, lịch chưa `CONFIRMED`, sớm hơn 10 phút bị đóng; hai người trong phòng nhận tin của nhau; mật khẩu TURN đúng HMAC. Coturn chặn peer mạng riêng.

### 5. Hạ tầng và giao diện
Compose thêm redis, rabbitmq, coturn, 4 service; gateway định tuyến và giới hạn tần suất; header bảo mật Nginx. React theo vai trò, phong cách chọn bằng UI UX Pro Max. Smoke test và Playwright chạy luồng demo, gồm video ép qua TURN.

### 6. Giám sát, sao lưu, demo
Prometheus, node-exporter, Grafana, Loki, Alloy (profile `monitoring`), luật cảnh báo; script sao lưu mã hóa và khôi phục; script demo đặt trùng ca; README.

## Sau cùng (chưa làm)
HTTPS, deploy VPS, workflow SSH deploy, cấu hình Coturn theo IP public.
