# TODO.md — Tiến độ AERON Browser

> File này chỉ giữ trạng thái hiện tại. Lịch sử chi tiết từng giai đoạn nằm ở
> [`docs/HISTORY.md`](docs/HISTORY.md); lịch sử phát hành theo bản nằm ở
> [`CHANGELOG.md`](CHANGELOG.md). Cập nhật sau mỗi phiên làm việc.

## Hiện tại: v0.7.1 — Nâng cấp trải nghiệm xem video (ĐÃ PHÁT HÀNH, chờ cài thử máy thật)

- Release **v0.7.1** là Latest, kèm `app-debug.apk` + `app-release.apk`
  (versionName 0.7.1 / versionCode 21). Cài đè từ 0.7.0 giữ tab, lịch sử,
  dấu trang, cài đặt.
- 2 PR + 1 PR phát hành, mỗi PR xanh CI thật (gồm emulator smoke + test mới)
  trước khi merge PR kế:
  - **PR1 (#38) Toàn màn hình + xoay ngang:** `onShowCustomView` phủ
    `decorView`, immersive + tai thỏ `SHORT_EDGES` + giữ sáng + cảm biến
    ngang (video dọc không bị ép); Rust giữ `video_fullscreen(_tab)`,
    `BackAction::ExitFullscreen` ưu tiên cao nhất, tự thoát khi đổi/đóng
    tab và render-gone; `FullscreenVideoTest`.
  - **PR2 (#39) PiP + tự phát + cử chỉ:** quyết định ở Rust
    `core/src/video.rs` (`should_enter_pip`, `orientation_for`,
    `adjust_level`); PiP khi rời app lúc đang xem toàn màn hình (ẩn theo
    cổng Rust, Android 12+ auto-enter); công tắc tự phát
    `allow_autoplay`; cử chỉ toàn màn hình (vuốt trái sáng / phải volume /
    chạm đúp tua ±10s, tắt được); mục **Cài đặt → Video** đầy đủ.
  - **PR3 Phát hành:** bump 0.7.1 + README/CHANGELOG/TODO.
- **Hạng mục phát nền (item 11) đã tách sang v0.7.2** — xem Tiếp theo.
- **LOC** (`scripts/loc.sh`): Rust src 3905, Kotlin logic 892, UI 3698,
  platform 2005, tỉ lệ 4.38 ≥ 3.0.
- **Chưa kiểm chứng trên máy thật** (danh sách tồn đọng cuối file).

## Đã xong

- **v0.7.1** (2026-12-24): như mục Hiện tại; chi tiết CHANGELOG [0.7.1].
- **v0.7.0**: tìm trong trang (không dấu), desktop theo miền + bảng thông
  tin trang, chia sẻ/sao chép/QR trang, gợi ý tìm kiếm, vuốt đổi tab.
- **v0.6.3**: hiển thị/contrast, chặn quảng cáo chạy thật, đa ngôn ngữ
  EN+VI (165 khóa), Spotless/ktlint + ngân sách LOC.
- **v0.6.2**: mở tab tức thì, đa danh sách lọc, cache engine, R8 release.
- **v0.6.1**: ảnh tab đúng tỉ lệ, thanh địa chỉ gọn, gợi ý không dấu.
- **v0.6.0**: tab groups/pinned/sắp xếp/khôi phục, animation cốt lõi.
- **v0.5.x**: chuyển toàn bộ logic sang Rust (dispatch/UiState/Effect);
  Kotlin chỉ còn vẽ + cầu nối Android. Chi tiết: docs/HISTORY.md.

## Tiếp theo

### v0.7.2 — Phát nền + Chế độ đọc (chưa bắt đầu; chỉ bắt đầu sau khi người dùng thử v0.7.1 trên máy thật)

- **Phát nền (tách từ v0.7.1, hạng mục 11):** công tắc "Phát âm thanh khi
  thu nhỏ hoặc tắt màn hình" (mặc định tắt); khi bật và đang phát,
  `pauseAll()` không `onPause` tab đang phát; Foreground Service loại
  `mediaPlayback` (quyền `FOREGROUND_SERVICE(_MEDIA_PLAYBACK)`, thông báo
  "AERON đang phát" với nút Dừng/Tắt); dừng khi hết phát / người dùng dừng
  / đóng tab; MediaSession cơ bản qua JS nếu gọn. Khởi động FGS phải làm
  từ trạng thái foreground (Android 12+ chặn khởi động từ nền); hành vi
  media của WebView khi trang ẩn khác nhau theo OEM — cần đợt thử máy thật
  riêng cho hạng mục này trước khi coi là xong.
- **Chế độ đọc:** Rust chọn crate trích nội dung (`dom_smoothie` hoặc
  `readability` — so sánh kích thước, đo tăng dung lượng APK, ghi lý do
  vào PR); `is_probably_readerable(html)` + `extract_article(html,
  base_url)` trả `Article{title, byline, content_html sạch, lang, phút
  đọc}`; test với ≥5 HTML mẫu thật trong `core/tests/fixtures` (báo VN,
  báo quốc tế, blog, trang không phải bài viết, trang rất lớn) + mẫu độc
  hại (làm sạch script/iframe/on*/style nguy hiểm). Chạy nền, giới hạn
  kích thước/thời gian. Kotlin: lấy HTML qua
  `evaluateJavascript(outerHTML)` ở luồng chính → Rust trích ở nền; biểu
  tượng reader khi Rust báo là bài viết; màn hình đọc WebView KHÔNG bật
  JS, CSS theo cài đặt (cỡ chữ 4 mức, nền Sáng/Tối/Sepia, Sans/Serif,
  bề rộng cột) lưu ở Rust settings; ảnh tải được, liên kết mở bằng trình
  duyệt chính.

### v0.7.3 — QR quét, tải xuống, sao lưu (chưa bắt đầu)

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
  cáo, Video, Đọc, Dữ liệu và sao lưu, Giới thiệu) với animation mở nhóm.

## Cần thử trên máy thật (tồn đọng, chưa bản nào được xác nhận đủ)

- **v0.7.1 (video)**: nút toàn màn hình trong trình phát thật (YouTube web,
  player HTML5 khác); xoay ngang/dọc theo cảm biến + tai thỏ; Back thoát
  toàn màn hình; PiP bằng cử chỉ Home (Android 12+ và thấp hơn) và đóng PiP
  bằng nút X (video phải dừng); tự phát khi bật công tắc (kèm tiếng);
  cử chỉ vuốt sáng/volume ở mép màn hình, chạm đúp tua; giao diện ngang
  (thanh địa chỉ, lưới tab, cài đặt, lịch sử/dấu trang) không bị cắt.
- **v0.7.0**: cài đè 0.6.3 giữ dữ liệu; tìm trong trang (gõ Telex, trang
  dài); desktop mode trên trang thật; chạm khiên mở bảng thông tin;
  chia sẻ/QR/lưu-chia-sẻ ảnh QR; vuốt thanh địa chỉ đổi tab; gợi ý tìm kiếm.
- **v0.6.x**: thumbnail trang thật khác driver GPU; đổi ngôn ngữ hệ thống +
  per-app language (Android 13+); chặn quảng cáo trên trang thật có banner;
  popup thật; chế độ offline với trang đã lưu; ẩn danh không để lại cache;
  độ mượt vuốt/kéo trên thiết bị thật; deep-link khi app đang mở (warm
  intent — lỗi đã biết, chưa sửa, ngoài phạm vi 0.7.x).
