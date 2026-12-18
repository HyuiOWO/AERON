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

> Trạng thái: **MVP đang phát triển**. Các tính năng cốt lõi đã có, đang xác nhận
> build APK trên CI và kiểm thử thực tế trên thiết bị. Xem [`TODO.md`](TODO.md).

Kiến trúc mục tiêu (Rust làm lõi, Kotlin lớp nền tảng mỏng) được mô tả trong
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md). Lộ trình chuyển logic sang Rust theo
8 giai đoạn 0–7 được theo dõi trong [`TODO.md`](TODO.md).

## Tính năng

### Đã có (MVP)
- Mở website bằng WebView, thanh địa chỉ thông minh (tự phân biệt URL / từ khóa).
- Nút quay lại, tiến tới, tải lại, dừng tải và thanh trạng thái tải trang.
- Quản lý nhiều tab (chuyển tab, đóng tab, mỗi tab giữ lịch sử riêng).
- Trang chủ và xử lý lỗi kết nối / website không truy cập được.
- **Chặn quảng cáo & tracker** qua lõi Rust:
  - Hỗ trợ cú pháp EasyList / tương thích uBlock Origin.
  - Bật / tắt chặn quảng cáo.
  - Danh sách trắng (whitelist) từng trang.
  - Thống kê số yêu cầu bị chặn.
  - Cập nhật danh sách lọc từ URL tùy chỉnh.
- Lịch sử (SQLite/Room): xem, xóa mục, xóa toàn bộ, tìm kiếm.
- Dấu trang: thêm/xóa, sửa tên, tìm kiếm, mở.
- Cài đặt: giao diện Hệ thống / Sáng / Tối / Tối (AMOLED), chọn công cụ tìm kiếm.
- Tải xuống qua trình quản lý tải xuống của hệ thống.
- Giao diện AMOLED tối giản, Material 3, hỗ trợ sáng/tối.

### Đang phát triển (Giai đoạn 2+)
Chế độ ẩn danh, tìm trong trang, chặn popup, quản lý quyền website, chế độ đọc,
sao lưu/khôi phục, bản địa hóa, quản lý mật khẩu cục bộ, userscript.

## Công nghệ

| Thành phần        | Công nghệ                                      |
|-------------------|------------------------------------------------|
| Ngôn ngữ app      | Kotlin                                         |
| Giao diện         | Jetpack Compose, Material 3                    |
| Engine hiển thị   | Android System WebView                         |
| Lõi chặn quảng cáo| Rust + `adblock-rust` + UniFFI                 |
| Cơ sở dữ liệu     | Room (SQLite) cho lịch sử, dấu trang           |
| Cài đặt           | DataStore Preferences                          |
| Build             | Gradle, GitHub Actions, Android ARM64          |

## Cấu trúc dự án

```
aeron/
├── app/                 # Module Android (Kotlin + Compose + WebView)
│   └── src/main/...
├── core/               # Lõi Rust (adblock-rust + UniFFI)
│   ├── src/lib.rs
│   ├── src/aeron_core.udl
│   └── tests/
├── scripts/            # build-rust-android.sh
├── .github/workflows/  # android-build.yml, android-test.yml, release.yml, build-and-test.yml
├── .devcontainer/      # Môi trường Codespaces (tùy chọn)
├── AGENTS.md  TODO.md  README.md  LICENSE  THIRD_PARTY_LICENSES.md
```

## Cách build

AERON build APK trên **GitHub Actions** (không cần cài Android SDK/NDK vào máy
cá nhân). Mỗi push/PR sẽ tự động build APK debug và đính kèm dưới dạng artifact.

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
cd core && cargo test          # Test lõi Rust chặn quảng cáo
./gradlew :app:testDebugUnitTest  # Unit test Android
```

## Cách cài APK

1. Vào tab **Actions** → workflow **Android Build (Debug APK)** → artifact
   `aeron-debug-apk`.
2. Tải `app-debug.apk` về thiết bị Android (API 26+).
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
