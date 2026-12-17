# Changelog

Tất cả thay đổi đáng chú ý của AERON Browser được ghi tại đây. Định dạng theo
[Keep a Changelog](https://keepachangelog.com/), phiên bản theo [SemVer](https://semver.org/).

## [0.4.0] — PHẦN 2: Giao diện thanh địa chỉ, khôi phục phiên, logo & phát hành tự động

Bản 0.4.0 gom nhóm nhiều cải tiến giao diện và hạ tầng phát hành vào một PR.

### Giao diện thanh địa chỉ (AddressBar)
- **Sửa lỗi focus**: `onFocusChanged` giờ đặt `focused = fs.isFocused` (trước đây
  trường này không bao giờ được gán nên luôn hiện tên miền). Chỉ điều hướng khi nhấn
  **Go** (`ImeAction.Go`); không tự điều hướng khi mất focus.
- **Một state `TextFieldValue` duy nhất** giữ qua mọi lần vẽ (không tạo lại bằng
  `remember(url)`), tránh phá cấu trúc gõ tiếng Việt (composition).
- **Gộp thanh địa chỉ + toolbar thành một khối dưới cùng**: bình thường là một `Row`
  gồm nút Back · trường địa chỉ (co giãn) · nút Tab · nút Menu. Forward/Home/Reload
  được đưa vào menu thả xuống.
- **Chạm vào địa chỉ mở rộng toàn chiều rộng**: ẩn nút công cụ, hiện URL đầy đủ +
  chọn hết, khối nằm sát trên bàn phím (`imePadding` / `WindowInsets.ime`).
- **Nút khi mở rộng**: Thu gọn (đóng bàn phím, không điều hướng) · X (xóa chữ, giữ con
  trỏ) · Sao chép (copy URL, hiện snackbar "Đã sao chép").
- **Android Back khi đang mở rộng → thu gọn** (không điều hướng / thoát).

### Khôi phục phiên (Session restore)
- Lưu danh sách tab (url, title, selectedTabId) vào DataStore **mỗi khi thay đổi**;
  khôi phục lại đúng các trang khi mở lại app.
- Tab không được chọn chỉ tải khi được chọn (lazy — `TabWebViewManager.getOrCreate`
  tạo WebView và load url nếu có).
- **Không bao giờ lưu tab ẩn danh.** Sống sót qua swipe-to-kill (chết tiến trình).

### Logo
- Home + About dùng `branding/logo-home.png` (nền tối) / `branding/logo-home-light.png`
  (nền sáng), **không hộp nền**, cao ~120dp, nhận biết giao diện (sáng/tối/AMOLED).
- Icon + splash vẫn dùng `branding/logo.png`. About cập nhật "Phiên bản 0.4.0".

### Phát hành
- `versionName` 0.4.0 / `versionCode` 4.
- Thêm `.github/workflows/release.yml`: khi push vào `main`, nếu chưa có Release cho
  `versionName` hiện tại thì build APK (Rust + Gradle, tái dùng các bước) và tạo
  pre-release `v<versionName>` đính kèm APK. Có `workflow_dispatch`, quyền
  `contents: write`.

## [0.3.0] — PHẦN 1: Sửa lỗi (Speedometer, thanh địa chỉ 48dp)
- Sửa Speedometer3.1 bị lệch/cắt nội dung (WebView thiếu `LayoutParams` MATCH_PARENT
  hai chiều trong `TabWebViewManager.createWebView`).
- Thanh địa chỉ ~48dp, lề ngang 8dp, `BasicTextField`, 1 dòng; không focus chỉ hiện
  tên miền, chạm vào hiện URL đầy đủ và chọn hết.
- Icon, splash, logo trong app giữ nguyên từ `branding/logo.png` trên main.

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
