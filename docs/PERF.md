# PERF — Ngân sách hiệu năng AERON

Các mục tiêu đo được cho những đường nóng (hot paths). Số đo trên CI được in
ra bằng các dòng `PERF ...` (Rust) và log `AERON_PERF ...` (Android); số đo
trên máy thật do người dùng xác nhận sau khi cài thử — mỗi PR ghi rõ phần
nào chưa kiểm chứng trên máy thật.

| Đường nóng | Mục tiêu | Cách đo | Trạng thái |
|---|---|---|---|
| Mở màn hình tab — phần nội dung sẵn sàng (không gồm chuyển cảnh 250 ms có sẵn) | ≤ 100 ms | `Trace` + log `AERON_PERF tabsEnterMs` | v0.6.2 PR1 |
| `check_network` (chặn quảng cáo) p99 khi engine đã nạp đủ danh sách | ≤ 50 µs | Rust test `perf_measurements_print` in dòng `PERF check_network_p99_us=...` (20.000 mẫu, ~6.000 rule) | v0.6.2 PR2 — CI đo: p99 43 µs, trung bình 24 µs |
| Nạp engine từ file danh sách trên đĩa lúc khởi động (chạy nền, không chặn UI) | ≤ 1,5 s | Cùng test: `engine_build_ms` (thời gian build engine từ rules; nạp đĩa cộng thêm thời gian đọc file) | v0.6.2 PR2 — CI đo: build 6.000 rule ≈ 55 ms |
| Nạp engine đã biên dịch sẵn từ cache (warm load) | ≤ 300 ms | PR3 (serialize engine vào cacheDir) | Chưa làm |
| Gợi ý lịch sử/bookmark khi gõ phím (chỉ mục trong bộ nhớ, 10k mục) | ≤ 5 ms / gõ | PR3 (benchmark chỉ mục gợi ý) | Chưa làm |

Ghi chú:

- `check_network` chạy trên luồng chặn của WebView
  (`shouldInterceptRequest`), không phải luồng UI; mục tiêu p99 giữ độ trễ
  tải trang không bị ảnh hưởng bởi bộ lọc dù danh sách dài.
- Runner CI dùng CPU chia sẻ nên số tuyệt đối chỉ mang tính tham khảo; cổng
  chặn cứng trong test (`perf_measurements_print`) cố ý nới lỏng, bản ghi số
  thật nằm ở các dòng `PERF` trong log CI của từng lượt chạy.
- Chụp thumbnail của tab chạy PixelCopy trên HandlerThread nền, debounce
  ~600 ms sau `PageFinished` (không nằm trên đường bấm nút Tab) — xem
  CHANGELOG [0.6.2] PR1.
