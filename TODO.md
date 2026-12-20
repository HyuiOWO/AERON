# TODO.md — Tiến độ AERON Browser

Cập nhật sau mỗi phiên làm việc để AI phiên sau tiếp tục mà không phân tích lại.

> **Kế hoạch HIỆN TẠI: chuyển logic sang Rust (8 giai đoạn 0–7).** Mỗi giai đoạn =
> 1 nhánh (từ `main` mới nhất) → 1 PR → tăng version (0.5.0, 0.5.1...) → tự merge
> khi CI xanh → kiểm tra Release có APK. Sau mỗi giai đoạn app phải chạy y như trước,
> không mất dữ liệu người dùng. Không giai đoạn nào làm hỏng giai đoạn trước.
>
> **Quyết định nhánh (ghi chú):** phiên Arena này được gắn với nhánh
> `arena/fc45094f-aeron`; nền tảng yêu cầu làm việc trên đúng nhánh này (không tạo
> nhánh mới, không push nhánh khác). Do đó mỗi "giai đoạn" là một PR từ
> `arena/fc45094f-aeron` → `main` (không phải nhánh riêng). Mỗi PR vẫn là một thay
> đổi riêng biệt, bump version và tự merge khi xanh.

## Phiên bản hiện tại: v0.5.3 (đang phát triển — dọn kỹ thuật)

- Tag mới nhất `v0.5.2`, versionCode 8 (Stage 2, đã phát hành). Stage 2.5 → `0.5.3`,
  versionCode 9 (chưa phát hành).
- **Stage 0 (v0.5.0)**: docs/arch + đo LOC + khảo Room DB. Đã phát hành.
- **Stage 1 (v0.5.1)**: chuyển URL/utils sang Rust (xem CHANGELOG). Đã phát hành.
- **Stage 2 (v0.5.2)**: Tab/phiên/điều hướng sang Rust — ĐÃ PHÁT HÀNH (PR #13).
- **Stage 2.5 (v0.5.3)**: Dọn kỹ thuật (RwLock engine, test đa luồng có timeout,
  `syncTabs` diff theo id, khôi phục phiên không nhấp nháy) — ĐANG LÀM (xem dưới).
- Mỗi stage = 1 PR từ `arena/fc45094f-aeron` → `main`, tự merge khi CI xanh,
  kiểm tra Release có APK. Sau mỗi stage app phải chạy y như trước.

## ĐO LOC HIỆN TẠI (cơ sở cho giai đoạn 6) — đo ngày 2026-12-18, cập nhật sau Stage 1

Tổng Kotlin `app/src/main`: **~3508 LOC** (+ 214 LOC test, tính riêng). Phân tách theo lớp:

| Lớp | LOC | Ghi chú |
|-----|-----|---------|
| Compose UI (`ui/`: theme, components, screens, AERONApp, NavUtils, Screen, CrashReportDialog) | **1966** | Mục tiêu: giữ nguyên (chỉ vẽ) |
| Logic (model, data, viewmodel, browser/AdblockManager, util) | **~983** | Mục tiêu: chuyển hết sang Rust — giảm ~97 LOC do xóa `UrlUtils` + `SearchEngine` (Stage 1) |
| Nền tảng (MainActivity, AERONApplication, DeepLinkHandler, TabWebViewManager, DownloadUtil, DownloadCoordinator, CrashReporter) | **559** | Mục tiêu: giữ (chỉ thao tác OS/WebView) |

**Mục tiêu giai đoạn 6:** Kotlin không thuộc giao diện (logic + nền tảng) **≤ 800 LOC**.
Hiện tại Logic+Nền tảng = 1639 LOC → cần giảm ~840 LOC (bằng cách chuyển Logic sang Rust).

Chi tiết từng tệp: xem `docs/ARCHITECTURE.md` và script đo `python3 /tmp/cat.py` (chạy
tại gốc repo). Phân loại mang tính ước lượng; giai đoạn 6 sẽ đo lại chính xác.

## ĐO LOC THEO GIAI ĐOẠN (bằng `scripts/loc.sh`)

Số liệu đo bởi `bash scripts/loc.sh` (không tính dòng trắng và dòng chỉ có `//`,
loại mã sinh tự động: `app/src/main/kotlin/uniffi/**` và `core/target`). Ghi nhận mỗi
giai đoạn để theo dõi ngân sách **"Kotlin logic + nền tảng ≤ 800"** cuối giai đoạn 6.
CI cảnh báo (`::warning::`) khi một PR làm tăng nhóm "Kotlin logic" so với `origin/main`.

| Giai đoạn | Rust src | Rust test | Kotlin UI | Kotlin logic | Kotlin platform | logic+platform |
|-----------|---------:|----------:|----------:|-------------:|----------------:|---------------:|
| Cơ sở (trước S2, script cũ*) | 512 | 203 | 1966 | ~983 | 559 | ~1542 |
| **S2 (v0.5.2)** | 613 | 354 | 1815 | 755 | 429 | 1184 |
| S3 (v0.5.4) | | | | | | |
| S4 (v0.5.5) | | | | | | |
| S5 (v0.5.6) | | | | | | |
| S6 (v0.5.6) | | | | | | |

\* Hàng "Cơ sở" là ước lượng theo script cũ (`python3 /tmp/cat.py`, đếm toàn bộ dòng);
từ S2 trở đi dùng `scripts/loc.sh` (chỉ đếm dòng mã) nên thấp hơn nhưng nhất quán với
nhau. Mục tiêu S6: **logic + platform ≤ 800** (logic phải giảm từ 755 xuống ≤ 371,
vì platform giữ ~429).

## CẤU TRÚC ROOM DB HIỆN TẠI (dùng cho giai đoạn 3)

- File: `aeron.db` (Room, `version = 1`, `exportSchema = false`).
- `AppDatabase.fallbackToDestructiveMigration()` — **nguy hiểm**: đổi version sẽ DROP
  bảng. Giai đoạn 3 phải đọc trực tiếp `aeron.db` (SQLite) và chép sang lược đồ mới
  (rusqlite) **trước** khi gỡ Room; giữ bản sao lưu tệp cũ vài phiên bản rồi mới xóa.
- Bảng `history`: `id` (INTEGER PK autoincrement), `url` TEXT, `title` TEXT,
  `visit_time` INTEGER. Sắp xếp `ORDER BY visit_time DESC`.
- Bảng `bookmarks`: `url` TEXT PK, `title` TEXT, `created_time` INTEGER. Sắp xếp
  `ORDER BY created_time DESC`.
- DAO: `HistoryDao` (insert, observeAll Flow, search, deleteById, clear),
  `BookmarkDao` (upsert REPLACE, observeAll Flow, search, findByUrl, deleteByUrl).
- Cài đặt: `SettingsDataStore` (DataStore Preferences) — giai đoạn 3 chuyển sang Rust.
- Phiên: `SessionDataStore` (DataStore + Gson, serde_json ở giai đoạn 2).

## KẾ HOẠCH 8 GIAI ĐOẠN (Rust làm lõi)

### GIAI ĐOẠN 0 — CHUẨN BỊ ✅ (PR v0.5.0)
- [x] Đo LOC Kotlin (UI 1966 / Logic 1080 / Nền tảng 559 = 3605, +214 test).
- [x] Viết `docs/ARCHITECTURE.md` (mô hình Action/UiState/Effect + danh sách Kotlin giữ lại).
- [x] Khảo cấu trúc Room DB (`aeron.db`, bảng `history`/`bookmarks`) cho giai đoạn 3.
- [x] Cập nhật CHANGELOG/TODO/README.
- [x] Bump version 0.5.0 (versionCode 6).
- [ ] Chưa thử trên máy thật: (giai đoạn này chỉ docs + version, không đổi hành vi).

### GIAI ĐOẠN 1 — URL VÀ TIỆN ÍCH THUẦN (v0.5.1) ✅ (PR v0.5.1)
- [x] Rust: `UrlUtils` (chuẩn hóa/tìm kiếm, host hiển thị, danh sách search engine,
      xóa tham số theo dõi `utm_*`/`fbclid`/`gclid`, nhận dạng https) — module `core/src/url.rs`.
- [x] Chuyển test `UrlUtilsTest` sang Rust (`core/tests/url_test.rs`) + ca khó (Tiếng
      Việt, IDN, IPv6, cổng, không scheme, khoảng trắng, tracking params, https).
- [x] Kotlin gọi hàm Rust (`normalize`, `hostOf`, `prettyHost`, `searchEngines`); xóa
      `util/UrlUtils.kt`, `model/SearchEngine.kt`, `UrlUtilsTest.kt`.
- [x] CI: `Swatinem/rust-cache` + `cargo fmt --check` + `cargo clippy -D warnings`.
- [ ] Chưa thử trên máy thật: stage này chỉ chuyển logic thuần (nhất quán đầu vào/đầu ra
      với test Rust), không đổi hành vi người dùng.

### GIAI ĐOẠN 2 — TAB, PHIÊN, ĐIỀU HƯỚNG (v0.5.2) — ĐÃ CODE, CHỜ CI XANH + MERGE + RELEASE
- [x] **LOC infra (làm trước khi code, theo yêu cầu):** `scripts/loc.sh` đo 5 nhóm
      (Rust src / Rust test / Kotlin UI / Kotlin logic / Kotlin platform), loại mã
      sinh tự động; chạy trong CI (`android-test.yml` job `loc`), in log + bình luận
      PR, phát `::warning::` khi "Kotlin logic" tăng so với `origin/main`.
- [x] Rust `core/src/session.rs` + UDL: `TabState`, `BackAction`, `BrowserSession`
      (tạo/đóng/chọn tab, `navigate`, `go_home`, cờ `can_go_back`, `set_page_url`/
      `set_title`, trạng thái thanh địa chỉ, `decide_back_action`, `save`/`restore`
      bằng `serde_json` — định dạng giống Gson cũ, bỏ tab ẩn danh, chịu lỗi dữ liệu
      hỏng).
- [x] Kotlin: xoá `util/NavigationPolicy.kt` + 2 test Kotlin (`NavigationPolicyTest`,
      `SessionSerializerTest`); `BrowserViewModel` chỉ chuyển Action + giữ UiState
      (gọi `BrowserSession`), thực thi Effect WebView (load/goBack/pause/resume/destroy);
      `SessionDataStore` chỉ còn IO DataStore (JSON do Rust sinh), xoá `SessionSerializer`
      (Gson). Giữ định dạng phiên cũ.
- [x] Test Rust `core/tests/session_test.rs`: Back 100 lần, đóng tab cuối, đóng tab được
      chọn → chọn hàng xóm, khôi phục phiên hỏng (trả false, giữ mặc định), mở 50 tab,
      round-trip phiên (bỏ ẩn danh), 4 nhánh Back.
- [x] CI: `clippy -D warnings` (bắt lỗi thật ở logic ta); cache cargo ổn định; job `loc`
      cảnh báo nếu "Kotlin logic" tăng.
- [x] Bump version `0.5.2` (versionCode 8).
- [ ] **Chưa thử trên máy thật** (danh sách thử thủ công ở cuối TODO): mở trang, gõ
      tiếng Việt, Back liên tục, đóng app mở lại giữ tab, tải tệp, chặn quảng cáo, đổi
      giao diện. CI chỉ build + unit test, KHÔNG chạy app trên thiết bị.

### GIAI ĐOẠN 2.5 — DỌN KỸ THUẬT (v0.5.3)
- [x] core/src/lib.rs: bỏ mọi `.lock().unwrap()`; RwLock cho engine + whitelist, xử lý
      poison (không panic xuyên FFI).
- [x] Test đa luồng: 8 luồng `check_network` + whitelist (watchdog 15s); 8 luồng trộn
      tab/back/save/restore `BrowserSession` (watchdog 10s). Mọi test đồng thời có timeout.
- [x] `BrowserViewModel.syncTabs()` cập nhật diff theo id (không clear+re-add); khôi phục
      phiên chờ xong mới hiện UI (màn chờ ngắn), không chớp rỗng.
- [x] `release.yml`: báo lỗi rõ nếu Release của `versionName` đã có từ commit khác (đã có sẵn).
- [x] Xác nhận Release v0.5.2 có APK (`app-debug.apk` ~23MB).
- [x] Bump version `0.5.3` (versionCode 9).
- [ ] Chưa thử trên máy thật: syncTabs diff, màn chờ khôi phục, hành vi chặn quảng cáo đa luồng.

### GIAI ĐOẠN 3 — LƯU TRỮ (v0.5.4)
- [ ] Rust (`rusqlite`): lịch sử, dấu trang (có thư mục), cài đặt, whitelist quảng cáo.
- [ ] Migration một lần từ Room (`aeron.db`): đọc DB cũ → chép sang lược đồ mới; giữ
      backup tệp cũ vài phiên bản. Gỡ Room/KSP/DataStore nếu thừa.
- [ ] Xuất/nhập sao lưu JSON; nhập dấu trang HTML Chrome (parser có test mẫu thật);
      dọn lịch sử theo thời gian.
- [ ] Test migration: DB mẫu cũ, DB rỗng, DB hỏng.

### GIAI ĐOẠN 4 — CHẶN QUẢNG CÁO VÀ MẠNG (v0.5.5)
- [ ] Rust: quản lý danh sách lọc (EasyList/EasyPrivacy/ABPVN) tự cập nhật, kiểm tra
      hợp lệ, cache engine trên đĩa, đếm quảng cáo theo trang, đoán loại tài nguyên,
      cosmetic filtering (trả CSS để Kotlin tiêm).
- [ ] CỨNG: không bao giờ chặn main-frame. Chế độ chỉ-HTTPS. Báo bản mới từ Releases.
- [ ] Đo thời gian khớp 1 request → test hiệu năng. Engine dùng `RwLock` (đọc nhiều).

### GIAI ĐOẠN 5 — TẢI XUỐNG VÀ DỮ LIỆU PHỤ (v0.5.6)
- [ ] Rust: hàng đợi tải xuống, tên tệp (Content-Disposition + MIME), tiến trình, thử
      lại. Giữ `DownloadManager` nếu ổn định, đặt chính sách (tên/tệp/thư mục/nhắc)
      ở Rust và nêu lý do.

### GIAI ĐOẠN 6 — KOTLIN CHỈ CÒN LỚP NỀN TẢNG (v0.5.6, gộp với GĐ5)
- [ ] Chỉ giữ ở Kotlin: MainActivity, WebView host + clients (sự kiện→Action), xin
      quyền, chọn tệp, toàn màn hình, clipboard, chia sẻ, sinh trắc học, thông báo, QR,
      toàn bộ Compose (chỉ vẽ). Xem `docs/ARCHITECTURE.md` §6.
- [ ] Đo lại LOC Kotlin (logic+nền tảng ≤ 800). Không đạt → liệt kê tệp vượt và lý do.
- [ ] Viết `docs/RUST_PORT_REPORT.md` (kích thước APK trước/sau, thời gian khởi động,
      điểm hạn chế).

### GIAI ĐOẠN 7 — KHẢO SÁT UI RUST (chỉ docs, v0.5.7)
- [ ] Tài liệu so sánh Slint/egui/Dioxus cho UI Rust thuần trên Android (Telex/IME,
      WebView nhúng, kích thước APK). Không đổi giao diện.

## ĐÃ HOÀN THÀNH (lịch sử)
- [x] Rust core (`adblock-rust` + UniFFI 0.27.3) + tests; tích hợp app qua UniFFI.
- [x] App Kotlin + Compose + WebView: duyệt, back/forward/reload, tab, trang chủ, lỗi,
      lịch sử (Room), dấu trang, cài đặt, tải xuống.
- [x] GitHub Actions build/test (Rust + Android debug APK), release tự động.
- [x] Release v0.2.0 (giao diện Light/Dark/AMOLED, adaptive icon/splash/logo).
- [x] Release v0.3.0 (Speedometer layout, thanh địa chỉ BasicTextField 48dp, logo mới).
- [x] Release v0.4.0 (logo launcher đúng nguyên gốc).
- [x] Release v0.4.1 (Groups A–E sửa lỗi).
- [x] **Release v0.5.0** (giai đoạn 0: đo LOC, `docs/ARCHITECTURE.md`, khảo Room DB).

## LỖI / HẠN CHẾ HIỆN CÓ
- WebView không cung cấp loại tài nguyên & URL nguồn đáng tin cho tài nguyên phụ →
  chặn dựa trên domain nguồn trang, không hoàn hảo (xem AGENTS.md).
- Service Worker / một số preload requests không qua `shouldInterceptRequest`.
- Danh sách lọc mặc định chỉ là tập con nhỏ (sẽ đủ ở giai đoạn 4).

## CÔNG VIỆC TIẾP THEO
1. Sau giai đoạn 0 (v0.5.0) xanh → tự merge → Release v0.5.0 có APK.
2. Kiểm thử thực tế trên máy thật các mục "Chưa kiểm thử" của v0.4.1 (chưa làm).
3. Bắt đầu giai đoạn 1 (URL/tiện ích sang Rust).
