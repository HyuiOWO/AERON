# TODO.md — Tiến độ AERON Browser

> File này chỉ giữ trạng thái hiện tại. Lịch sử chi tiết từng giai đoạn nằm ở
> [`docs/HISTORY.md`](docs/HISTORY.md); lịch sử phát hành theo bản nằm ở
> [`CHANGELOG.md`](CHANGELOG.md). Cập nhật sau mỗi phiên làm việc.

## Hiện tại: v0.7.0 — Trong trang, chế độ máy tính, chia sẻ (ĐÃ PHÁT HÀNH, chờ cài thử máy thật)

- Release **v0.7.0** là Latest, kèm `app-debug.apk` + `app-release.apk`
  (versionName 0.7.0 / versionCode 20). Cài đè từ 0.6.3 giữ tab, lịch sử,
  dấu trang, cài đặt.
- 3 PR tuần tự, mỗi PR xanh CI thật (gồm emulator smoke + test mới) trước
  khi merge PR kế:
  - **PR1 (#35) Tìm trong trang:** trạng thái thanh tìm ở Rust (`UiState`),
    Kotlin chạy `findAllAsync` thử lần lượt truy vấn có dấu rồi bản bỏ dấu
    (`text::find_query_variants`); instrumented `FindInPageTest`.
  - **PR2 (#36) Desktop + thông tin trang:** miền desktop lưu ở Rust
    (`desktop_sites`), UA do Rust quyết định (`user_agent_for`), áp trước
    khi tải; khiên/ổ khóa mở bảng thông tin trang (phân loại bảo mật Rust
    `site_security`, số chặn, bật/tắt chặn theo trang); `DesktopModeTest`.
  - **PR3 Chia sẻ + QR + gợi ý + vuốt tab:** chia sẻ trang, sao chép liên
    kết, mã QR của trang (crate `qrcode` → ma trận cho Kotlin vẽ Canvas,
    lưu/chia sẻ ảnh); gợi ý phân biệt lịch sử/dấu trang/tìm kiếm
    (`SuggestionRow.kind` + hàng tìm kiếm); vuốt ngang thanh địa chỉ đổi
    tab (`NextTab`/`PreviousTab` ở Rust); bump 0.7.0 + docs.
- **LOC** (`scripts/loc.sh`, dòng đã format, đo sau PR2): Rust src 3648,
  Kotlin logic 826, tỉ lệ 4.42 ≥ 3.0. Số sau PR3 xem CHANGELOG [0.7.0].
- **Chưa kiểm chứng trên máy thật** (danh sách tồn đọng cuối file).

## Đã xong

- **v0.7.0** (2026-12-24): như mục Hiện tại ở trên.
- **v0.6.3**: sửa hiển thị (Scaffold/contrast), chặn quảng cáo chạy thật
  (cosmetic chung, ABPVN theo ngôn ngữ, popup guard, chẩn đoán trong app),
  đa ngôn ngữ EN mặc định + VI theo hệ thống (165 khóa, CI parity), định
  dạng Spotless/ktlint + `loc.sh` ngân sách tỉ lệ ≥ 3.0, tách
  `AdblockManager`. Chi tiết: CHANGELOG [0.6.3].
- **v0.6.2**: mở màn hình tab tức thì (PixelCopy nền), đa danh sách lọc,
  cache engine đã biên dịch + chính sách cache WebView, R8 release APK.
- **v0.6.1**: ảnh tab đúng tỉ lệ, thanh địa chỉ gọn (khiên + số chặn,
  `display_host`), gợi ý không dấu, chống chồng tab trống.
- **v0.6.0**: tab groups/pinned/sắp xếp/khôi phục, animation cốt lõi.
- **v0.5.x**: chuyển toàn bộ logic sang Rust theo 8 giai đoạn (URL → tab/
  phiên → lưu trữ SQLite → chặn quảng cáo → dispatch/UiState/Effect);
  Kotlin chỉ còn vẽ + cầu nối Android. Chi tiết: docs/HISTORY.md.

## Tiếp theo

### v0.7.1 — Chế độ đọc (chưa bắt đầu; chỉ bắt đầu sau khi người dùng thử v0.7.0 trên máy thật)

- Rust: chọn crate trích nội dung (`dom_smoothie` hoặc `readability` — so
  sánh kích thước, đo tăng dung lượng APK, ghi lý do vào PR);
  `is_probably_readerable(html)` + `extract_article(html, base_url)` trả
  `Article{title, byline, content_html sạch, lang, phút đọc}`; test với ≥5
  HTML mẫu thật trong `core/tests/fixtures` (báo VN, báo quốc tế, blog,
  trang không phải bài viết, trang rất lớn) + mẫu độc hại (làm sạch
  script/iframe/on*/style nguy hiểm). Chạy nền, giới hạn kích thước/thời gian.
- Kotlin: lấy HTML qua `evaluateJavascript(outerHTML)` ở luồng chính → Rust
  trích ở nền; biểu tượng reader trên thanh địa chỉ khi Rust báo là bài
  viết; màn hình đọc bằng WebView riêng KHÔNG bật JS, CSS theo cài đặt
  (cỡ chữ 4 mức, nền Sáng/Tối/Sepia, Sans/Serif, bề rộng cột) lưu ở Rust
  settings; ảnh tải được, liên kết mở bằng trình duyệt chính.

### v0.7.2 — QR quét, tải xuống, sao lưu (chưa bắt đầu)

- Quét QR: CameraX + `ImageAnalysis`, gửi mặt phẳng độ sáng cho Rust giải
  bằng crate `rqrr`; phân loại URL/văn bản/Wi-Fi/email/SĐT/vCard; xin quyền
  camera có thông báo lý do, xử lý từ chối vĩnh viễn. Không dùng ML Kit /
  Google Play Services. Test Rust với ảnh QR mẫu nhiều kích thước/độ nghiêng.
- Tải xuống đầy đủ: danh sách theo thời gian, tiến độ, mở/chia sẻ/xóa/thử
  lại/xóa tất cả; Kotlin theo dõi `DownloadManager` đẩy trạng thái về Rust
  (sắp xếp, định dạng kích thước/tốc độ/ETA, quyết định thử lại, lịch sử
  vào SQLite); chính sách tên tệp ở Rust (đã có một phần); thông báo khi
  tải xong.
- Sao lưu/khôi phục: SAF CreateDocument/OpenDocument; Rust
  `export_json`/`import_json` mở rộng thêm cài đặt, trạng thái danh sách
  lọc, whitelist, miền desktop; kiểm tra phiên bản định dạng, từ chối tệp
  hỏng, nhập không nhân đôi, xem trước "sẽ nhập N dấu trang, M mục lịch
  sử"; đưa nhập dấu trang HTML Chrome lên giao diện. Test: tệp hỏng,
  phiên bản mới hơn, nhập hai lần.
- Cài đặt gọn theo nhóm (Chung, Giao diện, Quyền riêng tư và chặn quảng
  cáo, Đọc, Dữ liệu và sao lưu, Giới thiệu) với animation mở nhóm.

## Cần thử trên máy thật (tồn đọng, chưa bản nào được xác nhận đủ)

- **v0.7.0**: cài đè 0.6.3 giữ dữ liệu; tìm trong trang (gõ Telex, trang
  dài); desktop mode trên trang thật (nhiều trang responsive khác nhau);
  chạm khiên mở bảng thông tin; chia sẻ/QR/lưu-chia-sẻ ảnh QR; vuốt thanh
  địa chỉ đổi tab; gợi ý tìm kiếm.
- **v0.6.x**: thumbnail trang thật khác driver GPU; đổi ngôn ngữ hệ thống +
  per-app language (Android 13+); chặn quảng cáo trên trang thật có banner;
  popup thật; chế độ offline với trang đã lưu; ẩn danh không để lại cache;
  độ mượt vuốt/kéo trên thiết bị thật; deep-link khi app đang mở (warm
  intent — lỗi đã biết, chưa sửa, ngoài phạm vi 0.6.x).
