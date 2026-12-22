# devops_finish

Hệ thống khám bệnh trực tuyến (đồ án DevOps, đề tài 3).

- Thiết kế: [docs/superpowers/specs](docs/superpowers/specs)
- Kế hoạch: [docs/superpowers/plans](docs/superpowers/plans)

## Chạy trên máy local

Cần Docker. Chép `.env.example` thành `.env`, đổi mọi giá trị `change-me`, rồi:

```bash
docker compose --env-file .env -f infra/compose.yml up -d --build --wait
```

Mở http://localhost. Khi đặt `SEED_USERS_ENABLED=true` (chỉ dùng trên máy local) có người dùng thử: `patient1`, `doctor1`, `nurse1`, `admin1`,
mật khẩu là `SEED_USER_PASSWORD`. Realm chỉ được nạp ở lần chạy đầu; muốn nạp lại
thì xóa dữ liệu bằng `docker compose --env-file .env -f infra/compose.yml down -v`.

## Kiểm thử

| Phần | Lệnh |
|---|---|
| Backend (cần JDK 25) | `cd backend && ./mvnw test` |
| Frontend (cần Node 26) | `cd frontend && npm ci && npm test` |
| Cả hệ thống đang chạy (đặt `SMOKE_CLIENT_ENABLED=true`) | `bash infra/smoke-test.sh` |
