# AERON Browser

<p align="center">
  <img src="branding/logo.png" alt="AERON logo" width="160" />
</p>

**AERON** là trình duyệt web Android mã nguồn mở, nhẹ, nhanh và ưu tiên quyền
riêng tư. Điểm khác biệt lớn nhất: **chặn quảng cáo được tích hợp sẵn ngay từ lõi**,
được viết bằng **Rust** (`adblock-rust` của Brave) và kết nối với Android qua
**UniFFI**. Giao diện hiển thị web dùng Android System WebView — AERON không tự
viết lại engine Chromium.

- Không bắt buộc đăng nhập, không thu thập dữ liệu người dùng.
- Không có tính năng giả hoặc nút bấm không hoạt động.
- Ưu tiên hiệu năng, dung lượng APK và khả năng bảo trì.

> Trạng thái: **phiên bản 0.5.8 (pre-release)**. Logic đã chuyển phần lớn sang Rust,
> CI chạy thử khởi động trên emulator, nhưng **chưa kiểm thử đầy đủ trên máy thật**.
> Xem [`TODO.md`](TODO.md) và [`CHANGELOG.md`](CHANGELOG.md).

## Kiến trúc: Rust giữ logic, Kotlin chỉ vẽ

AERON đi theo luồng một chiều: Kotlin gửi sự kiện vào Rust, Rust trả về trạng thái
mới cộng các hành động cần thực thi.

```
Kotlin (Compose + WebView)  ──Action──▶  Rust core  ──▶  Update { UiState, Effects }
        ▲                                                         │
        └──────────── vẽ UiState, thực thi Effect ◀───────────────┘
```

- **Rust** (`core/`): tab và phiên, quy tắc nút Back, phân tích URL/từ khóa, tìm
  kiếm tiếng Việt, lưu trữ SQLite, chặn quảng cáo.
- **Kotlin** (`app/`): giao diện Compose, animation, cầu nối WebView, tải xuống,
  quyền Android. Không đặt logic nghiệp vụ ở đây.
- Android System WebView và Compose bắt buộc dùng Kotlin, nên không thể 100% Rust.
  Mục tiêu thực tế: logic ở Rust, Kotlin là lớp mỏng. Số dòng đo bằng
  `bash scripts/loc.sh`.

Chi tiết: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## Tính năng

### Đã có
- Mở website bằng WebView, thanh địa chỉ thông minh (phân biệt URL / từ khóa), có
  nút sao chép, xóa nhanh; hỗ trợ nhiều công cụ tìm kiếm.
- Quay lại, tiến tới, tải lại, dừng tải, thanh tiến trình, trang lỗi kết nối.
- Nhiều tab, **tab ẩn danh**, **khôi phục tab sau khi đóng app**.
- **Chặn quảng cáo & tracker** bằng `adblock-rust` (cú pháp EasyList / uBlock Origin):
  bật/tắt, danh sách trắng theo trang, đếm số yêu cầu bị chặn, cập nhật danh sách
  lọc từ URL tùy chỉnh, lưu đệm danh sách trên đĩa.
- Lịch sử: xem, tìm kiếm (hỗ trợ tiếng Việt không dấu), xóa. Dấu trang: thêm,
  sửa, tìm kiếm.
- Sao lưu/khôi phục dữ liệu dạng JSON; nhập dấu trang từ HTML của Chrome.
- Cài đặt: giao diện Hệ thống / Sáng / Tối / AMOLED, công cụ tìm kiếm, JavaScript.
- Tải xuống qua trình quản lý tải xuống của hệ thống.
- Hộp thoại báo lỗi khi app gặp sự cố ở lần chạy trước.
- Dữ liệu từ bản 0.5.3 được tự động chuyển sang định dạng mới khi cập nhật.

### Kế hoạch (logic viết bằng Rust)
Lưới tab và animation, menu dạng bottom sheet, tìm trong trang, chế độ máy tính,
chế độ đọc, quét QR, hàng đợi tải xuống, trang chủ với lối tắt. Xem
[`TODO.md`](TODO.md).

## Công nghệ

| Thành phần         | Công nghệ                                             |
|--------------------|-------------------------------------------------------|
| Lõi                | Rust (`core/`, crate `aeron-core`)                    |
| Cầu nối Rust–Kotlin| UniFFI 0.27.3 (file UDL, tự sinh Kotlin bindings)     |
| Chặn quảng cáo     | `adblock-rust` 0.8.12 (của Brave)                     |
| Lưu trữ            | `rusqlite` (SQLite bundled) — tệp `aeron.db`          |
| Giao diện          | Kotlin, Jetpack Compose, Material 3                   |
| Engine hiển thị    | Android System WebView                                |
| Build / CI         | Gradle, GitHub Actions (APK ARM64 + ARMv7, API 26+)   |

## Cấu trúc dự án

```
AERON/
├── app/                  # Android: giao diện Compose, WebView, tải xuống
├── core/                 # Lõi Rust
│   ├── src/lib.rs        #   chặn quảng cáo (AdblockEngine)
│   ├── src/session.rs    #   tab, phiên, Back, dispatch(Action) → Update
│   ├── src/storage.rs    #   SQLite: lịch sử, dấu trang, cài đặt, sao lưu
│   ├── src/url.rs        #   phân tích URL / từ khóa, công cụ tìm kiếm
│   ├── src/text.rs       #   chuẩn hóa tiếng Việt, tìm kiếm mờ
│   ├── src/aeron_core.udl
│   └── tests/
├── docs/ARCHITECTURE.md
├── scripts/              # build-rust-android.sh, loc.sh, setup-dev.sh
├── .github/workflows/    # android-build, android-test, build-and-test,
│                         # release, smoke-test (emulator)
├── branding/             # logo
└── AGENTS.md  TODO.md  CHANGELOG.md  LICENSE  THIRD_PARTY_LICENSES.md
```

## Cách build

AERON build APK trên **GitHub Actions** (không cần cài Android SDK/NDK vào máy
cá nhân). Mỗi PR chạy kiểm tra Rust (fmt, clippy, test), biên dịch Android, build APK và
chạy thử khởi động trên emulator. Khi merge vào `main`, một bản pre-release kèm
APK được tạo tự động.

### Build cục bộ (cần Android SDK + NDK + Rust)

> Kho đã kèm sẵn Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`),
> nên không cần cài Gradle riêng. APK vẫn được build chính thức trên GitHub
> Actions (không cần SDK/NDK trên máy cá nhân).

```bash
# 1. Build lõi Rust cho Android + sinh Kotlin bindings
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/26.1.10909125
bash scripts/build-rust-android.sh

# 2. Build APK debug
./gradlew :app:assembleDebug
```

### Kiểm thử

```bash
cd core && cargo test          # Test lõi Rust (tab, lưu trữ, URL, chặn quảng cáo)
bash scripts/loc.sh            # Thống kê số dòng Rust / Kotlin
./gradlew :app:testDebugUnitTest  # Unit test Android
```

## Cách cài APK

1. Vào tab **Releases** của kho, tải `app-debug.apk` ở bản mới nhất. (Hoặc tab
   **Actions** → workflow **Android Build (Debug APK)** → artifact `aeron-debug-apk`.)
2. Chép `app-debug.apk` vào thiết bị Android (API 26+).
3. Bật "Cài đặt > Bảo mật > Nguồn không xác định" (cho phép cài APK).
4. Mở file và cài đặt.

> **Lưu ý cập nhật (từ bản 0.4.1):** APK debug được ký bằng một keystore cố
> định trong kho (`app/debug.keystore`) để có thể cài đè lên bản cũ. Tuy nhiên,
> bản 0.4.1 đổi key ký so với các pre-release cũ, nên **lần cài đầu tiên bạn
> phải gỡ cài đặt bản cũ một lần**. Từ đó trở đi, các bản cập nhật mới có thể cài
> đè trực tiếp và **giữ nguyên dữ liệu** (lịch sử, dấu trang, cài đặt).

## Giấy phép

Dự án sử dụng **MPL-2.0**. Thư viện bên thứ ba giữ nguyên giấy phép gốc — xem
[`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md).

## Biết rõ giới hạn

Một số yêu cầu (từ Service Worker, preload) không đi qua API chặn của WebView
nên không thể chặn bằng phương pháp hiện tại. Chi tiết trong [`AGENTS.md`](AGENTS.md).
