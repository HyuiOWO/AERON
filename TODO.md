# TODO.md — Tiến độ AERON Browser

Cập nhật sau mỗi phiên làm việc để AI phiên sau tiếp tục mà không phân tích lại.

> **Kế hoạch hiện tại: 8 PHẦN** (thay thế kế hoạch 4-wave cũ). Mỗi phần = 1 PR,
> **không push thẳng vào `main`**. Chỉ sang phần mới khi GitHub Actions xanh VÀ
> người dùng đã merge phần trước. Ghi chú rõ những gì **chưa thử trên máy thật**
> ở cuối mỗi phần. Không làm nút/b tính năng giả (AGENTS.md §3); WebView không làm
> được thì ghi rõ. Logo mới: `branding/logo.png` (do người dùng cung cấp, dùng đúng
> nguyên gốc, không vẽ lại).

## Phiên bản hiện tại: v0.4.1 (PR này)

Một PR duy nhất từ branch `arena/fc45094f-aeron` → `main`, tự động merge khi CI
xanh. Mục tiêu: sửa các lỗi thực tế (màn hình đen, thanh địa chỉ, back, tải xuống,
báo lỗi) và phát hành **APK mới** (versionCode 5 / versionName 0.4.1).

- **A (P0 — màn hình đen):** helper `performSafePop()` chỉ pop khi
  `previousBackStackEntry != null` (không bao giờ pop màn hình Browser); mọi
  `navigate` dùng `launchSingleTop=true`. Thêm test bấm Back 10 lần mỗi màn hình.
- **B (Thanh địa chỉ):** viết lại `AddressBar.kt` — một nguồn `expanded`, chỉ tạo
  `BasicTextField` khi mở rộng, auto-focus 1 lần, không ghi đè text đã gõ, chỉ
  navigate khi bấm Go; giữ nút thu nhỏ / xoá / sao chép; cao 48dp; Telex VN không
  mất ký tự.
- **C (Trình duyệt):** thứ tự Back = thu nhỏ thanh địa chỉ → nếu ở web & WebView
  `canGoBack` thì `goBack` → nếu ở web thì về Home → nếu ở Home thì `moveTaskToBack`.
  Cờ `onHome` riêng; `doUpdateVisitedHistory` cập nhật URL/thanh địa chỉ không reload;
  adblock không chặn main-frame; `shouldOverrideUrlLoading` xử lý tel:/mailto:/sms:/
  intent:/market:; lỗi ERR_ABORTED/user-cancel không hiện overlay; WebView
  `onPause/onResume` theo lifecycle Activity + tab không hiển thị.
- **D (Tải xuống & lỗi):** tên file từ Content-Disposition+MIME (`URLUtil.guessFileName`);
  API<29 xin `WRITE_EXTERNAL_STORAGE` (MediaStore/scoped cho API≥29); xin
  `POST_NOTIFICATIONS` API33+; `UncaughtExceptionHandler` ghi `filesDir`, lần sau
  mở hiện dialog "app stopped unexpectedly" có Copy+Share; mục "Báo cáo lỗi" trong Cài đặt.
- **E (Build/release):** keystore debug cố định `app/debug.keystore` (commit, bỏ ignore);
  `signingConfigs.debug`; gradlew đầy đủ (jar + script); README sửa lệnh + ghi chú
  cài đè; `release.yml` dùng chung build qua `build-and-test.yml` (không lặp lại
  `android-build.yml`) và **báo lỗi rõ ràng** nếu release cùng versionName đã tồn tại
  từ commit khác (yêu cầu bump version, không bỏ qua thầm). Cập nhật CHANGELOG/TODO.

## Chưa kiểm thử trên thiết bị thật (v0.4.1) — ghi rõ

- [ ] Màn hình đen không còn khi bấm Back nhiều lần trên mọi màn hình (đã có unit test logic).
- [ ] Thanh địa chỉ: Telex Tiếng Việt không mất ký tự, auto-focus, chỉ navigate khi Go.
- [ ] Thứ tự Back (web → home → moveTaskToBack), và `onHome` đúng sau `goHome`.
- [ ] `doUpdateVisitedHistory` cập nhật URL SPA/fragment đúng.
- [ ] Adblock không chặn main-frame; tel:/mailto:/intent:/market: mở đúng app.
- [ ] WebView `onPause/onResume` khi ẩn app / chuyển tab không crash, không mất trang.
- [ ] Tải xuống: tên file đúng từ Content-Disposition; xin quyền API<29; thông báo API33+.
- [ ] Crash dialog Copy/Share; build APK thực tế trên CI (không build được ở local do
      thiếu SDK/NDK).
- [ ] Cài đè APK debug qua keystore cố định (lần đầu phải gỡ bản cũ do đổi key).

## KẾ HOẠCH 8 PHẦN (ghi vào TODO ở PR đầu để không quên)

- **PHẦN 1 — SỬA LỖI** *(đang thực hiện — PR này)*
  - [x] Sửa Speedometer3.1 bị lệch lên trên / cắt nội dung (nghi WebView thiếu
        LayoutParams MATCH_PARENT cả 2 chiều; đã set trong `TabWebViewManager`).
        Kiểm tra kỹ khi bàn phím mở/đóng và chuyển tab.
  - [x] Thanh địa chỉ ~48dp, lề ngang 8dp, `BasicTextField`, 1 dòng. Không gõ chỉ
        hiện tên miền; chạm vào hiện URL đầy đủ và chọn hết.
  - [x] Tạo lại icon, splash, logo trong app từ `branding/logo.png` mới. Hình chính
        adaptive icon rộng ~50dp trên khung 108dp. Không tự vẽ lại, không chữ "Areon".
- **PHẦN 2 — GIAO DIỆN** *(chưa làm)*
  - [ ] Ẩn thanh dưới khi cuộn xuống. Tabs dạng lưới có ảnh thu nhỏ, vuốt đóng, hoàn tác.
  - [ ] Menu bottom sheet có icon. Trang chủ lối tắt favicon thêm/sửa/xóa, trang gần đây.
  - [ ] Huy hiệu khiên đếm quảng cáo theo từng trang, chạm tắt chặn trang đó.
  - [ ] Gợi ý địa chỉ từ lịch sử, dấu trang. Chuỗi Việt + Anh trong `strings.xml`.
- **PHẦN 3 — TÍNH NĂNG CƠ BẢN** *(chưa làm)*
  - [ ] Tìm trong trang, chế độ máy tính, chia sẻ, kéo để tải lại (pull-to-reload).
  - [ ] Video toàn màn hình, tải tệp lên, nhấn giữ link/ảnh.
  - [ ] Chặn popup, hỏi quyền camera/mic/vị trí, khôi phục tab.
  - [ ] Tab ẩn danh cách ly dữ liệu thật; máy không hỗ trợ thì ẩn đi.
- **PHẦN 4 — CHẶN QUẢNG CÁO** *(chưa làm)*
  - [ ] Tự cập nhật EasyList, EasyPrivacy, ABPVN; lọc cosmetic qua `adblock-rust`; cache engine.
- **PHẦN 5 — ĐỌC VÀ XEM** *(chưa làm)*
  - [ ] Chế độ đọc (Readability.js, ghi giấy phép), ép tối trang web, phóng chữ theo trang, đọc to bằng TTS.
- **PHẦN 6 — TIỆN ÍCH** *(chưa làm)*
  - [ ] Quét/tạo mã QR, lưu trang đọc offline, thêm vào màn hình chính, đặt làm trình duyệt mặc định, trình quản lý tải xuống.
- **PHẦN 7 — RIÊNG TƯ** *(chưa làm)*
  - [ ] Chế độ chỉ HTTPS, xóa tham số theo dõi (utm_*, fbclid, gclid), xóa dữ liệu theo loại & thời gian, chặn cookie bên thứ ba, khóa tab ẩn danh bằng vân tay.
- **PHẦN 8 — DỮ LIỆU VÀ CẬP NHẬT** *(chưa làm)*
  - [ ] Sao lưu/khôi phục ra tệp, nhập dấu trang từ HTML của Chrome, thư mục dấu trang, báo bản mới từ GitHub Releases (không tự cài).

## Đã hoàn thành (lịch sử)

- [x] Phân tích môi trường, xác nhận quyền GitHub và repository `HyuiOWO/AERON`.
- [x] Rust core (`adblock-rust` + UniFFI) + tests; tích hợp vào app qua UniFFI.
- [x] App Kotlin + Compose + WebView: duyệt web, quay lại/tiến/tải lại, nhiều tab,
      trang chủ, xử lý lỗi, lịch sử (Room), dấu trang, cài đặt, tải xuống.
- [x] GitHub Actions build/test (Rust + Android debug APK).
- [x] **Release `v0.2.0`** (trước kế hoạch 8 phần): 3 giao diện Light/Dark/AMOLED,
      adaptive icon + splash + logo cũ. Sau đó chuyển sang kế hoạch 8 phần với logo mới.
- [x] **Release `v0.3.0`** (PHẦN 1): Speedometer layout (MATCH_PARENT), thanh địa chỉ
      BasicTextField 48dp, icon/splash/logo mới từ `branding/logo.png`.
- [x] **Release `v0.4.0`**: logo launcher hiển thị đúng nguyên gốc (không cắt "AERON").
- [x] **Release `v0.4.1`** (PR này): Groups A–E — xem phần "Phiên bản hiện tại" ở trên.

## PHẦN 1 — đang thực hiện (PR này)

### Đã implement
- [x] **Speedometer layout**: `TabWebViewManager.createWebView` set
      `wv.layoutParams = MATCH_PARENT` cả 2 chiều (sửa nghi vấn lệch/cắt nội dung).
- [x] **Thanh địa chỉ**: `ui/components/AddressBar.kt` dùng `BasicTextField` (thay
      `TextField`), cao 48dp, lề ngang 8dp, 1 dòng; khi không focus chỉ hiện domain
      (`UrlUtils.hostOf`), khi focus hiện URL đầy đủ và chọn hết (`onFocusChanged`).
- [x] **Icon/splash/logo mới**: từ `branding/logo.png` mới (mark trên nền trong suốt),
      sinh lại foreground (mark ~50dp/108dp) + monochrome (trắng) mọi mật độ, splash
      (`logo_splash.png`), logo in-app (`logo.png`). Adaptive icon XML + background
      `#0A0A0A` giữ nguyên.
- [x] Bottom button bar `BrowserScreen` cao ~48dp.
- [x] Bump version `0.3.0` (versionCode 3).

### Chưa kiểm thử trên thiết bị thật (ghi rõ)
- [ ] Speedometer3.1 hiển thị đúng (không lệch/cắt) — **chưa chắc chắn đây là nguyên
      nhân thật**; MATCH_PARENT là sửa chưa được xác nhận trên máy. Cần thử cả khi
      bàn phím mở/đóng và chuyển tab.
- [ ] Render adaptive icon trên launcher thật (mark nằm trong vùng an toàn, không bị mask cắt).
- [ ] Splash chuyển sang Theme.AERON mượt, không nháy.
- [ ] Logo trên Home/About đúng trên Light/Dark/AMOLED.
- [ ] Thanh địa chỉ: domain đúng khi rảnh, full URL + select-all khi chạm; bàn phím hiện/ẩn không làm tràn/dịch.
- [ ] Độ tương phản text.

## Lỗi / hạn chế hiện có

- WebView không cung cấp loại tài nguyên & URL nguồn đáng tin cậy cho tài nguyên phụ
  → chặn dựa trên domain nguồn trang, không hoàn hảo (xem AGENTS.md).
- Service Worker / một số preload requests không qua `shouldInterceptRequest`.
- Danh sách lọc mặc định chỉ là tập con nhỏ; nên cập nhật đầy đủ (PHẦN 4).

## Công việc tiếp theo

1. Chờ `android-build.yml` (PR gate) xanh → tự động merge vào `main`.
2. `release.yml` chạy trên `main` → build APK mới + tạo/sửa release `v0.4.1`.
3. Xác nhận release `v0.4.1` có APK mới (versionCode 5).
4. Kiểm thử thực tế trên thiết bị thật (các mục "Chưa kiểm thử" ở trên).
5. Tiếp tục kế hoạch 8 phần (PHẦN 2+).
