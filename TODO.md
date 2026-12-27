# TODO.md — Tiến độ AERON Browser

> File này chỉ giữ trạng thái hiện tại. Lịch sử chi tiết từng giai đoạn nằm ở
> [`docs/HISTORY.md`](docs/HISTORY.md); lịch sử phát hành theo bản nằm ở
> [`CHANGELOG.md`](CHANGELOG.md). Cập nhật sau mỗi phiên làm việc.

## Hiện tại: v0.7.4 — tải xuống hoàn chỉnh + sao lưu an toàn (ĐANG LÀM); v0.7.3 đã phát hành, chờ thử máy thật

- Release **v0.7.3** là Latest, kèm `app-debug.apk` + `app-release.apk`
  (versionName 0.7.3 / versionCode 23). Cài đè từ 0.7.2 giữ tab, lịch sử,
  dấu trang, cài đặt. Ba PR đều xanh CI thật (gồm emulator smoke) trước
  khi merge:
  - **PR1 (#46) Gỡ PiP:** xoá `PipController`/`PipParamsFactory`/
    `PipActionReceiver`, toàn bộ state PiP ở Rust,
    `supportsPictureInPicture`, 8 chuỗi/locale (nay 210), test PiP;
    migrate khoá `pip_enabled` cũ ở Rust kèm test.
  - **PR2 (#47) Điều khiển fullscreen:** chip tốc độ/khoá chỉ hiện khi
    chạm đơn ở video toàn màn hình, tự ẩn sau ~3s không tương tác (Rust
    sở hữu deadline + `ScheduleControlsHide`), menu tốc độ mở không tự
    ẩn; biểu tượng vector `ic_speed/ic_lock*` thay emoji; quét CI chặn
    emoji trong mã UI; test emulator cho chu trình hiển/ẩn + tốc độ +
    khoá hướng.
  - **PR3 (#48) Đại tu UI/animation:** `Shapes` theo `AERONRadius` +
    `AERONMotion`, biểu tượng `Icons.Rounded` toàn bộ ui/, animation vị
    trí item cho danh sách + gợi ý địa chỉ có transition (đều tôn trọng
    giảm chuyển động); instrument đo cold-start/mở-Tab (trước
    ~1032ms/74ms → sau ~403ms/98ms trên emulator CI, trong biên nhiễu).
- Đánh số lại sau v0.7.3: **v0.7.4 = tải xuống hoàn chỉnh + sao lưu/khôi
  phục an toàn + nhập dấu trang Chrome**; phát nền + chế độ đọc → v0.7.5;
  QR → v0.7.6 (mục Tiếp theo).
- **Chưa kiểm chứng trên máy thật** (danh sách tồn đọng cuối file; cần
  thử các mục 0.7.3 trước khi bắt đầu v0.7.4).

### v0.7.4 — Tải xuống hoàn chỉnh + sao lưu an toàn + nhập dấu trang Chrome (ĐÃ PHÁT HÀNH, chờ cài thử máy thật)

- **PR1 Sao lưu v2 ở Rust:** `preview_backup`/`apply_backup` (Merge/
  Replace nguyên tử + snapshot `.bak`), sửa import HTML bookmark (tiêu
  đề thật, thư mục, dedupe), `BackupError` qua UniFFI, test Rust đầy đủ.
- **PR2 UI sao lưu/khôi phục:** nhóm "Dữ liệu và sao lưu" trong
  Settings (SAF backup/restore Merge/Replace/preview, nhập/xuất dấu
  trang HTML), `BackupController` + instrumented test.
- **PR3 Downloads hoàn chỉnh (#52):** bảng
  `downloads` + `DownloadMeter` ở Rust, `DownloadTracker` poll
  DownloadManager, màn hình Downloads mới (gom ngày, tốc độ/ETA,
  tải lại/huỷ/mở), xác nhận đuôi thực thi.
- **PR4 Gom nhóm Settings + phát hành:** Settings thành 5 thẻ nhóm
  (gộp Dữ liệu + Sao lưu, Giới thiệu + Báo cáo lỗi), README cập nhật,
  versionCode 24 / versionName 0.7.4 (Latest).

## v0.7.2 — PiP nâng cao, mở từ app khác, tính năng web (ĐÃ PHÁT HÀNH, chờ cài thử máy thật)

- Release **v0.7.2** là Latest, kèm `app-debug.apk` + `app-release.apk`
  (versionName 0.7.2 / versionCode 22). Cài đè từ 0.7.1 giữ tab, lịch sử,
  dấu trang, cài đặt.
- 4 PR + 1 PR phát hành, mỗi PR xanh CI thật (gồm emulator smoke + test mới)
  trước khi merge PR kế:
  - **PR1 (#41) PiP hai chế độ:** Rust `pip_mode` + `PipState`; PiP từ
    fullscreen giữ lớp phủ, PiP video-inline bằng JS phóng `<video>`
    (lưu/khôi phục nguyên trạng); nút Play/Pause trên cửa sổ PiP.
  - **PR2 (#42) Deep-link + refactor:** mở URL/text từ app khác (cả khi
    app đang chạy) qua `OpenExternalUrl`; tách `TabWebViewManager` hơn
    2000 dòng thành các controller (facade ~400 dòng, API giữ nguyên).
  - **PR3 (#43) Video UX:** tốc độ phát 0.5×–2× (snap ở Rust), nút khoá
    hướng trên lớp phủ, "Mở bằng ứng dụng khác" cho link media trực tiếp.
  - **PR4 (#44) Tính năng web:** tải tệp lên, hộp thoại JS
    alert/confirm/prompt, kéo-để-tải-lại, quyền camera/mic/vị trí theo
    trang mặc định HỎI (module `permissions` ở Rust), in/Lưu PDF.
  - **PR5 Phát hành:** bump 0.7.2 + README/CHANGELOG/TODO (đánh số lại
    mục Tiếp theo: phát nền/chế độ đọc, QR/tải xuống/sao lưu — đã đánh
    số lại lần nữa ở v0.7.3 thành v0.7.4/v0.7.5).
- **LOC** (`scripts/loc.sh`): Rust src 4422, Kotlin logic 969, UI 3849,
  platform 3229, tỉ lệ 4.56 ≥ 3.0.
- **Chưa kiểm chứng trên máy thật** (danh sách tồn đọng cuối file; cần
  thử các mục 0.7.2 trước khi bắt đầu v0.7.3).

## Đã xong

- **v0.7.3** (2026-12-26): như mục Hiện tại; chi tiết CHANGELOG [0.7.3].
- **v0.7.2** (2026-12-25): như mục Hiện tại ở bản trước; chi tiết CHANGELOG [0.7.2].
- **v0.7.1** (2026-12-24): toàn màn hình + PiP cơ bản + Cài đặt Video;
  chi tiết CHANGELOG [0.7.1].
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

### v0.7.5 — Phát nền + Chế độ đọc (chưa bắt đầu; chỉ bắt đầu sau khi thử bản mới nhất trên máy thật, gồm các mục tồn đọng ở cuối file)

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

### v0.7.6 — QR quét (chưa bắt đầu)

- Quét QR: CameraX + `ImageAnalysis`, gửi mặt phẳng độ sáng cho Rust giải
  bằng crate `rqrr`; phân loại URL/văn bản/Wi-Fi/email/SĐT/vCard; xin quyền
  camera có thông báo lý do, xử lý từ chối vĩnh viễn. Không dùng ML Kit /
  Google Play Services. Test Rust với ảnh QR mẫu nhiều kích thước/độ nghiêng.
- (Tải xuống hoàn chỉnh, sao lưu/khôi phục và nhập dấu trang Chrome đã
  chuyển lên v0.7.4; cài đặt gom nhóm cũng thuộc v0.7.4 PR4.)

## Cần thử trên máy thật (tồn đọng, chưa bản nào được xác nhận đủ)

- **v0.7.3 (gỡ PiP + điều khiển fullscreen + đại tu UI)**: không còn PiP
  (nút PiP biến mất khỏi mọi player; không có trạng thái treo khi bấm
  Home trong lúc xem toàn màn hình); chạm đơn hiện chip tốc độ/khoá
  hướng, tự ẩn ~3s, mở menu tốc độ không tự ẩn, chọn tốc độ đóng menu
  và đếm lại nhịp, khoá hướng giữ trục khi xoay máy; biểu tượng bo
  tròn toàn app + bo góc mới trông nhất quán, animation danh sách/gợi
  ý mượt và tắt khi bật giảm chuyển động của hệ thống; cài đè từ 0.7.2
  không mất tab/lịch sử/dấu trang/cài đặt, không còn khoá `pip_enabled`.
- **v0.7.2 (PiP nâng cao + web)**: PiP khi ở toàn màn hình và PiP video
  inline không cần toàn màn hình (YouTube web + player HTML5 khác; đóng
  bằng nút X thì video dừng, mở rộng về app thì phát tiếp trong tab);
  nút Play/Pause trên cửa sổ PiP; tốc độ phát 0.5×–2× đổi ngay khi đang
  phát; khoá hướng giữ đúng trục khi xoay máy, mở khoá khôi phục cài
  đặt; tải tệp lên (một/nhiều tệp, huỷ picker vẫn tải trang bình
  thường); trang dùng alert/confirm/prompt; kéo xuống ở đầu trang để
  tải lại (trang cuộn dài, trang ngắn hơn màn hình); xin quyền
  camera/microphone/vị trí trên trang thật (cho phép/chặn, ghi nhớ thì
  lần sau không hỏi lại, chặn đã ghi nhớ thì không hỏi lại nữa); in và
  Lưu PDF ra tệp; mở URL từ app khác khi AERON đang mở (warm deep-link
  — đã sửa ở 0.7.2, cần thử lại) và chia sẻ text; mở link media trực
  tiếp (mp4/mp3/m3u8) bằng app ngoài từ menu.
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
  độ mượt vuốt/kéo trên thiết bị thật.
