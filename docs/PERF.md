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
| Nạp engine đã biên dịch sẵn từ cache (warm load) | ≤ 300 ms | Rust test `engine_cache_round_trip_and_invalidation` (serialize/deserialize adblock-rust + kiểm tra version/hash) | v0.6.2 PR3 — CI xanh; thời gian nạp ấm cụ thể do người dùng xác nhận trên máy thật |
| Gợi ý lịch sử/bookmark khi gõ phím (chỉ mục trong bộ nhớ, 10k mục) | ≤ 5 ms / gõ | Rust test `suggestions_index_perf_10k` (trung vị 20 lần quét sau warm-up, in `suggestion index @10k rows: median ...`) | v0.6.2 PR3 — cổng cứng ≤ 5 ms trong test |

Ghi chú:

- `check_network` chạy trên luồng chặn của WebView
  (`shouldInterceptRequest`), không phải luồng UI; mục tiêu p99 giữ độ trễ
  tải trang không bị ảnh hưởng bởi bộ lọc dù danh sách dài.
- Runner CI dùng CPU chia sẻ nên số tuyệt đối chỉ mang tính tham khảo; cổng
  chặn cứng trong test (`perf_measurements_print`) cố ý nới lỏng, bản ghi số
  thật nằm ở các dòng `PERF` trong log CI của từng lượt chạy.
- Cache engine (`cacheDir/engine.cache`): payload adblock-rust đã biên dịch
  được gắn header `version (u32) + hash (u64)` của tập file danh sách đang
  bật (id + độ dài + mtime từng file + cờ popups). Lệch version/hash →
  bỏ qua cache, build lại ở nền rồi ghi đè — bản cũ vẫn chạy trong lúc đó.
- Chính sách cache WebView do Rust quyết định (`cache_mode_for(url, online,
  incognito, allow_saved)`): online → `LOAD_DEFAULT`; offline + cho phép
  trang đã lưu → `LOAD_CACHE_ELSE_NETWORK`; ẩn danh → `LOAD_NO_CACHE`
  (kèm tắt DOM storage/database, xóa cache/lịch sử WebView khi đóng tab).
- Ngân sách đĩa cho ảnh xem trước/favicon: Kotlin chỉ báo
  `{name, size, last_used_ms}`, Rust (`cache_evictions`) chọn file cũ nhất
  để xóa tới khi vừa cap (thumbnail ≤ ~30 MB, bị chặn thêm bởi giới hạn
  tổng 100/250/500 MB người dùng chọn).
- Chụp thumbnail của tab chạy PixelCopy trên HandlerThread nền, debounce
  ~600 ms sau `PageFinished` (không nằm trên đường bấm nút Tab) — xem
  CHANGELOG [0.6.2] PR1.
