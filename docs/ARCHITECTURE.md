# ARCHITECTURE.md — AERON Browser (kiến trúc mục tiêu: Rust làm lõi)

Tài liệu này mô tả kiến trúc **mục tiêu** của AERON Browser sau quá trình chuyển
đổi logic sang Rust (xem kế hoạch giai đoạn 0–7 trong `TODO.md`). Đây là tài liệu
thiết kế, không phải trạng thái hiện tại — mã nguồn đang được chuyển đổi dần từng
giai đoạn, mỗi giai đoạn là một PR và một bản phát hành.

Ngôn ngữ tài liệu: tiếng Việt (đồng bộ với `AGENTS.md` / `TODO.md` / `CHANGELOG.md`).

## 1. Nguyên tắc cốt lõi

> **Rust là nguồn chân lý (single source of truth). Kotlin chỉ là lớp nền tảng
> mỏng: vẽ giao diện, chuyển sự kiện thành Action, và thực thi Effect.**

Không có quyết định nghiệp vụ nào (if về tab, URL, back, session, chặn quảng cáo,
lưu trữ, tải xuống...) nằm ở Kotlin. Tất cả nằm trong `core/` (Rust).

Lý do:
- Dễ kiểm thử: mọi logic lõi chạy được bằng `cargo test` trên máy thường, không
  cần Android / WebView / SDK.
- An toàn FFI: Rust không panic xuyên biên UniFFI; lỗi trả về `Result`.
- Hiệu năng & dung lượng: một lõi Rust nhỏ thay vì nhiều lớp Kotlin phình to.

## 2. Mô hình trạng thái một chiều (unidirectional state)

Lõi Rust cung cấp một đối tượng duy nhất `AeronCore` với một hàm:

```rust
impl AeronCore {
    /// Nhận một Action, trả về Update (state mới + các Effect cần thực thi).
    fn dispatch(&self, action: Action) -> Update;
}
```

- `Action` là đầu vào duy nhất (sự kiện người dùng, sự kiện WebView, sự kiện hệ thống).
- `Update` gồm:
  - `state: UiState` — trạng thái mới để vẽ.
  - `effects: Vec<Effect>` — các tác vụ một lần cần Kotlin thực thi (tải URL, quay
    lại, copy clipboard, toast, mở app ngoài, bắt đầu tải xuống...).

```
        ┌──────────────────────────────────────────────────────────┐
        │  Kotlin (lớp nền tảng mỏng)                               │
        │                                                            │
        │   WebView / Compose ──(sự kiện)──► Action ──┐             │
        │                                               │            │
        │                                               ▼            │
        │                                      AeronCore.dispatch()  │
        │                                               │            │
        │                                               ▼            │
        │                                     Update { UiState, [Effect] }
        │                                        │            │       │
        │                          (1) vẽ UiState│            │(3) thực thi Effect
        │                                        ▼            ▼       │
        │                                  Compose UI      WebView / OS│
        └──────────────────────────────────────────────────────────┘
```

### 2.1 `Action` (đầu vào)

```rust
enum Action {
    // Điều hướng / tab
    OpenUrl(String),
    UserTyped(String),          // gõ vào thanh địa chỉ (chưa navigate)
    SelectTab(String),
    NewTab(Option<String>),
    CloseTab(String),
    GoBack, GoForward, Reload, Stop, Home,
    // WebView báo cáo
    PageStarted { url: String },
    PageFinished { url: String },
    UrlChanged { url: String },
    CanGoBackChanged(bool),
    // Session / cài đặt
    SetHomeFlag(bool),
    RestoreSession,
    UpdateAddressBar { expanded: bool, text: String },
    // Chặn quảng cáo
    ToggleSiteBlocking { domain: String },
    // Tải xuống
    DownloadRequested { url: String, mime: String, content_disposition: String },
    // Hệ thống
    ClipboardCopied(String),
}
```

### 2.2 `UiState` (đầu ra để vẽ)

```rust
struct UiState {
    tabs: Vec<Tab>,            // danh sách tab
    selected_tab_id: String,   // tab đang chọn
    on_home: bool,             // cờ "đang ở trang chủ"
    display_url: String,       // URL/thanh địa chỉ hiển thị
    address_expanded: bool,    // thanh địa chỉ mở rộng/thu nhỏ
    address_text: String,      // chữ đang nhập
    can_go_back: bool,
    blocked_ads: HashMap<String, u64>, // đếm quảng cáo theo từng trang
    toasts: Vec<Toast>,        // thông báo tạm thời
}
```

### 2.3 `Effect` (Kotlin phải thực thi)

```rust
enum Effect {
    LoadUrl(String),
    GoBack, GoForward, Reload, Stop,
    CopyToClipboard(String),
    Toast(String),
    OpenExternal(String),       // tel:/mailto:/market:/intent:
    StartDownload(DownloadJob),
    RequestPermission(Permission),
}
```

Quy tắc: `Effect` là **một lần**. Lõi không giữ trạng thái "đang tải"; nó chỉ
nói Kotlin "hãy làm X". Kotlin thực thi xong có thể gửi `Action` báo cáo kết quả
(ví dụ `PageFinished`).

## 3. Cầu nối UniFFI

- UniFFI 0.27.x (đã pin trong `core/Cargo.toml`). Kotlin bindings sinh tự động
  bởi `core/build.rs` khi build — **không sửa tay** `app/src/main/kotlin/uniffi/`.
- **Gọi đồng bộ cho đường nóng.** `shouldInterceptRequest` chạy trên luồng nền của
  WebView, nên việc gọi `AeronCore` (kiểm tra chặn quảng cáo) phải đồng bộ, không
  `suspend`/`await`, để trả kết quả kịp thời.
- **Không giữ khóa lâu.** Engine chặn quảng cáo dùng `RwLock` (nhiều luồng đọc
  song song), không dùng `Mutex` tuần tự hóa mọi request.
- **Không `unwrap`/`expect` trên đường xử lý.** Mọi lỗi trả về `Result<T, E>`;
  không bao giờ panic xuyên FFI (panic sẽ crash进程 Android).
- FFI types: dùng `String` owned, `Vec<T>`, `HashMap`, struct đơn giản. Tránh
  kiểu phức tạp không sinh được bindings.

## 4. Ràng buộc thư viện (crate)

- **Chỉ thư viện có `rustls`** — không dùng `openssl` (tránh phụ thuộc C, dễ build
  chéo sang Android).
- **SQLite:** `rusqlite` với feature `bundled` (không cần `libsqlite` hệ thống).
- **JSON:** `serde` (+ `serde_json`) cho session, sao lưu, nhập/xuất.
- **URL:** `url` crate.
- Pin cố định các crate nhạy cảm (đã làm với `uniffi`, `adblock`, `rmp`) để CI
  không float version.

## 5. Kiểm thử & CI

- Mọi logic lõi phải chạy được bằng `cargo test` trên máy thường (không Android).
- CI chạy: `cargo test`, `cargo clippy -- -D warnings`, `cargo fmt --check`.
- Dùng `Swatinem/rust-cache` để đệm `~/.cargo` và `target/`, CI không chậm.
- Android unit test (Kotlin) vẫn chạy cho lớp nền tảng mỏng; các bài test cũ của
  Kotlin (UrlUtilsTest, NavigationPolicyTest, SessionSerializerTest) được chuyển
  sang Rust dần theo từng giai đoạn. **Stage 1** đã chuyển `UrlUtilsTest` sang
  `core/tests/url_test.rs` (module `url` trong `core/src/url.rs`: `looks_like_url`,
  `normalize`, `host_of`, `pretty_host`, `search_engines`, `search_url`,
  `strip_tracking_params`, `is_https`).

## 6. Điều được phép giữ ở Kotlin (lớp nền tảng)

Theo giai đoạn 6, **chỉ** những thứ sau được giữ ở Kotlin — tất cả chỉ thao tác
OS/UI, không chứa quyết định nghiệp vụ:

- `MainActivity` (vòng đời Activity, gắn WebView).
- **WebView host** và các lớp `WebViewClient` / `WebChromeClient` /
  `DownloadListener` — **chỉ** chuyển sự kiện WebView thành `Action`, không quyết
  định (không `if` về URL, back, chặn...).
- Xin quyền (runtime permission), chọn tệp (file chooser), toàn màn hình.
- Clipboard, chia sẻ (share sheet), sinh trắc học (biometrics), thông báo
  (notifications), trình quét QR.
- **Toàn bộ màn hình Jetpack Compose** — **chỉ vẽ** `UiState`, gửi `Action` khi
  người dùng tương tác.

Mọi thứ khác (URL/tiện ích, tab/phiên/điều hướng, lưu trữ, chặn quảng cáo, tải
xuống, session, cài đặt) **phải** nằm ở Rust.

## 6a. Định dạng mã và cách đo LOC (v0.6.3 PR4)

- **Định dạng:** Spotless + ktlint 1.3.1 (`app/build.gradle.kts`), cấu hình tại
  `.editorconfig` (tối đa 120 ký tự/dòng, thụt 4); CI chạy
  `:app:spotlessCheck`. Hai rule được tắt có chủ đích: `function-naming`
  (hàm `@Composable` đặt tên PascalCase theo idiom Compose) và
  `no-wildcard-imports` (layout/material3 dùng wildcard phổ biến). Sau khi
  định dạng, mỗi lệnh nằm trên một dòng riêng — số dòng tăng lên một cách
  trung thực, không dồn lệnh vào một dòng để giữ ngân sách.
- **Cách đo:** `scripts/loc.sh` đo trên mã **đã định dạng**. Ngân sách cũ
  "logic + nền tảng ≤ 800" (đo trên mã packed nhiều lệnh/dòng) được thay bằng
  **ngân sách tỉ lệ**: Rust src / Kotlin logic ≥ 3.0 — `loc.sh` thoát với mã
  khác 0 khi vi phạm nên CI đỏ. Số hiện tại (0.6.3): Rust src 3236, Rust tests
  1281, Kotlin UI 3139, Kotlin logic 890, Kotlin platform 1372
  (logic + platform 2262), tỉ lệ 3.64.
- **Tách `AdblockManager`** (v0.6.3 PR4): `FilterListRegistry` (đọc registry,
  preset, cờ bật/tắt và đường dẫn tệp từ Rust core), `FilterListDownloader`
  (tải tệp danh sách qua HTTP, lưu lỗi dưới dạng mã), còn `AdblockManager`
  giữ engine, dựng lại từ đĩa/cache và các truy vấn chặn/cosmetic/thống kê.

## 7. Bản đồ chuyển đổi (tóm tắt)

| Giai đoạn | Nội dung chuyển sang Rust | Kotlin còn lại |
|-----------|---------------------------|----------------|
| 0 | (chuẩn bị) đo LOC, viết tài liệu này, khảo Room DB | không đổi |
| 1 | `UrlUtils` (chuẩn hóa/tìm kiếm, host, tham số theo dõi, https), search engines | gọi Rust, xóa bản Kotlin |
| 2 | Tab, phiên, điều hướng Back, lưu/khôi phục phiên | `BrowserViewModel` chỉ chuyển Action + giữ UiState |
| 3 | Lưu trữ (lịch sử, dấu trang, cài đặt, whitelist) qua `rusqlite`; migration Room; sao lưu JSON; nhập HTML Chrome | gỡ Room/KSP/DataStore nếu thừa |
| 4 | Chặn quảng cáo (danh sách lọc, tự cập nhật, cache, đếm theo trang, cosmetic), chỉ-HTTPS, báo bản mới | WebViewClient chuyển sự kiện |
| 5 | Hàng đợi tải xuống, tên tệp, tiến trình, thử lại (chính sách ở Rust) | giữ `DownloadManager` nếu ổn định, nêu lý do |
| 6 | (tinh gọn) Kotlin chỉ còn lớp nền tảng; ngân sách tỉ lệ Rust/logic ≥ 3:1 qua loc.sh | chỉ mục §6, §6a |
| 7 | (khảo sát) Slint/egui/Dioxus — chỉ viết tài liệu, không đổi UI | không đổi |

Mỗi giai đoạn: nhánh mới từ `main` mới nhất → 1 PR → tăng version → tự merge khi
check xanh → kiểm tra Release có APK. Sau mỗi giai đoạn app phải chạy y như trước,
không mất dữ liệu người dùng.
