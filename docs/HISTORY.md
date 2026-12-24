# HISTORY.md — Lịch sử tiến độ chi tiết (đã lưu trữ)

> File này là toàn bộ nội dung cũ của `TODO.md` tính đến v0.6.3, được dời sang
> đây khi `TODO.md` được viết lại gọn ở v0.7.0 (chỉ còn Hiện tại / Đã xong /
> Tiếp theo). Lịch sử phát hành theo bản nằm ở [`../CHANGELOG.md`](../CHANGELOG.md).

---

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

## Phiên bản hiện tại: v0.6.1 (Ảnh tab đúng tỉ lệ + thanh địa chỉ gọn — chờ người dùng cài thử)

- **Quy trình mới (từ 0.6.0):** phát triển tính năng theo bản nhỏ, mỗi bản 1 PR +
  1 Release kèm APK, tự merge khi CI xanh thật (gồm emulator smoke), dừng chờ người
  dùng cài thử trên máy thật rồi mới sang bản kế. Mọi LOGIC ở Rust
  (`dispatch`/`UiState`/`Effect`); Kotlin chỉ vẽ + animation + gửi Action + thực thi
  Effect + gọi API Android. Không thêm Kotlin logic; `scripts/loc.sh` mỗi PR;
  logic+platform ≤ 800. Tên UniFFI: đơn giản, không chữ số.

- ⚠️ **v0.5.6 văng ngay khi mở app** (`getDatabasePath("")` trong
  `AERONApplication.onCreate`). Hotfix `0.5.7` (PR A #22, Phần 1+2) ĐÃ RELEASE;
  PR B `0.5.8` (Phần 3, PR #23 merge `f7f4ed1`) ĐÃ RELEASE — xem mục PR B bên dưới.
- Tag mới nhất `v0.5.8`, versionCode 14. (v0.5.6 crash khi mở — đã hotfix ở
  0.5.7; v0.5.7 + v0.5.8 đều ĐÃ RELEASE kèm APK.) PR1 (#17) + PR2 (#18) + PR3 (#19) đều đã merge.
  ⚠️ Chưa test trên máy thật ở mọi bản; từ 0.5.7 có thêm emulator smoke CI.
- **Stage 0 (v0.5.0)**: docs/arch + đo LOC + khảo Room DB. Đã phát hành.
- **Stage 1 (v0.5.1)**: chuyển URL/utils sang Rust (xem CHANGELOG). Đã phát hành.
- **Stage 2 (v0.5.2)**: Tab/phiên/điều hướng sang Rust — ĐÃ PHÁT HÀNH (PR #13).
- **Stage 2.5 (v0.5.3)**: Dọn kỹ thuật (RwLock engine, test đa luồng có timeout,
  `syncTabs` diff theo id, khôi phục phiên không nhấp nháy) — ĐÃ PHÁT HÀNH.
- **Stage 3 (v0.5.4)**: Lưu trữ sang Rust (history/bookmarks/settings/whitelist qua
  `rusqlite`, xoá Room + DataStore + Gson) — **ĐÃ HOÀN THÀNH** (PR #15, CI xanh).
- **Phần A (v0.5.5)**: Migration chống mất dữ liệu — **ĐÃ MERGE + RELEASE** (PR #16).
- **Phần B (v0.5.6)**: chuyển thêm logic sang Rust qua 3 PR (PR1 Adblock, PR2
  dispatch/UiState + Rust ghi lịch sử, PR3 mỏng hoá Kotlin + Rust core ≥ 1800).
  PR3 (nhánh `arena/fc45094f-aeron`): Rust core `src` 1452 → **1814** (≥ 1800 ✅);
  Kotlin logic+platform 1147 → **1021** (chưa tới ≤ 800 do glue Android — xem
  CHANGELOG [0.5.6] PR3). **ĐÃ MERGE (PR #19) + RELEASE v0.5.6** (CI xanh 4/4:
  Rust tests incl. fmt+clippy, Android compile, APK build, LOC guard).
- **PR B (v0.5.8, Phần 3) — ĐÃ HOÀN THÀNH (PR #23, CI xanh 6/6 incl. emulator
  smoke; Release v0.5.8 có `app-debug.apk`)**: `dispatch(Action)` nhận thêm
  PageStarted/UrlChanged/TitleChanged/ProgressChanged/PageFinished/LoadError/
  RenderGone/ClearLoadError + Stop/GoHome; `UiState` thêm progress/is_loading/
  load_error/can_go_forward/generation; PageFinished ghi lịch sử trong Rust.
  BrowserViewModel **214 → 100 dòng code**; 4 ViewModel gộp thành
  `StorageViewModel`; xoá model.Tab/2 entity/SessionDataStore/SessionMigration/
  `AERONApplication.session`/dead TabWebViewManager members/DataStore dep.
  Kotlin logic+platform **1128 → 772 (≤ 800 ĐẠT)** — phần còn lại là glue
  WebView/OS liệt kê trong CHANGELOG [0.5.8].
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
| **S3 (v0.5.4)** | 1041 | 551 | 1829 | 650 | 429 | 1079 |
| S4 (v0.5.5) | | | | | | |
| S5 (v0.5.6) | | | | | | |
| S6 (v0.5.6) | | | | | | |
| **PR B (v0.5.8)** | 2005 | 671 | 1822 | 292 | 480 | **772** |
| v0.6.0 (tab+anim) | 2551 | 671 | 2398 | 303 | 487 | **790** |

S3 đo thực tế (`bash scripts/loc.sh`) before = `origin/main` (v0.5.3), after = nhánh này:
- Rust core (src): **637 → 1041** (+404, do `storage.rs`).
- Rust tests: **429 → 551** (+122, do `storage_test.rs`).
- Kotlin UI: 1829 → 1829 (không đổi).
- **Kotlin logic: 783 → 650 (giảm 133 LOC).**
- Kotlin platform: 429 → 429 (không đổi).
- logic+platform: 1212 → 1079.

⚠️ **Giải thích drop < 150 LOC:** phần logic lưu trữ thực sự đã chuyển hết sang Rust
(`storage.rs` +404 LOC). Tuy nhiên bucket "Kotlin logic" (theo `loc.sh`) vẫn phải giữ: 4
ViewModel mỏng (gọi FFI + đẩy `StateFlow`), `data/entity/*.kt` (data class thuần), và
`data/session/SessionDataStore.kt` (chỉ là file IO). Đoạn xoá được là Room (AppDatabase/
*Dao/Entity), `HistoryRepository`/`BookmarkRepository`, `SettingsDataStore` (DataStore).
133 LOC là mức giảm thực tế của phần xoá; phần còn lại là "keo" FFI không thể bỏ mà không
vi phạm giới hạn "chỉ gọi FFI". Không thêm logic Kotlin mới.

\* Hàng "Cơ sở" là ước lượng theo script cũ (`python3 /tmp/cat.py`, đếm toàn bộ dòng);
từ S2 trở đi dùng `scripts/loc.sh` (chỉ đếm dòng mã) nên thấp hơn nhưng nhất quán với
nhau. Mục tiêu S6: **logic + platform ≤ 800** (logic phải giảm từ 755 xuống ≤ 371,
vì platform giữ ~429).

## CẤU TRÚC LƯU TRỮ HIỆN TẠI (đã chuyển sang Rust — giai đoạn 3)

- File: `aeron.db` (SQLite bundled qua `rusqlite`, mở lại chính file Room cũ của
  v0.5.3 — migration tại chỗ, KHÔNG xoá dữ liệu; sao lưu `aeron.db.bak` khi hợp lệ).
- Bảng `history`: `id` (INTEGER PK autoincrement), `url` TEXT, `title` TEXT,
  `visit_time` INTEGER — `ORDER BY visit_time DESC` (giữ nguyên schema Room).
- Bảng `bookmarks`: `url` TEXT PK, `title` TEXT, `created_time` INTEGER —
  `ORDER BY created_time DESC` (giữ nguyên schema Room).
- Bảng mới `settings` (`key` TEXT PK, `value` TEXT) và `adblock_whitelist`
  (`domain` TEXT PK) — cài đặt + danh sách trắng chặn quảng cáo (từng ở DataStore/RAM).
- API: `Storage` interface (UDL) trong `core/src/storage.rs`; Kotlin gọi qua
  `StorageManager` (object façade). Đã xoá Room + kapt + DataStore + Gson.
- Phiên (tab mở): `SessionDataStore` chỉ là file IO, JSON do Rust `BrowserSession`
  sinh (`serde_json`, định dạng giống Gson cũ).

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

### GIAI ĐOẠN 3 — LƯU TRỮ (v0.5.4) — ĐÃ CODE, CHỜ CI XANH + MERGE + RELEASE
- [x] Rust `core/src/storage.rs` + UDL `Storage`: `add_visit`, `recent_history`,
      `search_history`, `delete_history`, `clear_history(older_than_ms)`,
      `add_bookmark`/`remove_bookmark`/`is_bookmarked`/`list_bookmarks`/
      `search_bookmarks`/`toggle_bookmark`, `get_setting`/`set_setting`,
      `add_to_whitelist`/`remove_from_whitelist`/`is_whitelisted`/`list_whitelist`,
      `export_json`/`import_json`. Thêm `rusqlite` (feature `bundled`) vào `Cargo.toml`.
- [x] Migration an toàn tại chỗ: mở lại chính `aeron.db` của Room (giữ schema
      `history`/`bookmarks`), sao lưu `aeron.db.bak` khi hợp lệ; DB hỏng → khôi phục
      từ `.bak` → DB mới → in-memory; **không bao giờ crash**, không xoá dữ liệu.
- [x] Test `core/tests/storage_test.rs`: DB Room cũ giữ dữ liệu, DB rỗng, DB hỏng
      khôi phục `.bak` (không panic), round-trip `export/import_json`.
- [x] Kotlin: xoá `data/db/*` (Room), `data/repository/*`, `data/settings/SettingsDataStore`
      (DataStore); giữ `data/entity/*` (data class) + `data/session/SessionDataStore`
      (chỉ file IO). Thêm `StorageManager` (object façade) + `AERONApplication`.
- [x] 4 ViewModel mỏng (`History`/`Bookmark`/`Settings`/`Adblock`) chỉ gọi FFI →
      `StateFlow`; `AdblockManager`/`BrowserViewModel` dùng `Storage` thay DataStore.
- [x] Gradle: xoá `kapt`, `room-runtime`/`room-ktx`/`room-compiler`, `datastore-preferences`,
      `gson`.
- [x] Bump version `0.5.4` (versionCode 10).
- [ ] **Chưa thử trên máy thật**: migration DB Room cũ, recovery `.bak`, export/import
      JSON, dấu trang/thiết lập bền — chỉ xác nhận qua test Rust + build CI. Cần người
      dùng cài APK v0.5.4 lên thiết bị đã có dữ liệu v0.5.3 để xác nhận lịch sử/dấu
      trang còn nguyên.

### GIAI ĐOẠN 4 — CHẶN QUẢNG CÁO VÀ MẠNG (sau v0.5.5)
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

## KẾ HOẠCH 0.6.x — TÍNH NĂNG + ANIMATION (sau v0.5.8)

Nguyên tắc: LOGIC ở Rust (`dispatch`/`UiState`/`Effect`), Kotlin chỉ vẽ/animation/
gửi Action/thực thi Effect/gọi API Android. Mỗi bản = 1 PR + 1 Release (APK), tự
merge khi CI xanh thật (gồm emulator smoke), dừng để người dùng cài thử trên máy
thật. Báo cáo `loc.sh` trước/sau mỗi PR; logic+platform ≤ 800; mỗi tính năng có
test Rust; **Release theo phiên bản luôn là Latest** — `release.yml` dùng
`--latest` (không đưa lại `--prerelease`); sau mỗi phát hành kiểm tra bằng
`gh release list` (nhãn Latest + file APK), thiếu thì tự sửa bằng
`gh release edit <tag> --latest`. Không giữ code cũ song song; PR ghi danh sách thử thủ công + phần chưa
thử máy thật; không TEMP vào main.

### v0.6.2 — ĐỘ TRỄ TAB + CHẶN QUẢNG CÁO MẠNH + CACHE (3 PR, cùng bản phát hành)
- [x] PR1: PixelCopy nền + debounce 600 ms, bỏ chụp ở cú bấm Tab; Rust
  `tab_sections`; LruCache ảnh; R8 release APK + smoke cả hai APK.
- [x] PR2: đa danh sách lọc (Rust quản lý registry/preset/validate/merge),
  `guess_request_type`, cosmetic filtering (`cosmetic_css` + tiêm `<style>`),
  không bao giờ chặn khung chính, bảng khiên theo tên miền, WorkManager cập
  nhật hằng ngày, `docs/PERF.md`. Sửa lỗi URL tùy chỉnh không được dùng.
  LOC: logic+platform 795 → 792 (≤ 796).
- [x] HOTFIX crash chụp thumbnail sai luồng (sau PR2): debounce + snapshot
  WebView ở main, PixelCopy ở nền, try/catch mọi bước; StrictMode debug;
  instrumented test trong smoke. Chưa kiểm chứng trên máy thật.
- [x] PR3: cache engine đã biên dịch (serialize + version/hash tập danh
  sách, warm load ≤ 300 ms), chính sách cache WebView (`cache_mode_for`:
  online/offline+trang đã lưu/ẩn danh `LOAD_NO_CACHE` + xóa dữ liệu khi đóng
  tab), eviction thumbnail (~30 MB) + favicon theo miền (Rust quyết định),
  ETag/304 (từ PR2), chỉ mục gợi ý trong bộ nhớ (Rust, benchmark 10k ≤ 5 ms),
  Settings → Bộ nhớ đệm (dung lượng theo loại, xóa từng phần/toàn bộ —
  không đụng lịch sử/bookmark/cài đặt/cookie). versionName 0.6.2 /
  versionCode 18. LOC: logic+platform giữ ≤ 796 (xem báo cáo PR).
  Chưa kiểm chứng trên máy thật (máy bay chế độ offline, thời gian khởi
  động lại, ẩn danh không để lại cache trên đĩa).

### v0.6.1 — ẢNH TAB + THANH ĐỊA CHỈ GỌN (đã xong code, chờ CI/Release + cài thử máy thật)
- [x] Thumbnail 360x270 scale đồng nhất (cắt trên, WEBP), gate progress/trang
  trống, chụp khi mở lưới tab (`CapturePreview`), placeholder chữ cái đầu miền.
- [x] `new_tab` dedup tab trống cùng loại + `Effect::FocusAddressBar`;
  `CloseBlankTabs` (giữ ≥1 tab, undo qua restore stack).
- [x] Logo `logo_home`/`logo_home_light` theo `isSystemInDarkTheme()`, bỏ khung.
- [x] Omnibox 44dp: khiên + số chặn theo trang, `display_host` (Rust/UiState),
  gợi ý trang chủ, Dán + suggestions không dấu (Rust `Storage::suggestions`);
  thanh dưới 52dp, ẩn cả hai khi cuộn (`address_compact` + AnimatedVisibility).
- LOC: trước logic+platform 790 → sau 796 (≤800); Rust src tăng (display_host,
  suggestions, close-blank, dedup + test).

### v0.6.0 — TAB VÀ ANIMATION CỐT LÕI (đang làm)
- [x] Rust: nhóm tab, ghim, đóng nhiều tab, tab vừa đóng (khôi phục), sắp xếp,
      `MoveTab`, `PageScrolled` (compact thanh địa chỉ), thumbnail key + `CaptureThumbnail`.
- [x] Kotlin UI: lưới thẻ + preview, vuốt đóng, kéo sắp xếp, menu thẻ, khôi phục
      (badge), dialog sắp xếp/nhóm; animation chuyển màn hình, mở tab, tiến trình,
      co giãn thanh địa chỉ, tint ẩn danh; tôn trọng giảm chuyển động hệ thống.
- [x] `baseline-prof.txt` khởi tạo (profile đầy đủ sinh sau bằng generator).
- [ ] **Chưa thử trên máy thật:** cử chỉ vuốt/kéo trên thiết bị thật, độ mượt,
      thumbnail trang thật có driver GPU khác, cảm giác animation.

### v0.6.1 — MENU VÀ TRANG (kế tiếp)
- [ ] Rust: tìm trong trang (đếm + điều hướng), desktop site theo trang, cài đặt
      theo trang (JS, chặn quảng cáo, cỡ chữ), thu phóng chữ.
- [ ] Kotlin UI: bottom sheet menu có animation kéo, hành động nhanh, thanh tìm trong trang.

### v0.6.2 — CHẾ ĐỘ ĐỌC VÀ TẢI XUỐNG (kế tiếp)
- [ ] Rust: chế độ đọc (trích nội dung chính từ HTML, test với HTML mẫu thật),
      chính sách tên tệp tải, hàng đợi + thử lại, danh sách tải xuống.
- [ ] Kotlin UI: màn hình đọc (cỡ chữ, nền sáng/tối/sepia), màn tải xuống có tiến độ mượt.

### v0.6.3 — SỬA HIỂN THỊ + CHẶN QUẢNG CÁO THẬT + ĐA NGÔN NGỮ + ĐỊNH DẠNG MÃ (4 PR, chỉ phát hành ở PR cuối)
- [x] PR1: Scaffold/TopAppBar cho Adblock/Whitelist/Downloads + Surface gốc
  ở AERONApp; test tương phản theme sáng/tối ≥ 4.5:1; AboutScreen lấy version
  từ BuildConfig; preset balanced được áp dụng thật lần đầu + mô tả từng mức.
  LOC: logic+platform giữ 796.
- [x] PR2: chặn quảng cáo chạy thật — cosmetic chung
  (`cosmetic_generic_css` + JS collector/MutationObserver), URL ABPVN
  chính thức (file cũ đã chết), chẩn đoán trong app (EngineStats +
  "Kiểm tra bộ lọc"), live-test CI tải danh sách thật + test ngoại tuyến
  cố định, instrumented test HTTP cục bộ (chặn mạng + ẩn phần tử, kể cả
  phần tử thêm động), popup `onCreateWindow` (Rust quyết định theo cử chỉ
  + `$popup`, báo + cho phép một lần), mức Cân bằng bật ABPVN theo ngôn
  ngữ `vi` (`preset_list_ids(preset, lang)`). Danh sách cờ bạc/lừa đảo
  tiếng Việt độc lập: chưa có nguồn công khai đủ tin cậy (ABPVN đã chứa
  các miền này) — không tự chế; xem lại khi có nguồn rõ ràng.
  Chưa kiểm chứng trên máy thật (trang thật có banner, popup thật).
- [x] PR3: đa ngôn ngữ EN (mặc định) + VI (values-vi) theo hệ thống —
  `values` = tiếng Anh / `values-vi` = tiếng Việt (165 khóa, parity +
  placeholder do `scripts/check_i18n.py` kiểm trong CI, kèm cấm dấu tiếng
  Việt trong code Kotlin); `res/xml/locales_config.xml` +
  `android:localeConfig` cho Android 13+; mọi chuỗi cứng (UI,
  contentDescription, Toast, banner popup) chuyển sang tài nguyên, đếm
  quy tắc bằng `plurals`, ngày/số theo `Locale` hệ thống; Rust bỏ tên
  hiển thị tiếng Việt trong registry, Kotlin dịch tên theo
  `list_name_<id>` và lỗi tải theo mã (NO_URL/EMPTY_BODY/HTTP_*/…);
  instrumented `LocaleResourceTest` phân giải chuỗi en/vi. Tên bộ máy tìm
  kiếm (kể cả Cốc Cốc) và bảng bỏ dấu Telex giữ nguyên như yêu cầu.
  Chưa kiểm chứng trên máy thật (đổi ngôn ngữ hệ thống + per-app language).
- [x] PR4: định dạng + đo mới + tách lớp, PHÁT HÀNH 0.6.3 — Spotless/ktlint
  1.3.1 toàn bộ Kotlin (CI `:app:spotlessCheck`, `.editorconfig` ≤120 ký tự,
  tắt `function-naming`/`no-wildcard-imports` có ghi chú); `loc.sh` đo trên mã
  đã format và thay trần ≤800 bằng ngân sách tỉ lệ Rust src / Kotlin logic
  ≥ 3.0 (hiện 3.64; script thoát 1 khi vi phạm) — số trung thực: Rust src
  3236, tests 1281, UI 3139, logic 890, platform 1372, logic+platform 2262;
  tách `AdblockManager` thành `FilterListRegistry` + `FilterListDownloader`
  + facade lõi engine; version 0.6.3 (versionCode 19) phát hành Latest kèm
  app-debug.apk + app-release.apk. Chưa kiểm chứng trên máy thật.
- (QR/sao lưu/trang chủ'int dời sang các bản sau 0.6.3.)

## CÔNG VIỆC TIẾP THEO
1. Sau giai đoạn 0 (v0.5.0) xanh → tự merge → Release v0.5.0 có APK.
2. Kiểm thử thực tế trên máy thật các mục "Chưa kiểm thử" của v0.4.1 (chưa làm).
3. Bắt đầu giai đoạn 1 (URL/tiện ích sang Rust).


---

# TODO.md tính đến v0.7.0 (đã thay bằng bản gọn của v0.7.1)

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
