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

## Phiên bản hiện tại: v0.5.1 (đã phát hành)

- Tag `v0.5.1`, versionCode 7. Kế thừa `v0.5.0` (Stage 0) và `v0.4.1`.
- **Stage 0 (v0.5.0)**: docs/arch + đo LOC + khảo Room DB. Đã phát hành.
- **Stage 1 (v0.5.1)**: chuyển URL/utils sang Rust (xem CHANGELOG). Đã phát hành.
- Mỗi stage = 1 PR từ `arena/fc45094f-aeron` → `main`, tự merge khi CI xanh,
  kiểm tra Release có APK.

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

### GIAI ĐOẠN 2 — TAB, PHIÊN, ĐIỀU HƯỚNG (v0.5.2)
- [ ] Rust: mô hình Tab, tạo/đóng/chọn, cờ trang chủ, chính sách Back, lưu/khôi phục
      phiên (serde_json, không lưu tab ẩn danh, chịu lỗi dữ liệu hỏng), trạng thái
      thanh địa chỉ.
- [ ] `BrowserViewModel` chỉ chuyển Action + giữ UiState. Giữ định dạng phiên cũ.
- [ ] Test: Back 100 lần, đóng tab cuối, khôi phục phiên hỏng, mở 50 tab.

### GIAI ĐOẠN 3 — LƯU TRỮ (v0.5.3)
- [ ] Rust (`rusqlite`): lịch sử, dấu trang (có thư mục), cài đặt, whitelist quảng cáo.
- [ ] Migration một lần từ Room (`aeron.db`): đọc DB cũ → chép sang lược đồ mới; giữ
      backup tệp cũ vài phiên bản. Gỡ Room/KSP/DataStore nếu thừa.
- [ ] Xuất/nhập sao lưu JSON; nhập dấu trang HTML Chrome (parser có test mẫu thật);
      dọn lịch sử theo thời gian.
- [ ] Test migration: DB mẫu cũ, DB rỗng, DB hỏng.

### GIAI ĐOẠN 4 — CHẶN QUẢNG CÁO VÀ MẠNG (v0.5.4)
- [ ] Rust: quản lý danh sách lọc (EasyList/EasyPrivacy/ABPVN) tự cập nhật, kiểm tra
      hợp lệ, cache engine trên đĩa, đếm quảng cáo theo trang, đoán loại tài nguyên,
      cosmetic filtering (trả CSS để Kotlin tiêm).
- [ ] CỨNG: không bao giờ chặn main-frame. Chế độ chỉ-HTTPS. Báo bản mới từ Releases.
- [ ] Đo thời gian khớp 1 request → test hiệu năng. Engine dùng `RwLock` (đọc nhiều).

### GIAI ĐOẠN 5 — TẢI XUỐNG VÀ DỮ LIỆU PHỤ (v0.5.5)
- [ ] Rust: hàng đợi tải xuống, tên tệp (Content-Disposition + MIME), tiến trình, thử
      lại. Giữ `DownloadManager` nếu ổn định, đặt chính sách (tên/tệp/thư mục/nhắc)
      ở Rust và nêu lý do.

### GIAI ĐOẠN 6 — KOTLIN CHỈ CÒN LỚP NỀN TẢNG (v0.5.6)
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
