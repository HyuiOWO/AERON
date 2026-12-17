# AGENTS.md — AERON Browser

Hướng dẫn dành cho nhà phát triển và AI làm việc trên dự án AERON Browser.
Đọc kỹ trước khi sửa đổi mã nguồn.

## 1. Tổng quan

AERON là trình duyệt Android mã nguồn mở, nhẹ, nhanh, ưu tiên quyền riêng tư và
tích hợp chặn quảng cáo ngay từ lõi.

- **Hiển thị web:** Android System WebView (không tự viết lại engine Chromium).
- **Lõi chặn quảng cáo:** Rust + [`adblock-rust`](https://github.com/brave/adblock-rust)
  của Brave, kết nối với Kotlin qua **UniFFI**.
- **Giao diện:** Kotlin + Jetpack Compose + Material 3.
- **Dữ liệu:** Room (SQLite) cho lịch sử và dấu trang; DataStore cho cài đặt.
- **Giấy phép:** MPL-2.0.

## 2. Kiến trúc

```
AERON/
├── app/                      # Module Android (Kotlin + Compose)
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/filters/   # Danh sách lọc mặc định (EasyList subset)
│       ├── kotlin/com/aeron/browser/
│       │   ├── AERONApplication.kt
│       │   ├── MainActivity.kt
│       │   ├── model/        # Tab, SearchEngine
│       │   ├── data/         # entity, db (Room), repository, settings
│       │   ├── browser/      # AdblockManager, TabWebViewManager, DownloadUtil
│       │   ├── ui/           # theme, components, screens, Screen.kt
│       │   └── viewmodel/    # Browser/History/Bookmark/Settings/Adblock
│       ├── res/              # strings, themes, launcher icon
│       └── kotlin/uniffi/aeron_core/  # Sinh tự động bởi UniFFI (KHÔNG sửa tay)
├── core/                     # Lõi Rust
│   ├── Cargo.toml
│   ├── src/lib.rs            # Engine chặn quảng cáo + glue UniFFI
│   ├── src/aeron_core.udl    # Định nghĩa FFI
│   └── tests/                # Integration tests (cargo test)
├── scripts/build-rust-android.sh  # Build Rust -> .so + sinh Kotlin bindings
├── .github/workflows/        # android-build.yml, android-test.yml
├── .devcontainer/            # Codespaces (tùy chọn)
├── AGENTS.md  TODO.md  README.md  LICENSE  THIRD_PARTY_LICENSES.md
```

### Luồng chặn quảng cáo

1. `AERONApplication.onCreate` gọi `AdblockManager.init()` → xây dựng
   `AdblockEngine` (Rust) từ `assets/filters/easylist_base.txt` + danh sách tùy chỉnh.
2. Mỗi `WebView` dùng `WebViewClient.shouldInterceptRequest`. Với mỗi yêu cầu,
   ta gọi `AdblockManager.shouldBlock(url, sourceUrl, type)`.
3. Nếu bị chặn → trả về `WebResourceResponse` rỗng (tài nguyên bị thay thế/loại bỏ).
4. Số yêu cầu bị chặn được đếm trong Rust (`blocked_count`).

### Giới hạn đã biết của WebView (ghi rõ, không che giấu)

- `shouldInterceptRequest` **không** cung cấp loại tài nguyên hay URL nguồn đáng
  tin cậy cho tài nguyên phụ (sub-resource). Ta dùng URL trang hiện tại làm
  `sourceUrl` và `"other"` làm loại → bắt được phần lớn domain ad/tracker bên
  thứ ba, nhưng không hoàn hảo.
- Các yêu cầu từ **Service Worker** và một số yêu cầu được preload **không** đi
  qua `shouldInterceptRequest` → không thể chặn bằng API WebView hiện có.
- AERON **không** tự động bỏ qua chứng chỉ HTTPS không hợp lệ.

## 3. Quy tắc lập trình

- Mỗi tính năng phải có kiểm thử thực tế trước khi tuyên bố hoàn thành.
- Không tạo tính năng giả / nút bấm không hoạt động.
- Không thu thập dữ liệu người dùng hay gửi lịch sử lên máy chủ.
- Không tự động cấp quyền camera/micro/địa điểm (mặc định từ chối).
- Ưu tiên hiệu năng, dung lượng APK và khả năng bảo trì.
- Giữ thông báo bản quyền của thư viện bên thứ ba; kiểm tra giấy phép khi thêm.

## 4. Cách build

Không cài Android SDK/NDK vào workspace cục bộ (giới hạn 128 MB). Build APK
chính thức trên **GitHub Actions** (`.github/workflows/android-build.yml`).

### Build trên máy (cần Android SDK + NDK + Rust)

```bash
# 1. Build Rust core cho Android + sinh Kotlin bindings
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/26.1.10909125
bash scripts/build-rust-android.sh

# 2. Build APK (debug) — cần Gradle đã cài (hoặc chạy `gradle wrapper` trước)
gradle :app:assembleDebug
# (nếu có gradle-wrapper.jar: ./gradlew :app:assembleDebug)
```

### Build trên CI

Push lên nhánh hoặc mở PR → workflow `android-build.yml` sẽ:
tải SDK/NDK/Rust → cài Gradle → build `libuniffi_aeron_core.so`
(arm64-v8a, armeabi-v7a). Bindings Kotlin được sinh tự động bởi
`core/build.rs` (gọi `uniffi_bindgen::generate_bindings`) → build APK debug →
upload APK dưới dạng artifact. (Không cần cài `uniffi-bindgen-cli` — crate này
không publish cho 0.27.x.)

## 5. Cách test

- **Rust core:** `cd core && cargo test` (chạy trên host, không cần Android).
- **Android unit tests:** `gradle :app:testDebugUnitTest`.
- **APK:** chạy trên thiết bị thật / emulator ARM64, kiểm tra duyệt web, chuyển
  tab, lịch sử, dấu trang và trạng thái chặn quảng cáo.

## 6. Quy tắc Git

- Nhánh chính: `main`. Không push trực tiếp lên `main`.
- Mỗi nhiệm vụ lớn dùng một nhánh riêng; mở Pull Request sau khi xong.
- Commit rõ ràng (tiếng Việt hoặc Anh). Kiểm tra thay đổi trước khi mở PR.
- Không ghi đè/gỡ bỏ công việc đã hoàn thành.

## 7. Những thứ KHÔNG được thay đổi tùy tiện

- `core/src/aeron_core.udl` và `core/src/lib.rs`: phải đồng bộ; thay đổi API FFI
  cần cập nhật cả Kotlin consumer và workflow sinh bindings.
- `app/src/main/kotlin/uniffi/` : **do công cụ sinh ra**, không sửa tay.
- `LICENSE`, `THIRD_PARTY_LICENSES.md`: giữ nguyên thông báo bản quyền.
- `minSdk` / ABI: thay đổi ảnh hưởng đến thiết bị hỗ trợ và kích thước APK — cần
  ghi rõ lý do trong commit.
