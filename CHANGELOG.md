# Changelog

Tất cả thay đổi đáng chú ý của AERON Browser được ghi tại đây. Định dạng theo
[Keep a Changelog](https://keepachangelog.com/), phiên bản theo [SemVer](https://semver.org/).

## [0.7.4] — 2026-12-27 — Tải xuống hoàn chỉnh, sao lưu an toàn, nhập dấu trang Chrome (4 PR)

### PR 1 — Sao lưu v2 an toàn ở Rust (chưa có UI)
- **Sửa lỗi mất dữ liệu khi khôi phục:** bản cũ `import_json` xoá sạch
  lịch sử/dấu trang/cài đặt/whitelist trước khi kiểm tra cấu trúc (file
  `{}` hay file của app khác cũng xoá dữ liệu rồi báo thành công) và nuốt
  lỗi bằng `let _ =`. Thay bằng hai bước: `preview_backup` (chỉ đọc,
  parse + validate, trả số lượng + số mục bỏ qua + cờ bản mới hơn) và
  `apply_backup` (Merge mặc định không xoá gì; Replace chạy trong MỘT
  transaction, lỗi bất kỳ rollback toàn bộ, trước đó tự snapshot DB ra
  `aeron.db.bak` bằng `VACUUM INTO`). Lỗi qua UniFFI `[Throws=BackupError]`
  (NotAnAeronBackup/Corrupt/NewerVersionUnsupported/Empty/TooLarge/Io).
- **Định dạng v2** `{"format":"aeron-backup","version":2,...}`: thêm
  `desktop_domains`, `site_permissions` và nhóm `adblock`; KHÔNG xuất khoá
  nội bộ (`migrated_v1`), cache engine, phiên/token. Đọc được file v1 cũ.
  Giới hạn: từ chối file >50MB, lịch sử ≤200k mục, lọc URL `javascript:`/
  `data:`, cắt tiêu đề quá dài. Dấu trang trùng URL: bản `created_time`
  mới hơn thắng; lịch sử trùng (url, visit_time) không nhân đôi.
- **Nhập dấu trang HTML Chrome/Netscape đúng nghĩa:** lấy tiêu đề thật
  trong `<A>` (giải mã HTML entity), `ADD_DATE`, tên thư mục `<H3>` vào
  cột `folder` mới (migration cộng thêm, không DROP); trả số đã nhập/
  trùng/bỏ; xuất HTML cũng giữ thư mục. Fixture Chrome lồng thư mục +
  tiêu đề tiếng Việt trong `core/tests/fixtures/`.
- Test Rust mới (`backup_test.rs`, 17 test): file `{}`, rỗng, JSON hỏng,
  JSON app khác, version tương lai, v1 cũ, sai kiểu từng trường, Merge
  nhập 2 lần không nhân đôi, Replace lỗi giữa chừng (inject trigger) →
  DB nguyên vẹn, snapshot `.bak` được tạo, round-trip 10k lịch sử +
  2k dấu trang, URL nguy hiểm bị lọc, HTML Chrome đúng số mục.

### PR 4 — Gom nhóm Settings + phát hành 0.7.4
- **Settings gom nhóm:** 5 nhóm trước đây là tiêu đề phẳng (Chặn quảng cáo /
  Giao diện & Tìm kiếm / Video / Dữ liệu / Sao lưu / Giới thiệu / Báo cáo lỗi)
  nay là các thẻ bo góc (`SettingsGroup`): Quảng cáo; Giao diện & Tìm kiếm;
  Video; **Dữ liệu & sao lưu** (gộp hàng điều hướng Lịch sử/Dấu trang/Tải
  xuống/Cache với 4 hành động sao lưu); Giới thiệu AERON (gộp Báo cáo lỗi).
  Chỉ đổi trình bày — mọi hàng và hành động giữ nguyên.
- **README** cập nhật cho 0.7.4: mục sao lưu/khôi phục hai bước, Downloads
  manager, bỏ mô tả PiP đã lỗi thời (PiP đã gỡ ở 0.7.3), layout thêm
  `downloads.rs`, dọn mục Planned.
- Nâng `versionName` 0.7.4 / `versionCode` 24; phát hành Latest kèm
  `app-debug.apk` + `app-release.apk`. Chưa kiểm chứng trên máy thật.

### PR 3 — Downloads hoàn chỉnh (ledger ở Rust + DownloadTracker)
- **Sổ cái `downloads` trong Rust:** mỗi lượt tải được ghi một dòng
  (`system_id`, tên tệp ĐÃ DUYỆT, mime, tổng/đã-tải, trạng thái,
  reason_code, thời gian tạo/kết thúc, URI cục bộ) — màn hình Downloads
  không còn là nút mở thư mục hệ thống mà liệt kê thật, gom theo ngày
  (Hôm nay/Hôm qua/Tuần này/Cũ hơn, ranh giới ngày UTC), mục đang tải
  xếp trên. Lần mở DB đầu tiên tự tạo bảng (migration cộng thêm).
- **Chính sách tên tệp ở Rust** (`plan_download`): lọc ký tự cấm +
  dấu phân cách + `..` (chống path traversal), giải mã %XX từ URL, thêm
  đuôi theo MIME khi thiếu, cắt còn 120 ký tự giữ đuôi, chống trùng tên
  bằng hậu tố `(1)`, `(2)`…; tệp có đuôi thực thi (apk/exe/sh/…) — kể
  cả trá hình `invoice.pdf.apk` — phải qua hộp thoại xác nhận mới tải.
- **`DownloadTracker` (Kotlin):** vòng lặp poll DownloadManager duy nhất
  của tiến trình: ghi mẫu tiến độ về ledger, tính tốc độ bằng
  cửa sổ trượt 3 giây ở Rust (`DownloadMeter`, tải lại từ đầu thì reset),
  hiển thị tiến độ + tốc độ + ETA ước lượng, và gửi đúng MỘT thông báo
  khi hoàn tất (chạm vào mở thẳng màn hình Downloads qua deep-link).
  DownloadManager không có API pause nên không có nút tạm dừng; thất
  bại/đã huỷ có nút Tải lại (tạo request mới, xoá bản ghi cũ).
- Màn hình Downloads mới: icon theo loại tệp (ảnh/video/nhạc/tài
  liệu/zip/apk), menu từng dòng (Mở/Tải lại/Huỷ/Xoá bản ghi), menu
  tổng (Xoá mục đã xong, Mở thư mục hệ thống).
- Test: Rust `downloads_test.rs` (12 test: sanitize, dedupe, clamp,
  CRUD ledger, thứ tự active-trước, nhóm ngày, phân loại, ETA/format,
  meter trượt cửa sổ) + instrumented `DownloadTrackerTest` (plan →
  enqueue thật → sync → cancel trên emulator).

### PR 2 — UI sao lưu/khôi phục + nhập/xuất dấu trang (Settings)
- Nhóm **"Dữ liệu và sao lưu"** trong Settings: Sao lưu dữ liệu (SAF
  CreateDocument, tên `aeron-backup-YYYY-MM-DD.json`), Khôi phục (SAF
  OpenDocument, đọc có giới hạn 50MB) → dialog xem trước số mục + chọn
  Merge (mặc định) / Replace (cảnh báo, có bản an toàn) → báo kết quả và
  tự tải lại cài đặt vào UI (`StorageViewModel.reloadAllFromStorage`;
  desktop sites/site permissions/tab áp dụng khi khởi động lại — có ghi
  rõ trong dialog), Nhập dấu trang Chrome (.html), Xuất dấu trang (.html).
- `BackupController` tách riêng (mọi IO ngoài main thread, ánh xạ lỗi
  Rust `BackupException` → chuỗi EN+VI ở Kotlin); dialog luôn ghi "Tệp
  sao lưu chứa lịch sử duyệt web; hãy giữ an toàn". Chỉ dùng SAF — không
  quyền storage rộng, không tự gửi tệp đi đâu.
- Instrumented test `BackupRestoreTest` qua FileProvider trên cache:
  backup → xoá dữ liệu → Replace trở lại khớp; Merge 2 lần không nhân
  đôi; file `{}` bị từ chối, dữ liệu nguyên vẹn; HTML mẫu đúng số mục.

## [0.7.3] — 2026-12-26 — Gỡ PiP, khiển fullscreen, đại tu UI (3 PR)

### PR 1 — Gỡ bỏ hoàn toàn Picture-in-picture
- **Xoá PiP khỏi mọi tầng:** Rust (`PipState`, các `Action`/`Effect` PiP,
  `pip_mode`/`should_enter_pip`, trường `UiState` liên quan); Kotlin
  (`PipController`, `PipParamsFactory`, `PipActionReceiver` và mọi tham
  chiếu trong facade, fullscreen, probe, MainActivity, VM, màn hình);
  AndroidManifest (`supportsPictureInPicture`); 8 chuỗi EN+VI và các test
  PiP trên emulator. `chrome_visible` giờ chỉ phụ thuộc fullscreen.
- **Home/khoá màn hình khi đang xem toàn màn hình** trở về hành vi thường:
  `pauseAll()` dừng mọi WebView, không còn ngoại lệ "tab nguồn PiP".
- **Nâng cấp từ 0.7.2:** khoá cũ `pip_enabled` bị xoá âm thầm ở Rust
  (`storage` tự dọn khi mở) kèm test; cài đè giữ nguyên tab/lịch sử/dấu
  trang/cài đặt.

### PR 2 — Điều khiển toàn màn hình: chạm để hiện, tự ẩn, biểu tượng vector
- **Rust sở hữu hiển/ẩn:** `Action::ControlsTapped/ControlsInteracted/`
  `ControlsTimeout/SpeedMenuToggled` (mốc `now_ms` theo `uptimeMillis`);
  `Effect::ScheduleControlsHide/CancelControlsHide` cho đúng một timer
  phía Kotlin. Mặc định ẩn khi vào toàn màn hình; ẩn sau ~3s không tương
  tác; menu tốc độ mở thì không bao giờ tự ẩn; chọn tốc độ đóng menu và
  đếm lại nhịp. Test đơn vị Rust đủ 3 kịch bản + tap-toggle/reset.
- **Chạm đơn:** `GestureDetector.onSingleTapConfirmed` (dedupe theo sự
  kiện trên cả hai đường intercept/touch), không nuốt sự kiện — trình
  phát của trang (YouTube...) vẫn nhận mọi chạm; double-tap tua ∓10s và
  vuốt dọc sáng/volume giữ nguyên.
- **Biểu tượng vector:** khoá/tốc độ là `ic_lock`/`ic_lock_open`/`ic_speed`
  (Material rounded tự vẽ, viewBox 24) thay emoji 🔒/🔓 làm icon; chỉ báo
  sáng/volume thành văn bản thuần "%". Quét tĩnh CI
  (`check_no_emoji_icons.py`) chặn emoji/ký tự tượng hình trong mã UI.
  Nhóm điều khiển nằm trong vùng an toàn (thanh hệ thống/tai thỏ).

### PR 3 — Đại tu giao diện: token Material 3, biểu tượng bo tròn, chuyển động
- **Token hoá hình dạng:** `MaterialTheme.shapes` gắn với `AERONRadius`
  (8/12/16/24dp) để mặc định của nút/hộp thoại/trường nhập cùng nhịp với
  thẻ tự vẽ; các bán kính ghi cứng (16dp rải rác, `RoundedCornerShape(50)`)
  thay bằng token/`CircleShape`. Thêm `AERONMotion` (150/250/350ms) —
  chuyển cảnh điều hướng dùng token thay số 250 ghi cứng.
- **Biểu tượng bo tròn:** toàn bộ `Icons.Filled.*` (56 chỗ dùng, 30 biểu
  tượng) trong `ui/` chuyển sang `Icons.Rounded.*` cho cùng một ngôn ngữ
  hình bo với chip tốc độ/khoá hướng ở PR2.
- **Chuyển động danh sách:** Lịch sử/Dấu trang/Whitelist thêm
  `animateItemPlacement` (spring vừa, `snap` khi hệ thống giảm chuyển
  động — cùng mẫu với màn hình Tab); khối gợi ý địa chỉ hiện/ẩn bằng
  `AnimatedVisibility` (fade + mở rộng, tắt hẳn khi giảm chuyển động)
  thay vì bật/tắt cứng.
- **Đo hiệu năng (hạng mục E):** instrument mới `PerfMeasureTest` +
  `PerfTabsOpenTest` (instrumented, không assert ngưỡng) báo qua
  instrumentation status: cold start (launch → WebView của tab đầu gắn
  vào cây phân cấp) và mở màn Tab (chạm nút tabs → tiêu đề hiện). Số đo
  trên emulator CI trước/sau PR3: cold start ~1032ms → 403ms; mở Tab
  74ms → 98ms (biên nhiễu của nhịp poll 100ms — dùng để theo dõi hồi
  quy, không khẳng định cải thiện tuyệt đối).

## [0.7.2] — 2026-12-25 — PiP nâng cao, mở từ app khác, tính năng web (4 PR + phát hành)

### PR 1 — PiP hai chế độ (toàn màn hình + video inline)
- **Rust quyết định chế độ:** `video::pip_mode(fullscreen, playing, setting)`
  → `fullscreen` (HTML5 fullscreen đang mở) / `video_only` (video inline
  đang phát) / `none`. Máy trạng thái mới `PipState` (Inactive/Entering/
  Active) + `UiState.pip_state/pip_tab_id/pip_video_only/chrome_visible`;
  `Action::PipEntering/PipEntered/PipExited/PageExitedFullscreen` với
  các effect `KeepFullscreenView/StopVideo/EndVideoOnly`. Trang rời
  fullscreen lúc PiP đang vào thì giữ lớp phủ fullscreen cho PiP; đóng
  PiP (X) thì `StopVideo` dừng video của tab nguồn.
- **Video-only bằng JS:** không có fullscreen thì Kotlin phóng `<video>`
  đang phát lớn nhất chiếm toàn cửa sổ (lưu phần tử gốc vào
  `data-aeron-orig`, khôi phục nguyên trạng khi kết thúc, kể cả lỗi).
  Nút Play/Pause trên cửa sổ PiP (`RemoteAction`) điều khiển qua lại
  đúng tab nguồn; vào PiP chỉ khi đang phát thật (probe JS sẵn có).

### PR 2 — Mở từ app khác (deep-link) + tách TabWebViewManager
- **Deep-link hai chiều, cả nóng:** `ACTION_VIEW` (data URL) và
  `ACTION_SEND` text/plain (URL hoặc cụm tìm kiếm) — lúc mở app lẫn khi
  app đang chạy — đều đi qua `DeepLinkHandler` (StateFlow) rồi
  `Action::OpenExternalUrl` ở Rust (cùng đường với Navigate: chuẩn hoá
  URL, quyết định desktop/search, `LoadUrl`).
- **Refactor khung quản lý:** `TabWebViewManager` (hơn 2000 dòng) tách
  thành các controller đồng bộ trong cùng package (`FullscreenController`,
  `PipController` + `PipParamsFactory`/`PipActionReceiver`, probe, cử chỉ,
  settings, client, thumbnail, favicon...); facade còn ~400 dòng giữ
  nguyên API công khai. Đây là thay đổi kỹ thuật thuần túy, không đổi
  hành vi (đã kiểm chứng bằng toàn bộ smoke test).

### PR 3 — Tốc độ phát, khoá hướng, mở bằng app khác
- **Tốc độ phát 0.5×–2×:** menu tốc độ (`0.5/0.75/1/1.25/1.5/2`) là hằng
  số Rust; `Action::SetSpeed` snap về mục gần nhất rồi phát
  `ApplyPlaybackRate` để Kotlin áp `playbackRate` qua JS lên mọi
  `<video>` (vào fullscreen lần sau vẫn giữ tốc độ đã chọn).
- **Khoá hướng trên lớp phủ:** nút khoá ở Rust `ToggleOrientationLock`
  chụp trục hiệu lực từ cài đặt + kích thước video (auto + video dọc khoá
  theo trục của nội dung); mở khoá khôi phục cài đặt của người dùng.
- **"Mở bằng ứng dụng khác":** mục menu chỉ hiện khi URL trỏ thẳng tới
  tệp media (`url::is_direct_media` ở Rust: đuôi `.mp4/.webm/.mkv/.mp3/
  .m3u8/...`, không tính query), mở bằng ACTION_VIEW của hệ thống.

### PR 4 — Tính năng web: tải tệp lên, hộp thoại JS, kéo-để-tải-lại, quyền theo trang, in/PDF
- **Tải tệp lên:** `onShowFileChooser` mở picker hệ thống (đúng loại
  chấp nhận, hỗ trợ nhiều tệp), kết quả về qua `onActivityResult`; một
  callback treo tại một thời điểm (picker mới/đóng tab huỷ cái cũ).
- **Hộp thoại JavaScript:** `alert/confirm/prompt` hiện trên Activity
  (kèm ô nhập cho prompt, đúng một câu trả lời cho `JsResult`).
- **Quyền theo trang (mặc định HỎI):** module Rust `permissions`
  (`origin_of` chuẩn hoá origin; kho quyết định `origin|tài nguyên|
  quyết định` cho camera/microphone/location, mặc định `ask`). Đã lưu
  thì trả lời lặng lẽ (một `deny` đã lưu chặn cả yêu cầu, không hỏi lại);
  chưa có thì hiện hộp thoại cho phép/chặn kèm "ghi nhớ lựa chọn".
  Nguyên tắc cũ "không bao giờ tự cấp quyền" được giữ nguyên.
- **Kéo xuống để tải lại** trang (`SwipeRefreshLayout` quanh WebView) và
  **In / Lưu PDF** qua khung in hệ thống từ menu trang.

### Số liệu
- **LOC** (`scripts/loc.sh`): Rust src 4422, Kotlin logic 969, platform
  3229, UI 3849; tỉ lệ Rust/logic 4.56 ≥ 3.0 (ngân sách CI đạt). Chuỗi ký
  tự giao diện: 218 khóa mỗi ngôn ngữ EN/VI.
- **Chưa kiểm chứng trên máy thật** cho toàn bộ 0.7.2 — xem danh sách
  thử máy thật trong `TODO.md`.

## [0.7.1] — 2026-12-24 — Nâng cấp trải nghiệm xem video (2 PR + phát hành)

### PR 1 — Toàn màn hình và xoay ngang
- **Trình phát của trang giờ vào được toàn màn hình thật:** `onShowCustomView`
  phủ một `FrameLayout` nền đen lên toàn bộ `decorView` của Activity (trên
  Compose), `onHideCustomView` gỡ sạch. Chỉ một custom view tại một thời
  điểm; yêu cầu thứ hai bị từ chối qua callback của chính nó.
  `getDefaultVideoPoster` trả ảnh trong suốt 2×2 (không nháy trắng),
  `getVideoLoadingProgressView` là vòng xoay nhỏ giữa nền đen.
- **Immersive đúng chuẩn:** ẩn `systemBars` với
  `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`, `layoutInDisplayCutoutMode =
  SHORT_EDGES` (API 28+), `keepScreenOn`, `setDecorFitsSystemWindows(false)`;
  thoát khôi phục đủ (kể cả độ sáng ghi đè của cử chỉ ở PR 2).
- **Hướng:** `SENSOR_LANDSCAPE` mặc định khi vào; thăm dò JS
  (`videoWidth/videoHeight`) hiệu chỉnh video dọc về `UNSPECIFIED` để không
  ép xoay ngang (PR 2 chuyển quyết định này sang Rust `orientation_for`).
- **Rust giữ trạng thái:** `UiState.video_fullscreen` + `video_fullscreen_tab`,
  `Action::VideoFullscreenEntered/Exited`, `Effect::ExitFullscreen`;
  `BackAction::ExitFullscreen` ưu tiên cao nhất (trước đóng thanh địa chỉ).
  Đổi tab khỏi tab toàn màn hình, đóng tab đó (Close/CloseOthers/CloseAll)
  hoặc renderer chết đều phát `ExitFullscreen` để không kẹt màn đen.
  UI Compose giữ nguyên bố cục bên dưới lớp phủ (gỡ host sẽ tách WebView
  đang giữ custom view); thanh dưới bị ẩn bằng alpha khi toàn màn hình.
- **Manifest:** `configChanges` thêm `smallestScreenSize|screenLayout|
  density|layoutDirection`, `hardwareAccelerated="true"` (xoay máy không
  tạo lại Activity).
- Test: Rust (ưu tiên Back, vào/ra toàn màn hình, thoát bắt buộc khi
  chuyển/đóng tab và render-gone, không thoát khi chuyển sang chính tab
  đó) + instrumented `FullscreenVideoTest` (lớp phủ nằm trên decorView,
  `keepScreenOn`, `SENSOR_LANDSCAPE`, cutout `SHORT_EDGES`, từ chối view
  thứ hai, khôi phục đủ khi ẩn, đóng tab thoát sạch, phím Back thật thoát
  qua Compose handler).

### PR 2 — Hình trong hình, tự phát, điều khiển, mục Cài đặt → Video
- **Quyết định ở Rust (`core/src/video.rs`):** `should_enter_pip(fullscreen,
  playing, setting)`, `orientation_for(setting, width, height)` trả mã
  `landscape|portrait|unspecified` (cài đặt tường minh thắng; `auto` theo
  hình dạng video, chiều chưa biết mặc định ngang rồi thăm dò hiệu chỉnh),
  `adjust_level(current, delta)` ánh xạ vuốt → mức (kẹp [0,1], an toàn NaN).
  Test Rust đầy đủ bảng chân trị.
- **PiP:** manifest `supportsPictureInPicture` + `resizeableActivity`.
  Khi toàn màn hình, thăm dò JS mỗi 2 giây cập nhật trạng thái phát/dims;
  bấm Home/chuyển app (`onUserLeaveHint`) vào PiP chỉ khi Rust cho phép;
  Android 12+ dùng thêm `setAutoEnterEnabled` + seamless resize, tỉ lệ
  khung theo video kẹp trong biên nền tảng [0.41841, 2.39]. Mục menu
  "Hình trong hình" (bật khi đang toàn màn hình; khi toàn màn hình lớp phủ
  che menu nên đường Home tự động mới là đường dùng thật). `pauseAll()` bỏ
  qua tab nguồn PiP (nếu không video đóng băng trong cửa sổ nổi); đóng PiP
  (Activity dừng) thì dừng video qua JS + `onPause`, mở rộng từ PiP thì
  phát tiếp.
- **Tự phát:** công tắc Video → "Cho phép tự phát video" (mặc định tắt,
  lưu Rust `allow_autoplay`), áp `mediaPlaybackRequiresUserGesture` cho
  mọi WebView kể cả ẩn danh, có hiệu lực ngay với tab đang mở.
- **Cử chỉ toàn màn hình:** vuốt nửa trái = độ sáng (`screenBrightness`,
  khôi phục khi thoát), nửa phải = âm lượng (`STREAM_MUSIC`), chạm đúp
  hai bên tua ∓10s (JS bọc try/catch). Chạm đơn và kéo ngang chuyển tiếp
  cho trình phát của trang. Chỉ báo nhỏ thoáng qua (☀%/🔊%/±10s). Tắt được
  trong Cài đặt → Video. Lưu ý: lần vuốt sáng đầu tiên bắt đầu từ 0.5 khi
  chưa có ghi đè cửa sổ (không đọc được độ sáng hệ thống).
- **Cài đặt → Video:** Tự phát, Hình trong hình, Cử chỉ toàn màn hình,
  Hướng toàn màn hình (Tự động/Ngang/Dọc) — 11 khóa chuỗi mới EN+VI (199
  khóa/mỗi ngôn ngữ). Lưu ở Rust settings (`allow_autoplay`, `pip_enabled`,
  `fullscreen_gestures`, `video_orientation`).
- Test: instrumented (chốt quyết định FFI, công tắc tự phát áp thật lên
  WebView hai chiều, cử chỉ dispatched thật lên container: chạm đơn đi
  xuyên không hiện chỉ báo, vuốt phải tăng âm lượng, vuốt trái đặt độ
  sáng, chạm đúp hiện +10s; PiP bị từ chối khi trình phát tạm dừng).

### Tách hạng mục — Phát nền chuyển sang v0.7.2
- Hạng mục 11 (phát âm thanh khi thu nhỏ/tắt màn hình bằng Foreground
  Service `mediaPlayback` + MediaSession) **tách khỏi 0.7.1** theo điều
  khoản dự phòng đã thống nhất: cơ chế khởi động FGS từ nền và hành vi
  media khi trang bị ẩn khác nhau mạnh giữa các bản Android/OEM, không
  kiểm chứng được bằng emulator. Đưa vào đầu kế hoạch v0.7.2 trong
  TODO.md, làm cùng đợt thử máy thật.
- versionName **0.7.1** / versionCode **21**, Latest kèm cả hai APK.
  README (chỉ tiếng Anh), CHANGELOG, TODO.md cập nhật; TODO viết lại gọn
  cho mốc mới.
- **Chưa kiểm chứng trên máy thật:** xoay cảm biến thật và tai thỏ; cử chỉ
  vuốt (độ nhạy mép màn hình); PiP bằng cử chỉ Home trên Android 12+;
  các màn hình ở chế độ ngang (chỉ rà soát mã: bố cục cuộn/thích ứng).
  Xem TODO.md.

## [0.7.0] — 2026-12-24 — Trong trang, chế độ máy tính, chia sẻ (3 PR tuần tự, phát hành ở PR cuối)

### PR 1 — Tìm trong trang
- **Trạng thái thanh tìm nằm ở Rust:** `BrowserSession` có `find_open` /
  `find_query` / `find_current` / `find_total` trong `UiState` và các Action
  `OpenFind` / `CloseFind` / `FindQueryChanged` / `FindNext` /
  `FindPrevious` / `FindResult`. Effect mới: `FindInPage(queries)` /
  `FindNext` / `FindPrevious` / `ClearFind`.
- **Tìm không phân biệt dấu tiếng Việt trong khả năng của nền tảng:**
  `text::find_query_variants` cho thứ tự thử — truy vấn như đã gõ trước,
  bản bỏ dấu (`strip_diacritics`) sau; Kotlin chạy `WebView.findAllAsync`
  theo từng biến thể (luồng chính, generation guard, try/catch) và báo kết
  quả về Rust. Chuyển trang quên số đếm nhưng giữ thanh + truy vấn,
  `PageFinished` tìm lại; đổi tab đóng thanh tìm.
- **UI:** mục "Tìm trong trang" trong menu + thanh tìm nổi trượt xuống trên
  thanh địa chỉ (ô nhập, nhãn "hiện tại/tổng" hoặc "Không tìm thấy",
  nút trước/sau/đóng); Back đóng thanh tìm trước mọi hành động khác;
  tôn trọng giảm chuyển động. Test Rust 3 ca + instrumented
  `FindInPageTest` (trang cục bộ: đếm đúng, findNext bước đúng, biến thể
  bỏ dấu khớp văn bản không dấu).

### PR 2 — Chế độ máy tính + bảng thông tin trang
- **Desktop site theo từng tên miền, nhớ ở Rust:** tập miền lưu trong
  setting `desktop_sites` (nối bằng dấu phẩy, nạp lười lần đầu dispatch).
  `Action::ToggleDesktop` đổi trạng thái miền của tab đang chọn (tab ẩn
  danh không bao giờ lưu), ghi bền và phát `ApplyDesktopMode` + `Reload`.
  `UiState.desktop_mode` + `BrowserSession.desktop_mode()` cho Kotlin vẽ
  dấu tích.
- **UA do Rust quyết định:** hàm UniFFI mới `user_agent_for(ua, desktop)` —
  tắt thì giữ nguyên UA nền tảng, bật thì viết lại UA Android thành dạng
  máy tính (`X11; Linux x86_64`, bỏ `wv`/`Version/4.0`/`Mobile`). Effect
  `ApplyDesktopMode` được phát trước khi tải (Navigate/Submit/SwitchTab/
  PageStarted) để request đầu tiên đã mang đúng UA; Kotlin áp
  `userAgentString` + `useWideViewPort`/`loadWithOverviewMode`
  (`TabWebViewManager.setDesktopMode`, chụp UA nền tảng lúc tạo WebView).
- **Bảng thông tin trang từ khiên/ổ khóa:** chạm biểu tượng khiên (kèm số
  chặn) hoặc ổ khóa ở thanh địa chỉ mở dialog gọn trong một chỗ (thay cho
  khối thông tin cũ trong menu): tên miền (Rust `pretty_host`), phân loại
  bảo mật từ Rust `site_security` (`https`/`http`/`file`/`other` → nhãn
  đã bản địa hóa), số yêu cầu đã chặn + các miền bị chặn nhiều nhất, nút
  "Tắt chặn cho trang này"/"Bật chặn cho trang này" (theo trạng thái
  whitelist) và "Tải lại không chặn quảng cáo". Ổ khóa ở thanh địa chỉ
  cũng dùng `site_security` thay cho kiểm tra chuỗi ở Kotlin.
- Test Rust: biến đổi UA (giữ nguyên khi tắt, viết lại khi bật, trường hợp
  biên), phân loại bảo mật, luồng toggle (ghi bền + effect + reload),
  no-op cho tab trống/ẩn danh, desktop áp trước `LoadUrl`. Instrumented
  `DesktopModeTest`: WebView thật đổi sang UA desktop rồi khôi phục đúng
  UA nền tảng.

### PR 3 — Chia sẻ, mã QR của trang, gợi ý tìm kiếm, vuốt đổi tab — PHÁT HÀNH 0.7.0
- **Chia sẻ trang** (Intent gửi văn bản link + tiêu đề), **sao chép liên
  kết** (clipboard + toast "Đã sao chép liên kết"), và **"Hiện mã QR"**:
  Rust dùng crate `qrcode` (0.14.1, tắt tính năng ảnh để không phình APK)
  sinh ma trận module (`qr_matrix(text) -> QrMatrix{size, modules}` không
  gồm quiet zone, giới hạn 2048 ký tự); Kotlin vẽ Canvas (thêm viền), có
  nút chia sẻ ảnh (FileProvider + cache) và lưu ảnh (MediaStore Pictures
  từ API 29, thư mục ảnh của app ở bản thấp hơn). Link quá dài thì hiện
  nhãn "quá dài cho mã QR" thay vì mã lỗi.
- **Gợi ý thanh địa chỉ có biểu tượng theo loại:** `SuggestionRow.kind`
  (`bookmark`/`history`/`search`); truy vấn không phải URL được dẫn đầu
  bằng hàng "tìm kiếm" (điều hướng đi qua `normalize` như thường nên dùng
  đúng công cụ tìm kiếm trong Cài đặt). Icon: sao = dấu trang, đồng hồ =
  lịch sử, kính lúp = tìm kiếm.
- **Vuốt ngang trên thanh địa chỉ (đang thu gọn) để đổi tab:** Rust quyết
  định tab đích (`NextTab`/`PreviousTab` theo thứ tự hiển thị, vòng tròn;
  lõi dùng chung `apply_switch` với `SwitchTab`); Kotlin chỉ đo cử chỉ kéo
  (>64dp, trái = tab kế). Một tab thì không làm gì.
- versionName **0.7.0** / versionCode **20**, phát hành Latest kèm
  `app-debug.apk` + `app-release.apk`. README (chỉ tiếng Anh) cập nhật
  Status/Features; `TODO.md` viết lại gọn (lịch sử cũ dời sang
  `docs/HISTORY.md`).
- Kiểm thử: Rust (QR finder/shape/biên, `kind` + hàng tìm kiếm, next/prev
  vòng + no-op), instrumented `QrMatrixTest` qua FFI trên emulator.
  **Chưa kiểm chứng trên máy thật**: cảm giác cử chỉ vuốt, hiển thị QR/lưu
  ảnh thật, desktop trên trang thật (xem TODO.md).

## [0.6.3] — 2026-12-23 — Sửa hiển thị + chặn quảng cáo thật + đa ngôn ngữ + định dạng mã (đang triển khai theo 4 PR, chỉ phát hành ở PR cuối)

### PR 1 — Sửa lỗi hiển thị và các lỗi nhỏ (từ ảnh chụp máy thật)
- **Chữ vô hình trên nền đen:** `AdblockSettingsScreen`, `WhitelistScreen`,
  `DownloadsScreen` trước đây không có Scaffold/Surface nên `LocalContentColor`
  mặc định là màu đen trên nền tối. Bọc cả 3 màn hình bằng Scaffold +
  TopAppBar (nút quay lại + tiêu đề) như HistoryScreen, đồng thời bọc NavHost
  bằng `Surface(color = background, contentColor = onBackground)` ở gốc
  AERONApp để không màn hình nào còn thiếu màu chữ mặc định.
- **Test hồi quy tương phản:** instrumented test `ThemeContrastTest` chạy
  từng route ở theme sáng và tối, kiểm tra `LocalContentColor` tương phản
  với nền ≥ 4.5:1 (WCAG AA) — chạy trong emulator smoke của CI.
- **Version lấy từ BuildConfig:** AboutScreen không còn ghi cứng "Phiên bản
  0.6.1"; hiển thị `BuildConfig.VERSION_NAME` + `VERSION_CODE` qua string
  resource `about_version`. Đã rà soát toàn bộ mã nguồn: không còn chuỗi
  version viết cứng nào khác.
- **Preset "Cân bằng" áp dụng thật lần đầu:** nếu chưa có thiết lập
  `filter_preset`, lần khởi động đầu tiên áp dụng preset balanced thật sự
  (ghi preset + trạng thái từng danh sách vào Rust storage) thay vì chỉ hiển
  thị nhãn. Thêm mô tả ngắn dưới hàng chọn mức Cân bằng/Mạnh/Tùy chỉnh.
  Chạm công tắc danh sách khi đang ở Cân bằng/Mạnh vẫn tự chuyển sang Tùy
  chỉnh như trước.

### PR 2 — Chặn quảng cáo: sửa cho chặn được thật
- **Chẩn đoán vì sao bộ đếm bằng 0 trên trang đầy quảng cáo:** trước đây
  `cosmetic_css` chỉ dùng `hide_selectors` theo hostname, bỏ qua toàn bộ
  luật ẩn CHUNG `##.class`/`##id` (phần lớn luật cosmetic của EasyList/
  ABPVN); URL ABPVN trong registry (`data/abpvnlite.txt`) đã chết nên danh
  sách tiếng Việt không bao giờ tải được; cửa sổ bật lên (window.open)
  chưa được xử lý.
- **URL ABPVN sửa theo nguồn chính thức:**
  `https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn.txt`
  (bản đầy đủ, cập nhật hằng ngày).
- **Lọc giao diện CHUNG chạy thật:** Rust `cosmetic_generic_css(url,
  classes, ids)` dựa trên `hidden_class_id_selectors` kèm exceptions của
  `url_cosmetic_resources` và tôn trọng `generichide` (giới hạn 32 KiB).
  Kotlin tiêm script thu thập class/id ở `onPageStarted`, gửi qua
  `@JavascriptInterface` (luồng nền) sang Rust, nhận CSS và gắn vào
  `<style id="aeron-cosmetic-generic">`; MutationObserver (debounce
  250 ms, tối đa 24 vòng) xử lý phần tử thêm động. Bỏ qua trang trong
  danh sách trắng và khi tắt "Ẩn khung quảng cáo".
- **Cửa sổ bật lên:** `onCreateWindow` + `setSupportMultipleWindows`;
  quyết định ở Rust (`should_block_popup`: công tắc bật + không có cử chỉ
  người dùng + luật `$popup`). Bị chặn thì báo "Đã chặn cửa sổ bật lên"
  kèm nút "Cho phép một lần"; được phép thì mở trong tab hiện tại.
- **Mặc định theo ngôn ngữ:** `preset_list_ids(preset, lang)` — mức Cân
  bằng bật ABPVN chỉ khi ngôn ngữ hệ thống là tiếng Việt; người dùng vẫn
  bật tay được. Chưa tìm thấy nguồn danh sách cờ bạc/lừa đảo tiếng Việt
  độc lập đủ tin cậy để thêm vào mức Mạnh (ABPVN đã bao gồm các miền
  này) — ghi chú trong TODO, không tự chế danh sách.
- **Màn hình Chặn quảng cáo có mục "Chẩn đoán":** số yêu cầu đã kiểm tra
  (`EngineStats.inspected` mới trong Rust), nguồn engine (cache/dựng mới)
  + thời gian nạp, nút "Kiểm tra bộ lọc" chạy `check_network` cho các URL
  quảng cáo mẫu (Google syndication, DoubleClick, ABPVN) và hiển thị kết
  quả chặn/không chặn từng URL.
- **Kiểm tra thật trong CI:** workflow `filterlists-live.yml` tải mọi
  danh sách bằng URL thật trong registry, dựng engine, khẳng định các URL
  quảng cáo mẫu bị chặn và URL thường (developer.android.com,
  wikipedia.org) không bị chặn. Test ngoại tuyến cố định
  (`offline_sample_rules_block_ads_not_content`) chạy mọi lúc không cần
  mạng.
- **Instrumented test end-to-end:** HTTP server cục bộ phục vụ trang có
  `/ads/banner.gif`, `/ads/ad.js`, `<div class="ad-banner">` (kèm phần tử
  thêm động bằng JS); nạp luật `||127.0.0.1/ads/` + `##.ad-banner` vào
  engine; mở trang bằng WebView thật qua TabWebViewManager; khẳng định số
  đã chặn > 0 và cả hai phần tử đều `display:none`.
- **Giới hạn WebView ghi trong README/AGENTS.md:** không chặn được quảng
  cáo trong video YouTube và request Service Worker; quảng cáo cùng tên
  miền với trang chỉ ẩn được bằng lọc giao diện.

### PR 4 — Định dạng mã, cách đo mới, tách AdblockManager — PHÁT HÀNH 0.6.3
- **Định dạng toàn bộ Kotlin bằng Spotless/ktlint 1.3.1** (CI chạy
  `:app:spotlessCheck`; `.editorconfig` giới hạn 120 ký tự/dòng): mã packed
  nhiều lệnh trên một dòng trước đây nay mỗi lệnh một dòng. Hai rule được tắt
  có ghi chú trong cấu hình vì xung đột idiom Compose: `function-naming`
  (tên hàm `@Composable`) và `no-wildcard-imports` (layout/material3).
- **`scripts/loc.sh` đo số dòng ĐÃ định dạng và dùng ngân sách tỉ lệ:**
  Rust src / Kotlin logic ≥ 3.0 thay cho trần tuyệt đối ≤ 800 đo trên mã
  packed. Số trung thực sau format: Rust src 3236, tests 1281, UI 3139,
  logic 890, platform 1372, logic+platform 2262, tỉ lệ 3.64 — script thoát
  khác 0 (CI đỏ) khi tỉ lệ dưới 3.0. Nhóm platform nay gồm cả
  WebViewExtras/CacheManager/FilterListRegistry/FilterListDownloader vốn
  nằm ngoài phép đo trước đây.
- **Tách `AdblockManager.kt`** thành `FilterListRegistry` (registry,
  preset, cờ bật/tắt, đường dẫn tệp), `FilterListDownloader` (tải danh sách
  qua HTTP, lưu lỗi dạng mã) và phần lõi engine còn lại trong
  `AdblockManager` (rebuild từ đĩa/engine cache, truy vấn chặn, cosmetic,
  thống kê). Hành vi không đổi; toàn bộ bề mặt gọi cũ được giữ qua facade.
- Hoàn thiện chuỗi 0.6.3; xem `docs/ARCHITECTURE.md` §6a.

### PR 3 — Đa ngôn ngữ: tiếng Anh mặc định, tiếng Việt theo hệ thống
- **Tài nguyên tách theo ngôn ngữ:** `res/values/strings.xml` là tiếng Anh
  (mặc định), `res/values-vi/strings.xml` là tiếng Việt; ứng dụng theo
  ngôn ngữ hệ thống (ngôn ngữ khác rơi về tiếng Anh). Thêm
  `res/xml/locales_config.xml` (en, vi) + `android:localeConfig` để
  Android 13+ có lựa chọn ngôn ngữ riêng cho ứng dụng trong Cài đặt hệ
  thống. Không có công tắc chuyển ngôn ngữ trong ứng dụng.
- **Mọi chuỗi viết cứng trong Kotlin đều chuyển sang tài nguyên:** các màn
  hình About, AdblockSettings, Browser (kể cả banner popup PR2), Cache,
  Downloads, Home, Settings, Whitelist; Toast cảnh báo cơ sở dữ liệu dự
  phòng ở AERONApplication; toàn bộ contentDescription. Số đếm quy tắc
  danh sách lọc dùng `<plurals>` (rule/rules). Ngày tháng dùng
  DateFormat theo Locale hệ thống, số dùng NumberFormat theo Locale,
  cỡ cache đổi từ Locale.US sang Locale mặc định.
- **Rust không còn trả chuỗi hiển thị:** tên danh sách lọc trong registry
  đã bỏ dấu tiếng Việt; Kotlin hiển thị tên theo id qua
  `list_name_<id>` (fallback tên gốc Rust). Lỗi tải danh sách lưu dưới
  dạng mã (`NO_URL`, `EMPTY_BODY`, `HTTP_404`, `NETWORK_ERROR`, `missing`,
  `empty`) và được dịch ở tầng hiển thị. Bộ máy tìm kiếm tiếng Việt và
  tìm kiếm không dấu giữ nguyên cho mọi ngôn ngữ.
- **CI kiểm tra i18n:** job mới chạy `scripts/check_i18n.py` — parity khóa
  giữa values và values-vi (cả `strings` lẫn `plurals`), khớp placeholder
  theo từng khóa, và cấm dấu tiếng Việt trong phần code của
  `app/src/main/kotlin` (comment được miễn). Thêm instrumented test
  `LocaleResourceTest` phân giải chuỗi thật dưới cấu hình en/vi.
- README ghi chú ứng dụng có tiếng Anh + tiếng Việt theo hệ thống
  (README chỉ giữ tiếng Anh).

## [0.6.2] — 2026-12-22 — Mở màn hình tab tức thì + bản release tối ưu (đang triển khai theo 3 PR)

### PR 1 — Sửa độ trễ khi mở màn hình tab
- Thumbnail chụp bằng **PixelCopy trên luồng nền riêng** (không còn `WebView.draw`
  trên luồng chính khi bấm nút Tab); chụp debounce ~600 ms sau `PageFinished`
  (`Effect::ScheduleCapture`), chụp ngay khi chuyển tab/ẩn app (`pauseAll`).
  Thất bại thì bỏ qua lần chụp, không fallback draw. Bitmap đầu ra dùng pool nhỏ.
- `UiState.tab_sections`: Rust phân đoạn sẵn pinned/nhóm/chưa nhóm — màn hình tab
  không còn tự tính phân đoạn. `LazyVerticalGrid` có `key` + `contentType`, ảnh
  giải mã qua `LruCache` theo `thumbKey`, cập nhật tại chỗ khi chụp nền xong
  (`thumbTick`). Bỏ `Action::CapturePreview` (nguyên nhân giật).
- Đo giờ vào màn hình bằng `Trace` + log `AERON_PERF tabsEnterMs` (mục tiêu
  ≤100 ms cho phần nội dung, không gồm chuyển cảnh 250 ms sẵn có).
- **Bản release tối ưu:** R8 `minify` + `shrinkResources`, ký bằng
  `debug.keystore`, cùng applicationId (`.debug`) để cài đè bản debug; Release
  kèm cả `app-debug.apk` và `app-release.apk`. Emulator smoke khởi động cả hai.
  Keep rule đầy đủ cho JNA/UniFFI (`com.sun.jna.**`, `uniffi.aeron_core.**`).
  Baseline profile thật chưa tạo được trong CI (cần chạy benchmark trên máy
  thật) — giữ tệp khởi tạo hiện có.

### PR 2 — Chặn quảng cáo mạnh hơn, bật/tắt theo từng danh sách
- **Nhiều danh sách lọc do Rust quản lý:** EasyList, EasyPrivacy, uBlock
  Ads/Privacy/Unbreak/Badware, ABPVN, AdGuard Base, Peter Lowe (định dạng
  hosts — Rust chuyển thành rule `||domain^` ở tầng tải), và URL tùy chỉnh
  (đã sửa lỗi: trước đây URL tùy chỉnh được tải xuống nhưng không bao giờ
  được dùng). Bật mặc định: EasyList, EasyPrivacy, uBlock Ads, ABPVN.
  Registry/preset nằm trong Rust (`filter_lists`, `preset_list_ids`); Kotlin
  chỉ tải file (timeout 15 s, retry+backoff, ETag/Last-Modified), lưu vào
  `filesDir/filterlists/`, và báo trạng thái về Rust settings.
- **Settings → Chặn quảng cáo:** công tắc chính; preset Cân bằng/Mạnh/Tùy
  chỉnh do Rust đặt; từng danh sách có công tắc riêng + số rule + ngày cập
  nhật + lỗi tải; nút "Cập nhật tất cả"; thêm công tắc "Ẩn khung quảng cáo
  (cosmetic)", "Chặn trình theo dõi", "Chặn cửa sổ bật lên". File
  rỗng/hỏng bị từ chối khi nạp — nếu mọi danh sách đều hỏng thì giữ nguyên
  engine cũ. Cập nhật nền hằng ngày bằng WorkManager (cần mạng).
- **Chặn theo loại tài nguyên:** Rust `guess_request_type` (đuôi file →
  header Accept → XHR) cấp `script/stylesheet/image/font/media/
  xmlhttprequest/subdocument/other`; Kotlin truyền đúng loại kèm header và
  cờ `isForMainFrame`. Không bao giờ chặn tài liệu khung chính — có test
  Rust kiểm chứng.
- **Cosmetic filtering:** Rust trả CSS ẩn phần tử quảng cáo theo từng trang
  (rule `##`/`#@#`, tôn trọng `generichide`, giới hạn 32 KiB); Kotlin nhúng
  thẻ `<style id="aeron-cosmetic">` khi trang bắt đầu tải và khi tải xong.
- **Khiên trên menu trang:** "Đã chặn N trên trang này" + các tên miền bị
  chặn nhiều nhất (Rust đếm theo cặp trang nguồn–tên miền đích), "Tắt chặn
  cho trang này" (whitelist), "Tải lại không chặn quảng cáo" (bỏ qua chặn
  cho lần tải đó).
- Giới hạn nền tảng WebView: quảng cáo trong luồng phát video (YouTube) và
  service worker không chặn được ở tầng này — xem README.
- Ngân sách hiệu năng cho `check_network` và nạp engine: `docs/PERF.md`.

### PR 3 — Cache: khởi động ấm, trang đã lưu offline, ẩn danh sạch (bản release cuối)
- **Cache engine đã biên dịch:** engine quảng cáo được serialize vào
  `cacheDir/engine.cache` kèm version + hash của tập danh sách đang bật
  (`save_engine_cache`/`load_engine_cache` trong Rust). Khởi động sau match
  hash sẽ nạp thẳng engine đã biên dịch, không phải build lại từ hàng nghìn
  rule; khác version/hash thì tự build lại ở nền và ghi đè cache. Mục tiêu
  warm load ≤ 300 ms (`docs/PERF.md`).
- **Chính sách cache WebView do Rust quyết định** (`cache_mode_for`):
  trực tuyến dùng `LOAD_DEFAULT`; mất mạng và cho phép trang đã lưu thì
  `LOAD_CACHE_ELSE_NETWORK` (hiển thị nhãn "Bản đã lưu (offline)"); ẩn danh
  luôn `LOAD_NO_CACHE`, tắt DOM storage/database và xóa cache + lịch sử của
  WebView khi đóng tab. Connectivity thay đổi được lắng nghe để áp dụng lại
  cho mọi tab.
- **Ảnh xem trước + favicon có ngân sách:** evict cũ nhất theo quyết định
  của Rust (`cache_evictions`/`cache_total_size` trên dữ liệu
  `{name,size,last_used}` Kotlin báo lên); ảnh xem trước tối đa ~30 MB,
  favicon theo tên miền trong `cacheDir/favicons`.
- **Chỉ mục gợi ý trong bộ nhớ (Rust):** lịch sử + bookmark được gấp sẵn
  (bỏ dấu, thường hoá) một lần, dựng lại lười khi dữ liệu thay đổi
  (generation counter); mỗi lần gõ phím chỉ quét chỉ mục đã gấp, không truy
  vấn SQLite. Benchmark 10k mục trong test (cổng ≤ 5 ms).
- **ETag/Last-Modified** cho tải danh sách lọc (304 = không tải lại) và
  `needs_update` theo tuổi file — đã có từ PR2, giữ nguyên.
- **Settings → "Bộ nhớ đệm (Cache)":** dung lượng theo loại (Rust tính từ
  danh sách file Kotlin báo), các nút xóa cache web / ảnh xem trước / tất
  cả, công tắc "Cho phép mở trang đã lưu khi offline" và giới hạn
  100/250/500 MB (mặc định 250 MB, áp dụng cho ngân sách ảnh xem trước).
  Xóa cache không bao giờ đụng lịch sử/bookmark/cài đặt/cookie.
- versionName lên **0.6.2** / versionCode 18 — release cuối của đợt 3 PR,
  kèm cả `app-debug.apk` và `app-release.apk` (R8).

### Fixed — hotfix sau PR2 (trước PR3, không bump version)
- **Sập app khi tải xong bất kỳ trang nào:** chụp thumbnail hẹn giờ debounce
  600 ms trên luồng nền "aeron-thumb" rồi đọc trạng thái WebView (`progress`,
  kích thước, vị trí) ngoài luồng chính, ném `RuntimeException: A WebView
  method was called on thread 'aeron-thumb'` ngay sau `PageFinished`. Đã
  tách luồng: hẹn giờ + đọc snapshot WebView/cửa sổ ở luồng chính;
  PixelCopy/cắt/nén/ghi file ở luồng nền với snapshot đã đọc; mọi bước bọc
  try/catch (lỗi thì bỏ qua, giữ placeholder). Bật StrictMode chỉ-log cho
  bản debug. Thêm instrumented test `ThumbnailCaptureThreadTest` chạy trong
  smoke CI (nạp trang cục bộ vào WebView thật, chờ hết debounce, kiểm tra
  process còn sống + file thumbnail) để bắt đúng loại lỗi này.

## [0.6.1] — 2026-12-22 — Ảnh xem trước tab đúng tỉ lệ + thanh địa chỉ gọn

- **Ảnh xem trước tab không còn méo:** `TabWebViewManager.captureThumbnail` dùng
  một hệ số scale chung theo chiều rộng, xuất bitmap 360×270 (4:3, cắt phần trên
  trang thay vì co), nén WEBP và dọn các ảnh cũ của tab. Chỉ chụp khi trang đã
  vẽ xong (bỏ qua trang trống/đang tải); chụp thêm khi mở màn hình lưới tab
  (`Action::CapturePreview`). Thiếu ảnh thì thẻ hiện chữ cái đầu của tên miền
  thay vì khung trắng.
- **Chống tab trống chồng chất:** `new_tab`/`Action::NewTab` — đang ở tab trống
  cùng loại (thường/ẩn danh) thì giữ nguyên và phát `Effect::FocusAddressBar`
  thay vì tạo tab mới. Thêm `Action::CloseBlankTabs` (menu màn hình tab: "Đóng
  tab trống", giữ ít nhất 1 tab, khôi phục được qua ngăn xếp đóng tab).
- **Logo trang chủ:** Home/About dùng `logo_home`/`logo_home_light` theo chế độ
  sáng/tối (nền trong suốt, bỏ khung đen), 96dp.
- **Thanh địa chỉ + thanh dưới:** ô địa chỉ 44dp một hàng — khiên kèm số quảng
  cáo đã chặn trên trang đang xem (hoặc ổ khoá HTTPS), giữa hiện tên miền trần
  do Rust tạo (`display_host` trong `UiState`, bỏ scheme/`www.`/đường dẫn), phải
  là nút tải lại/dừng; trang chủ hiện gợi ý mờ. Thanh dưới 52dp; tổng hai thanh
  ~96dp. Cuộn xuống ẩn mượt cả hai (`AnimatedVisibility` theo `address_compact`
  của Rust), cuộn lên hiện lại. Khi sửa địa chỉ có Sao chép/Xoá/**Dán** và gợi ý
  từ dấu trang + lịch sử (Rust `Storage::suggestions`, tìm không dấu).
- **Tìm kiếm không dấu:** `search_history`/`search_bookmarks` lọc phía Rust bằng
  search key (bỏ dấu tiếng Việt) thay vì SQL `LIKE`.

- Quy tắc phát hành mới: mọi bản phát hành theo số phiên bản là **Latest** (không
  còn gắn cờ pre-release). `release.yml` dùng `--latest` khi tạo release (và tự
  gắn lại `--latest` khi publish lại cùng commit); README mục "Installing the APK"
  hướng dẫn tải từ bản Latest. v0.6.0 đã được đánh dấu Latest. Tag nổi
  `aeron-debug-prerelease` (APK debug mới nhất từ `main`, do `android-build.yml`
  xuất bản lại mỗi lần push) giữ nguyên dạng pre-release để không tranh nhãn
  Latest với các bản theo phiên bản.

## [0.6.0] — 2026-12-22 — Tab và animation cốt lõi

- **Rust (`BrowserSession`):** tab groups (tạo/xoá/assign), pinned tabs (phân đoạn
  `pinned` trước trong thứ tự hiển thị), `CloseOthers`/`CloseAll`, ngăn xếp tab vừa
  đóng (tối đa 10, khôi phục nguyên vị trí + id + thumbnail; tab ẩn danh không bao
  giờ vào ngăn xếp), sắp xếp tab (`recent`/`title`/`url`), `MoveTab` (kẹp biên, tôn
  trọng ranh giới pinned), `PageScrolled` quyết định thu gọn thanh địa chỉ với
  hysteresis. `UiState` thêm `closed_count`, `sort_mode`, `groups`,
  `address_compact`; `TabState` thêm `pinned`, `group_id`, `thumb_key`,
  `last_active_ms`. `PageFinished` (tab đang chọn) và chuyển tab phát `Effect::CaptureThumbnail`.
  Định dạng session JSON v2 tương thích ngược (tệp cũ vẫn khôi phục).
- **Kotlin UI:** màn hình tab dạng lưới thẻ 2 cột với preview thumbnail (bitmap WebView
  chụp nền, lưu theo `thumb_key`), vuốt ngang để đóng, nhấn-giữ kéo để sắp xếp,
  menu từng thẻ (ghim/nhóm/đóng khác/đóng), mục "Đã ghim"/nhóm theo thứ tự Rust,
  nút khôi phục tab đã đóng (có badge đếm), dialog sắp xếp. Animation: chuyển màn
  hình fade+slide 250 ms (spring), thẻ mở/đóng + `animateItemPlacement`, WebView
  scale+fade khi mở tab, thanh tiến trình tải mượt, thanh địa chỉ co giãn theo cuộn
  trang, toolbar đổi màu mượt theo chế độ ẩn danh. Tôn trọng cài đặt giảm chuyển
  động của hệ thống (`ANIMATOR_DURATION_SCALE = 0` → thời lượng 0).
- Thêm `baseline-prof.txt` khởi tạo (startup classes) — profile đầy đủ sẽ sinh bằng
  generator khi có máy thật/emulator chạy startup benchmark.
- LOC (`scripts/loc.sh`): Rust src 2009 → 2551; Kotlin logic+platform 772 → **790**
  (giới hạn 800); Kotlin UI 1822 → 2398 (màn tab + animation).
- Kiểm thử: 8 test Rust mới cho toàn bộ tính năng tab; CI xanh toàn bộ gồm emulator
  cold-start smoke. **Chưa thử trên máy thật** (khiowi/gesture/thumbnail cần kiểm
  chứng trên thiết bị): vuốt đóng thẻ, kéo sắp xếp, độ mượt 60fps, thumbnail của
  trang thật, chuyển động giảm chuyển động.

## [0.5.8] — 2026-12-17 — Phần 3: move remaining logic to Rust

- `BrowserSession.dispatch(Action)` now also handles WebView events
  (`PageStarted` / `UrlChanged` / `TitleChanged` / `ProgressChanged` /
  `PageFinished` / `LoadError` / `RenderGone` / `ClearLoadError`) and
  `Stop` / `GoHome`; `UiState` gained `progress`, `is_loading`, `load_error`,
  `can_go_forward`, `generation`. History is written in Rust on
  `PageFinished` (incognito tabs skipped by tab state).
- `BrowserViewModel` rewritten as a thin bridge (214 → 100 code lines):
  forwards WebView events + user actions to Rust `dispatch`, mirrors
  `UiState` into Compose state, executes returned `Effect`s, persists the
  session file on IO.
- Bookmark/History/Settings/Adblock ViewModels merged into a single thin
  `StorageViewModel` (Rust `Storage` queries preserved; screen APIs kept).
- Dead Kotlin deleted: duplicate `model.Tab` / `BookmarkEntity` /
  `HistoryEntity` (UI now consumes Rust `TabState` / `BookmarkRow` /
  `HistoryRow` directly), `SessionDataStore` + `SessionMigration` (plain
  session file; one-time v0.5.3 migration ran in 0.5.7), unread
  `AERONApplication.session`, dead `TabWebViewManager` members
  (`findAllAsync`/`clearMatches`/`destroyAll`/`webView()`), unused
  `SettingsViewModel.javascriptEnabled`, Jetpack DataStore dependency.
- Kotlin logic+platform: 1128 → 772 lines (target ≤ 800 met). The remainder
  is WebView/OS glue that cannot live in Rust: `TabWebViewManager` (WebView
  lifecycle + callbacks), downloads (`DownloadUtil`/`DownloadCoordinator`),
  `AdblockManager` (HTTP cache + engine lifecycle), `StorageManager`
  (DB open/fallback), `CrashReporter` (crash log IO) and the two thin
  ViewModels above.

## [0.5.7] — HOTFIX: app văng ngay khi mở (cold-start crash của v0.5.6)

v0.5.6 không mở được trên máy thật: `AERONApplication.onCreate` gọi
`getDatabasePath("")` — tên rỗng khiến framework ném
`StringIndexOutOfBoundsException` (`charAt(0)`) trước khi UI kịp hiện. Đây là
hotfix: sửa khởi động trước, phần dời logic còn lại (Kotlin ≤ 800) chuyển sang
0.5.8 (PR B).

### Đã sửa (Phần 1 — khởi động)
- **`StorageManager.databaseDir()`**: dùng `getDatabasePath("aeron.db").parentFile`
  (cùng thư mục Room từng dùng), tạo thư mục nếu thiếu; là nơi duy nhất suy ra
  đường dẫn DB. Rà soát toàn bộ `getDatabasePath`/`filesDir`/`dataDir`: không còn
  chỗ nào dùng đường dẫn rỗng.
- **`CrashReporter.install(this)`** gọi ngay sau `super.onCreate()` (dòng bị rớt
  từ v0.5.4 được khôi phục) + thêm `CrashReporter.record(app, step, throwable)`
  để ghi lỗi không-fatal vào cùng file `aeron_crash.log`.
- **Từng bước khởi động được bọc try/catch riêng** trong `AERONApplication`
  (`runStep` + log + `CrashReporter.record`): TabWebViewManager, mở Storage,
  SessionDataStore, migrate settings, session migration, nạp adblock. Mở DB
  thất bại (bất kỳ lý do gì) → thử thư mục dự phòng `db_fallback`
  (`StorageManager.getOrFallback`, đặt cờ `usingFallback`) kèm Toast thông báo
  cho người dùng; chỉ khi cả 2 đều hỏng mới rethrow (CrashReporter đã armed).
- **`AdblockManager.initFilterList` chạy nền trên Dispatchers.IO**: nạp cache
  còn mới (<24h) trước và bật `ready` ngay khi engine có luật, rồi mới tải lại
  ở nền nếu `needs_update`. Trước đây việc tải mạng chạy trên luồng chính.
- **`SessionMigration` bỏ `runBlocking`**: thành `suspend fun` đọc DataStore trên
  IO với timeout 5s, không bao giờ throw. `BrowserViewModel` chờ migration này
  (IO) trước khi `load()`/`restore()` nên nâng cấp từ v0.5.3 vẫn khôi phục phiên
  ngay lần mở đầu, không chặn luồng chính.

### Kiểm thử chống tái diễn (Phần 2)
- **Robolectric JVM test** `StoragePathTest` (đường dẫn DB + CrashReporter.record
  + SessionMigration vô hại): chạy thật trong CI qua `:app:testDebugUnitTest`
  thuộc job *Build debug APK* (`build-and-test.yml`).
- **Instrumented test** `StartupSmokeTest`: mở `MainActivity` trên thiết bị/emulator,
  kiểm tra các singleton `lateinit` đã khởi tạo. Chỉ chạy trên emulator (không
  chạy host JVM) — job **Startup smoke test** (`.github/workflows/smoke-test.yml`,
  API 34 x86_64) cài APK, chạy test này, mở app lạnh, kiểm tra `pidof` còn sống
  sau 15s và logcat không có `FATAL EXCEPTION`. Để việc này chạy được, APK debug
  nay build thêm ABI **x86_64** (APK chỉ-arm không khởi động được trên emulator
  x86_64 — native core không load nổi).
- ⚠️ Smoke test trên emulator chỉ thay thế một phần máy thật; vẫn cần xác nhận
  thủ công trên thiết bị thật (mở app, duyệt web, cài đè 0.5.6).

## [0.5.6] — Chuyển logic sang Rust (Phần B, đang thực hiện)

Phần B: tiếp tục đưa logic trình duyệt từ Kotlin sang lõi Rust (`core/`) qua 3 PR
nhỏ tuần tự, mỗi PR phải xanh CI trước khi PR sau bắt đầu. Mục tiêu cuối: Rust
`core/src` ≥ 1800 LOC, Kotlin logic+platform ≤ 800 LOC. Mỗi PR đều có danh sách
thử thủ công (cài đè lên bản cũ: cài đặt / tab / lịch sử / dấu trang còn nguyên).

### PR1 — AdblockManager → Rust
- Lõi Rust (`core/src/lib.rs`, UDL `AdblockEngine`) giờ sở hữu: kiểm tra hợp lệ
  luật (bỏ dòng trống / dòng `!`), nạp lại từ file cache (`reload_from_file`),
  quyết định cache cũ (`needs_update`), và **đếm theo trang** (HashMap<host,u64>,
  `blocked_count_for(host)`; `blocked_count()` vẫn là tổng).
- Kotlin `AdblockManager.kt` chỉ còn tải file (platform `URL.readText()`) rồi gọi
  `checkNetwork` / `blockedCount`. Không còn logic chặn/đếm ở Kotlin.
- LOC: Rust core 1223 → 1270 (+47); Kotlin logic+platform 1141 → 1136 (−5).

### PR2 — `dispatch(Action) -> Update{UiState, Effects}` cho nav/tab; Rust ghi lịch sử
- UDL `BrowserSession` thêm `dispatch(Action) -> Update` và `set_storage(Storage)`;
  khai báo `Action` (9 biến thể, enum phức tạp), `Effect` (5 biến thể), `UiState` /
  `Update` (dictionary). Rust thêm `Action`/`Effect`/`UiState`/`Update` tương ứng.
- Kotlin `BrowserViewModel.kt` bây giờ chỉ CHUYỂN TIẾP sự kiện: new/select/close tab,
  navigate, back/forward/reload đều gọi `session.dispatch(...)`; `applyUpdate` chạy
  các `Effect` trả về (LoadUrl/GoBack/GoForward/Reload/Stop). Quyết định điều hướng
  nằm hoàn toàn ở Rust — Kotlin không còn logic tab của riêng mình.
- Lịch sử (history) giờ do Rust ghi: `onPageFinished` gửi `Action.PageFinished(url,
  title, incognito)`, Rust lưu vào `Storage` đã `setStorage` (chỉ khi không incognito).
  Kotlin không còn ghi history qua vòng lặp FFI.
- LOC: Rust core 1270 → 1444 (+174); Kotlin logic+platform 1136 → 1147 (+11, glue
  `applyUpdate`/`mirrorTabs`). Còn lại cho PR3: Rust ≥ 1800 (cần +356),
  Kotlin ≤ 800 (cần −347: xoá code chết + mỏng hoá `BrowserViewModel`).

### PR3 — Mỏng hoá Kotlin + Rust core ≥ 1800 LOC

- `BrowserViewModel.kt` thu gọn thành bộ chuyển tiếp thuần (dispatch → `UiState`
  `StateFlow` → chạy `Effect`); giữ lại `BrowserEvents` (WebView callback) và các
  `StateFlow` hạt nhân vì UI hiện tại vẫn đọc trực tiếp (chưa re-point sang
  `uiState` để tránh gãy build khi không có compiler trong môi trường này). Mọi
  quyết định tab/điều hướng/back/session đã nằm ở Rust `BrowserSession`.
- `AdblockManager.kt` chỉ còn cầu nối `shouldBlock(url,source,type)` →
  `checkNetwork` + tải filter list (platform), xoá mọi logic chặn/đếm.
- `BookmarkViewModel` / `HistoryViewModel` chỉ gọi `search_bookmarks` /
  `search_history` (Rust lọc/tìm kiếm) rồi mirror vào `StateFlow`; xoá logic
  filter/query ở Kotlin. `AdblockViewModel` mirror whitelist + blocked-count.
- Rust core (`core/src`): thêm `core/src/text.rs` (diacritic strip, Telex→Unicode,
  Levenshtein, fuzzy match — cho trình duyệt Việt), mở rộng registry search engine
  (thêm CocCoc, Baidu, Seznam, Qwant, Yahoo, Wikipedia, YouTube, SearXNG), và thêm
  `Storage.export/import_bookmarks_html` + `history_count` / `bookmark_count`.
- LOC (đo bởi `scripts/loc.sh`, `core/tests` tính riêng, không cộng vào core src):
  - **BEFORE**: Rust core `src` = 1452; Kotlin logic = 690, platform = 457,
    logic+platform = **1147**.
  - **AFTER**: Rust core `src` = **1814** (≥ 1800 ✅, +362); Kotlin logic = 564,
    platform = 457, logic+platform = **1021**.
  - Kotlin logic+platform chưa tới ≤ 800 (còn dư **221** LOC) — nguyên nhân: phần
    Kotlin còn lại là glue Android không thể dời sang Rust (quản lý WebView, tải
    file, crash report, SharedPreferences, entity, và interface `BrowserEvents` +
    các `StateFlow` hạt nhân UI đang đọc). Đã xoá code chết (`blockedCountFor`,
    import thừa) và gộp logic. Xem danh sách dư bên dưới.
- Dư Kotlin chưa dời được (reason):
  - `BrowserViewModel.kt` (~135): bắt buộc giữ `TabWebViewManager.BrowserEvents`
    (WebView báo url/title/progress/page-finished/render-gone) và các `StateFlow`
    hạt nhân (`canGoBack`, `progress`, `loadError`, `tabs`…) vì `BrowserScreen` /
    `TabsScreen` / `AddressBar` vẫn đọc trực tiếp. Không re-point để không gãy build.
  - `TabWebViewManager.kt` (~196): quản lý vòng đời WebView (platform, không thể
    sang Rust).
  - `DownloadUtil.kt` / `DownloadCoordinator.kt` (~100): tải file nền (platform).
  - `CrashReporter.kt` (~53), `MainActivity.kt` (~46), `AERONApplication.kt` (~54),
    `DeepLinkHandler.kt` (~8): glue hệ thống Android.
  - `data/session/{SessionDataStore,SessionMigration}.kt` (~53): restore session từ
    SharedPreferences + migrate DataStore pb v0.5.3 (platform/prefs).
  - `model/Tab.kt`, `data/entity/*` (~38): model ánh xạ sang `TabState` / row Rust.

> ⚠️ **Chỉ kiểm thử qua CI + Rust test, CHƯA chạy trên máy thật** (chặn quảng cáo,
> số đếm theo trang, cài đè giữ cài đặt/phiên). Cần xác nhận thủ công trước khi coi
> hoàn tất.

## [0.5.5] — Migration chống mất dữ liệu (Phần A)

Nâng cấp an toàn từ v0.5.3 → v0.5.5 **không mất dữ liệu** người dùng: di chuyển
cài đặt và phiên (tab) cũ sang lớp lưu trữ Rust mới. Đây là **Phần A** của PR #16;
**Phần B** (chuyển thêm logic sang Rust) đã dời sang v0.5.6 (không làm trong bản này).

### Migration cài đặt (settings)
- Thêm `migrate_settings_from_v0_5_3(old_pb_path)` bên Rust (`core/src/storage.rs`,
  UDL `Storage`): đọc protobuf `aeron_settings.preferences_pb` của Jetpack DataStore
  v0.5.3, chép đúng các key `SettingsDataStore` cũ vào bảng `settings` của Rust +
  danh sách trắng chặn quảng cáo, rồi ghi cờ `migrated_v1`. **Idempotent**: file cũ
  thiếu/hỏng → dùng mặc định và vẫn ghi cờ. **Không bao giờ panic**.
- Kotlin gọi từ `AERONApplication.onCreate` (trong `GlobalScope.launch(Dispatchers.IO)`)
  qua `StorageManager` → `storage.migrateSettingsFromV053(...)`.

### Migration phiên (session)
- Thêm `data/session/SessionMigration.kt`: một lần duy nhất chép blob phiên DataStore
  cũ sang file phiên mới mà Rust `BrowserSession.restore()` đọc. Chạy đồng bộ trước
  khi `BrowserViewModel` khôi phục tab (để không mất phiên khi mở lại app).

### Build / Gradle
- Bump version `0.5.5` (versionCode 11).
- Thêm lại `datastore-preferences` vào `app/build.gradle.kts` (chỉ để đọc blob cũ
  trong `SessionMigration`, không còn là lớp lưu trữ chính).

> ⚠️ **Chỉ kiểm thử bằng mẫu tự tạo, CHƯA thử trên máy thật**: cả migration cài đặt
> (protobuf v0.5.3 tự tạo) và migration phiên (blob DataStore tự tạo) mới chỉ chạy
> qua test Rust + build CI với dữ liệu giả lập. Cần người dùng cài APK v0.5.5 lên
> thiết bị từng chạy v0.5.3 để xác nhận cài đặt/phiên/dấu trang còn nguyên trước khi
> coi migration hoàn tất.

## [0.5.4] — Lưu trữ sang Rust (giai đoạn 3)

Chuyển toàn bộ lưu trữ (lịch sử, dấu trang + thư mục, cài đặt, danh sách trắng
chặn quảng cáo) sang Rust (`core/src/storage.rs`, SQLite bundled qua `rusqlite`)
và xoá hoàn toàn lớp dữ liệu Android (Room + KSP/kapt, DataStore, Gson). Kotlin
chỉ còn 4 ViewModel mỏng gọi FFI. Cùng hành vi người dùng với v0.5.3; dữ liệu
cũ (file `aeron.db` của Room) được giữ nguyên, không bao giờ xoá.

### Rust (`core/`)
- Module `storage`: struct `Storage` (interface UniFFI), bọc `Connection` trong
  `Arc<Mutex<>>` để an toàn luồng qua FFI. Giữ nguyên schema Room:
  `history(id,url,title,visit_time)` ORDER BY `visit_time` DESC,
  `bookmarks(url PK,title,created_time)` ORDER BY `created_time` DESC.
- Mở lại chính file `aeron.db` cũ của Room → migration tại chỗ, không mất dữ liệu.
- An toàn tuyệt đối với DB hỏng: sao lưu `aeron.db.bak` khi DB hợp lệ; nếu DB
  chính thiếu/hỏng thì khôi phục từ `.bak`; nếu vẫn hỏng thì tạo DB mới; cuối
  cùng là DB in-memory — **không bao giờ crash** vì dữ liệu hỏng.
- API UDL: `add_visit`, `recent_history`, `search_history`, `delete_history`,
  `clear_history(older_than_ms)`, `add_bookmark`/`remove_bookmark`/`is_bookmarked`/
  `list_bookmarks`/`search_bookmarks`/`toggle_bookmark`, `get_setting`/`set_setting`,
  `add_to_whitelist`/`remove_from_whitelist`/`is_whitelisted`/`list_whitelist`,
  `export_json`/`import_json`. Thêm `rusqlite` (feature `bundled`) vào `Cargo.toml`.
- Test `core/tests/storage_test.rs`: migration DB Room cũ giữ dữ liệu, DB rỗng,
  DB hỏng khôi phục từ `.bak` (không panic), round-trip `export/import_json`.

### Kotlin (`app/`)
- Xoá `data/db/*` (Room: `AppDatabase`/`*Dao`/`@Entity`), `data/repository/*`
  (`HistoryRepository`/`BookmarkRepository`), `data/settings/SettingsDataStore`
  (DataStore). Chỉ giữ `data/entity/*` (data class thuần) và
  `data/session/SessionDataStore` (chỉ là file IO, JSON do Rust sinh).
- Thêm `StorageManager` (object façade, build `Storage` một lần từ thư mục DB)
  và `AERONApplication` giữ `storage` + `session`.
- 4 ViewModel mỏng: `HistoryViewModel`/`BookmarkViewModel`/`SettingsViewModel`/
  `AdblockViewModel` chỉ gọi FFI rồi đẩy vào `StateFlow`; không còn logic lưu trữ.
- `AdblockManager`/`BrowserViewModel` dùng `Storage` thay DataStore; danh sách
  trắng chặn quảng cáo bây giờ được lưu bền (từng chỉ nằm trong RAM).

### Build / Gradle
- Xoá `kapt`, `room-runtime`/`room-ktx`/`room-compiler`, `datastore-preferences`,
  `gson` khỏi `app/build.gradle.kts`.
- Bump version `0.5.4` (versionCode 10).

> ⚠️ **Chưa test trên thiết bị thật**: migration DB Room cũ, recovery `.bak`,
> export/import JSON, và dấu trang/thiết lập bền vững chỉ được xác nhận qua
> test Rust + build CI. Cần bàn tay người dùng cài APK v0.5.4 lên thiết bị đã
> có dữ liệu v0.5.3 để xác nhận lịch sử/dấu trang còn nguyên.

## [0.5.3] — Dọn kỹ thuật (RwLock engine, không deadlock, UI không nhấp nháy)

Dọn dẹp lõi trước giai đoạn 3: làm cho engine chặn quảng cáo an toàn luồng và
không bao giờ treo (deadlock) khi nhiều luồng gọi đồng thời, đồng thời sửa UI
chớp tab rỗng khi khôi phục phiên. Không đổi hành vi người dùng so với v0.5.2.

### Rust (`core/`)
- `AdblockEngine`: thay `Mutex` bằng `RwLock` cho engine (nhiều request song song
  chỉ cần khóa đọc) và cho danh sách trắng; xử lý khóa bị nhiễm độc (poison) bằng
  `into_inner()` thay vì `unwrap()` — không bao giờ panic xuyên FFI. Bỏ mọi
  `.lock().unwrap()` trong `check_network` / whitelist.
- Test `core/tests/adblock_test.rs::concurrent_check_network_no_deadlock`: 8 luồng
  gọi `check_network` + whitelist cùng lúc, có watchdog timeout 15s — fail ngay nếu
  deadlock thay vì treo CI.
- Test `core/tests/session_test.rs::concurrent_session_mixed_no_deadlock`: 8 luồng
  trộn lẫn tab/back/save/restore, watchdog 10s.

### Kotlin (`app/`)
- `BrowserViewModel.syncTabs()`: cập nhật theo khác biệt theo `id` (xóa tab biến
  mất, cập nhật tại chỗ, thêm mới) — không `clear()` rồi thêm lại toàn bộ (nguyên
  nhân gây chớp tab rỗng).
- `BrowserViewModel.init`: khôi phục phiên trên luồng IO, chỉ hiện UI sau khi xong
  (`isReady`), không hiện tab mặc định rồi thay thế.
- `AERONApp`: màn chờ ngắn (spinner) trong khi `!isReady`, tránh tab trống nhấp nháy.

### Build
- Bump version `0.5.3` (versionCode 9).

## [0.5.2] — Tab/phiên/điều hướng sang Rust (giai đoạn 2)

Chuyển mô hình Tab, phiên, điều hướng Back và lưu/khôi phục phiên sang Rust
(`core/src/session.rs`); Kotlin chỉ còn lớp cầu nối mỏng. Không đổi hành vi người
dùng so với v0.5.1; cùng một đầu ra cho mọi thao tác tab/back đã test.

### Rust (`core/`)
- Thêm module `session`: `TabState`, `BackAction`, `BrowserSession` (interface UniFFI).
  - Tab: tạo/đóng/chọn (đóng tab cuối luôn giữ 1 tab; đóng tab đang chọn → chọn hàng
    xóm), `navigate` (chuẩn hóa qua `url::normalize`), `go_home`.
  - Back: `decide_back_action` (thu nhỏ thanh địa chỉ → GoBack trên trang → GoHome →
    Minimise), `set_can_go_back` + `can_go_back_active` (= `canGoBack && !onHome`).
  - Địa chỉ: `set_address_expanded`/`set_address_text` + query tương ứng.
  - Phiên: `save`/`restore` bằng `serde_json`, định dạng **giống Gson cũ**
    (`{"selected_tab_id","tabs":[{"id","url","title"}]}`), bỏ tab ẩn danh, chịu lỗi dữ
    liệu hỏng (trả false, giữ mặc định).
- Test `core/tests/session_test.rs`: Back 100 lần, đóng tab cuối, đóng tab chọn → hàng
  xóm, khôi phục hỏng, mở 50 tab, round-trip phiên (bỏ ẩn danh), 4 nhánh Back.
- Thêm `serde`/`serde_json` vào `core/Cargo.toml`.

### Kotlin (`app/`)
- Xoá `util/NavigationPolicy.kt` + 2 test Kotlin (`NavigationPolicyTest`,
  `SessionSerializerTest`) — logic đã sang Rust.
- `BrowserViewModel` chỉ chuyển Action + giữ UiState: mọi quyết định tab/phiên/back gọi
  `BrowserSession` (Rust); effect WebView (load/goBack/pause/resume/destroy) do Kotlin
  thực thi. Khôi phục phiên khi mở app (best-effort, tolerant).
- `SessionDataStore` chỉ còn IO DataStore (JSON do Rust sinh); xoá `SessionSerializer` (Gson).

### Đo lường & CI
- Thêm `scripts/loc.sh` đo 5 nhóm LOC (loại mã sinh tự động), chạy trong
  `android-test.yml` (job `loc`): in log + bình luận PR, cảnh báo nếu "Kotlin logic"
  tăng so với `origin/main`. Số liệu từng giai đoạn ghi vào `TODO.md`.
- `clippy -D warnings` vẫn bắt lỗi thật ở logic ta.

### Build
- Bump version `0.5.2` (versionCode 8).

## [0.5.1] — Chuyển URL/utils sang Rust (giai đoạn 1)

Chuyển toàn bộ logic URL và tiện ích thuần sang Rust (`core/src/url.rs`), Kotlin
chỉ còn gọi FFI. Không đổi hành vi người dùng so với v0.5.0; cùng một kết quả
cho mọi đầu vào đã test (tên miền, IPv4, scheme, tiếng Việt, cổng, IPv6...).

### Rust (`core/`)
- Thêm module `url`: `looks_like_url`, `normalize`, `host_of`, `pretty_host`,
  `search_engines` (8 engines), `search_url`, `strip_tracking_params`
  (`utm_*`/`fbclid`/`gclid`), `is_https`. Định nghĩa qua `aeron_core.udl` và lộ
  ra thành hàm tự do namespace `aeron_core` (gọi đồng bộ, không panic xuyên FFI).
- `strip_tracking_params` / `is_https` là tiện ích mới (Kotlin chưa có) dùng cho
  các giai đoạn sau (lưu/chi sẻ, huy hiệu https).
- Test `core/tests/url_test.rs` port `UrlUtilsTest` + ca khó (Tiếng Việt, IDN,
  IPv6, cổng, không scheme, khoảng trắng, tracking params, https).

### Kotlin (`app/`)
- Xoá `util/UrlUtils.kt` và `model/SearchEngine.kt`; mọi caller gọi hàm Rust
  (`normalize`, `hostOf`, `prettyHost`, `searchEngines`).
- `BrowserViewModel.navigate` chuẩn hóa input qua `normalize(input, engineId)`.
- `SettingsScreen` lấy danh sách engine + tên từ `searchEngines()`.
- Xoá `UrlUtilsTest.kt` (đã port sang Rust).

### CI
- Thêm `Swatinem/rust-cache` cho các job build Rust.
- `cargo fmt --check` + `cargo clippy --all-targets -- -D warnings` trong job
  Rust & Unit Tests (lint UniFFI-generated code bị suppress crate-wide trong
  `core/src/lib.rs`).

### Build
- Bump version `0.5.1` (versionCode 7).

## [0.5.0] — Chuẩn bị chuyển logic sang Rust (giai đoạn 0)

Bản chuẩn bị cho lộ trình đưa toàn bộ logic sang Rust, giữ Kotlin chỉ là lớp nền
tảng mỏng. Không đổi hành vi người dùng; cùng một APK v0.4.1 về tính năng.

### Kiến trúc & đo lường
- Thêm `docs/ARCHITECTURE.md`: mô hình trạng thái một chiều `AeronCore.dispatch(Action) -> Update`
  (`UiState` + `Vec<Effect>`), nguyên tắc UniFFI (gọi đồng bộ đường nóng, `RwLock`
  cho engine, không `unwrap` xuyên FFI), ràng buộc crate (rustls, rusqlite bundled,
  serde), và danh sách việc Kotlin được phép giữ (xem giai đoạn 6).
- Đo LOC Kotlin hiện tại: **3605 LOC** (+214 test), phân tách UI 1966 / Logic 1080 /
  Nền tảng 559. Cơ sở để giai đoạn 6 đưa Logic+Nền tảng về ≤ 800 LOC.
- Khảo cấu trúc Room DB (`aeron.db`, bảng `history`/`bookmarks`,
  `fallbackToDestructiveMigration`) để giai đoạn 3 migration an toàn, không mất dữ liệu.
- `TODO.md` cập nhật kế hoạch 8 giai đoạn (0–7) chuyển logic sang Rust.

### Build
- Bump version `0.5.0` (versionCode 6).

## [0.4.1] — Sửa lỗi (màn hình đen, thanh địa chỉ, back, tải xuống, báo lỗi)

Bản sửa lỗi tập trung, phát hành APK mới (versionCode 5).

### Sửa lỗi (P0)
- **Màn hình đen khi bấm Back**: thêm helper `performSafePop()` chỉ pop khi
  `previousBackStackEntry != null` — không bao giờ pop màn hình Browser. Mọi
  `navigate` dùng `launchSingleTop=true` để không tạo nhiều bản sao. Thêm unit
  test bấm Back 10 lần trên mọi màn hình không crash/không đen.

### Thanh địa chỉ
- Viết lại `AddressBar`: một nguồn `expanded` duy nhất; chỉ tạo `BasicTextField`
  khi mở rộng, auto-focus đúng 1 lần, không ghi đè text đã gõ, chỉ navigate khi
  bấm Go. Giữ nút thu nhỏ / xoá / sao chép. Cao 48dp. Telex Tiếng Việt không mất ký tự.
- Không double-count padding bàn phím (giữ `adjustResize`, không thêm `imePadding`).

### Trình duyệt
- Thứ tự Back: thu nhỏ thanh địa chỉ → nếu ở web & WebView `canGoBack` thì `goBack`
  → nếu ở web thì về Home → nếu ở Home thì `moveTaskToBack`.
- Cờ `onHome` riêng cho mỗi tab; `canGoBack` = false khi đang ở Home.
- Cập nhật URL/thanh địa chỉ khi URL đổi không reload (`doUpdateVisitedHistory`).
- Adblock không chặn main-frame; `shouldOverrideUrlLoading` xử lý tel:/mailto:/sms:/
  intent:/market: qua Intent, scheme lạ bỏ qua thầm.
- `ERR_ABORTED`/user-cancel không hiện overlay lỗi.
- WebView `onPause/onResume` theo lifecycle Activity và khi tab không hiển thị.

### Tải xuống & báo lỗi
- Tên file từ Content-Disposition + MIME (`URLUtil.guessFileName`).
- API < 29 xin `WRITE_EXTERNAL_STORAGE`; API ≥ 29 dùng scoped storage. Xin
  `POST_NOTIFICATIONS` trên API 33+.
- `UncaughtExceptionHandler` ghi log vào `filesDir`; lần sau mở hiện dialog
  "app stopped unexpectedly" có Copy + Share. Mục "Báo cáo lỗi" trong Cài đặt.

### Build & phát hành
- Keystore debug cố định `app/debug.keystore` (commit) + `signingConfigs.debug`
  → cài đè APK không mất dữ liệu (lần đầu đổi key nên phải gỡ bản cũ 1 lần).
- Thêm Gradle wrapper đầy đủ (`gradlew`, `gradlew.bat`, `gradle-wrapper.jar`).
- `release.yml` dùng chung bước build qua `build-and-test.yml` (không lặp
  `android-build.yml`); báo lỗi rõ nếu release cùng versionName đã tồn tại từ
  commit khác (yêu cầu bump version).
- Cập nhật README, CHANGELOG, TODO.

## [0.2.0] — đang phát triển (4-wave upgrade)

Bản 0.2.0 là một đợt nâng cấp lớn, chia làm 4 giai đoạn (wave), mỗi giai đoạn một
PR riêng. Không push trực tiếp lên `main`.

### Wave 1 — Logo & nền tảng UI (đã implement)
- **Logo chính thức**: dùng logo do người dùng cung cấp đúng nguyên gốc
  (`branding/logo.png`), không vẽ lại / sửa đổi.
- **Adaptive icon**: foreground (mark trong vùng an toàn), background `#0A0A0A`,
  monochrome (ảnh silhouette trắng) cho mọi mật độ (mdpi → xxxhdpi).
- **Splash screen**: thêm `androidx.core:core-splashscreen`, hiển thị logo khi
  khởi động rồi chuyển mượt sang `Theme.AERON`.
- **Logo xuất hiện trên**: Home screen, About screen, và README.
- **Bảng màu chung**: trích xuất từ logo (đen / trắng / xám) + accent teal làm
  điểm nhấn chức năng; token corner-radius & spacing chung (`ui/theme/Tokens.kt`).
- **3 giao diện**: Light, Dark (gần đen), và AMOLED (đen tuyền). Thêm mode
  `AMOLED` vào cài đặt (`SYSTEM | LIGHT | DARK | AMOLED`).
- Bump version lên `0.2.0` (versionCode 2).

### Wave 2 — Thiết kế lại UI (chưa làm)
- Thanh địa chỉ ~52dp, gợi ý 1 dòng, hiển thị domain khi rảnh / URL đầy đủ khi focus.
- Badge shield chặn quảng cáo mỗi trang (tap để tắt chặn trang đó).
- Bottom bar ẩn khi cuộn xuống / hiện khi cuộn lên.
- Lưới tab 2 cột, thumbnail + favicon + tiêu đề, swipe-to-close + undo.
- Bottom-sheet menu có icon; Home với shortcut favicon thật (thêm/sửa/xóa), recents,
  thống kê chặn; gợi ý địa chỉ từ lịch sử/dấu trang; animation mượt.
- Toàn bộ chuỗi UI vào `strings.xml` (vi + en).

### Wave 3 — Tính năng (chưa làm)
- Tìm trong trang, máy tính, chia sẻ trang, pull-to-reload.
- Fullscreen video, upload file, long-press link/image (tab mới / copy / download).
- Chặn popup, quyền website (camera/mic/vị trí) thay vì từ chối toàn bộ.
- Khôi phục tab khi mở lại; tab ẩn danh cách ly dữ liệu thật, ẩn nếu WebView không hỗ trợ.

### Wave 4 — Chặn quảng cáo (chưa làm)
- Tải + tự cập nhật EasyList, EasyPrivacy, ABPVN.
- Lọc cosmetic qua `adblock-rust`; cache engine để mở app nhanh.

## [0.1.0] — MVP
- Trình duyệt Android: WebView, thanh địa chỉ, quản lý tab, lịch sử, dấu trang.
- Lõi chặn quảng cáo Rust (`adblock-rust`) qua UniFFI.
- Cài đặt giao diện Hệ thống/Sáng/Tối (AMOLED), chọn công cụ tìm kiếm.
- Tải xuống qua DownloadManager; giao diện Material 3.
