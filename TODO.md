# TODO.md — Tiến độ AERON Browser

Cập nhật sau mỗi phiên làm việc để AI phiên sau tiếp tục mà không phân tích lại.

> **Kế hoạch hiện tại: 8 PHẦN** (thay thế kế hoạch 4-wave cũ). Mỗi phần = 1 PR,
> **không push thẳng vào `main`**. Chỉ sang phần mới khi GitHub Actions xanh VÀ
> người dùng đã merge phần trước. Ghi chú rõ những gì **chưa thử trên máy thật**
> ở cuối mỗi phần. Không làm nút/b tính năng giả (AGENTS.md §3); WebView không làm
> được thì ghi rõ. Logo mới: `branding/logo.png` (do người dùng cung cấp, dùng đúng
> nguyên gốc, không vẽ lại).

## KẾ HOẠCH 8 PHẦN (ghi vào TODO ở PR đầu để không quên)

- **PHẦN 1 — SỬA LỖI** *(đã hoàn thành — phát hành 0.3.0)*
  - [x] Sửa Speedometer3.1 bị lệch lên trên / cắt nội dung (nghi WebView thiếu
        LayoutParams MATCH_PARENT cả 2 chiều; đã set trong `TabWebViewManager`).
        Kiểm tra kỹ khi bàn phím mở/đóng và chuyển tab.
  - [x] Thanh địa chỉ ~48dp, lề ngang 8dp, `BasicTextField`, 1 dòng. Không gõ chỉ
        hiện tên miền; chạm vào hiện URL đầy đủ và chọn hết.
  - [x] Icon, splash, logo trong app giữ nguyên từ `branding/logo.png` trên main (không
        lấy bản trong PR #5). Hình chính adaptive icon rộng ~50dp trên khung 108dp.
        Không tự vẽ lại, không ghi chữ tên thương hiệu.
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

## PHẦN 2 — đang thực hiện (PR này, phát hành 0.4.0)

> **Ghi chú phiên này**: người dùng ủy quyền tự MERGE PR vào `main` và tự phát hành
> `0.4.0` (không merge tay). Quy định này chỉ áp dụng cho phiên này, thay cho
> "không push thẳng vào main" tạm thời. Vẫn giữ: 1 branch + 1 PR, MERGE chỉ sau khi
> **mọi check CI xanh**, không tắt test / skip CI.

### Đã implement
- [x] **AddressBar fix focus**: `onFocusChanged` đặt `focused = fs.isFocused` (trước
      đây không gán → luôn hiện domain). Chỉ navigate khi nhấn **Go** (`ImeAction.Go`);
      không tự navigate khi mất focus.
- [x] **Một `TextFieldValue` duy nhất** giữ qua mọi lần vẽ (không `remember(url)`),
      không phá gõ tiếng Việt.
- [x] **Gộp thanh địa chỉ + toolbar**: bình thường là `Row` Back · địa chỉ (weight) ·
      Tab · Menu; Forward/Home/Reload vào menu thả xuống. Chạm địa chỉ → mở rộng toàn
      chiều rộng, ẩn nút công cụ, hiện full URL + select-all, nằm sát trên bàn phím
      (`imePadding`). Nút mở rộng: Thu gọn / X (xóa, giữ con trỏ) / Sao chép (snackbar).
      Android Back khi mở rộng → thu gọn.
- [x] **Khôi phục phiên**: lưu tab (url, title, selectedTabId) vào DataStore mỗi thay
      đổi; khôi phục đúng trang khi mở lại; tab không chọn chỉ load khi chọn (lazy);
      **không lưu tab ẩn danh**; sống sót swipe-to-kill. Thêm unit test cho save/restore.
- [x] **Logo**: Home + About dùng `logo-home.png` (tối) / `logo-home-light.png` (sáng),
      không hộp nền, ~120dp, nhận biết giao diện; About "Phiên bản 0.4.0".
- [x] **Phát hành**: `versionName` 0.4.0 / `versionCode` 4; thêm
      `.github/workflows/release.yml` build APK + tạo pre-release `v<versionName>` nếu
      chưa có (có `workflow_dispatch`, quyền `contents: write`).

### Chưa kiểm thử trên thiết bị thật (ghi rõ)
- [ ] **Focus/thanh địa chỉ**: domain đúng khi rảnh, full URL + select-all khi chạm;
      bàn phím hiện/ẩn không tràn/dịch; gõ tiếng Việt composition không gãy; navigate
      chỉ khi Go (không navigate khi mất focus).
- [ ] **Gộp toolbar**: Forward/Home/Reload trong menu thả xuống hoạt động; nút Thu gọn /
      X / Sao chép đúng; Android Back khi mở rộng thì thu gọn (không thoát/back trang).
- [ ] **Khôi phục phiên**: tắt app (swipe-to-kill) rồi mở lại đúng các tab + tab đang
      chọn; tab không chọn không load trước; tab ẩn danh không bị lưu/khôi phục.
- [ ] **Logo**: `logo-home` / `logo-home-light` hiển thị đúng trên Light / Dark / AMOLED,
      không hộp nền, không bị cắt; About đúng 0.4.0.
- [ ] **release.yml**: tự build APK + tạo pre-release `v0.4.0` đính kèm APK khi push main
      (chỉ khi chưa có); `workflow_dispatch` chạy được. APK này build trên runner GitHub
      nên đính kèm được (sandbox không truy cập được artifact CDN).

## Lỗi / hạn chế hiện có

- WebView không cung cấp loại tài nguyên & URL nguồn đáng tin cậy cho tài nguyên phụ
  → chặn dựa trên domain nguồn trang, không hoàn hảo (xem AGENTS.md).
- Service Worker / một số preload requests không qua `shouldInterceptRequest`.
- Danh sách lọc mặc định chỉ là tập con nhỏ; nên cập nhật đầy đủ (PHẦN 4).

## Công việc tiếp theo

1. (Phiên này) Đợi **mọi check CI xanh** → tự MERGE PR vào `main`, rồi phát hành
   `v0.4.0` (pre-release, đính kèm APK do `release.yml` build trên runner GitHub).
2. Kiểm thử thực tế trên thiết bị thật (các mục chưa thử ở trên) — chưa có máy thật trong
   sandbox, nên các mục này chưa xác nhận.
3. Sau khi 0.4.0 ổn định, quay lại quy tắc 8 PHẦN bình thường (mỗi phần 1 PR, chờ người
   dùng merge) cho các PHẦN tiếp theo.
