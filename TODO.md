# TODO.md — Tiến độ AERON Browser

Cập nhật sau mỗi phiên làm việc để AI phiên sau tiếp tục mà không phân tích lại.

## Kế hoạch 4 giai đoạn (4-wave upgrade plan)

Mỗi giai đoạn = 1 branch + 1 PR. **Không** push trực tiếp lên `main`. Chỉ chuyển
giai đoạn tiếp theo khi GitHub Actions xanh VÀ người dùng đã merge PR giai đoạn trước.
Không có nút/b tính năng giả (theo AGENTS.md §3). Giữ nguyên các tính năng đang chạy
(duyệt web, tab, lịch sử, dấu trang, lõi chặn quảng cáo, cài đặt).

- **Wave 1 — Logo & nền tảng UI** (branch hiện tại): dùng logo đúng nguyên gốc,
  adaptive icon (foreground/background/monochrome), splash screen, logo trên
  Home/About/README, bảng màu chung trích xuất từ logo, 3 giao diện Light/Dark/AMOLED.
- **Wave 2 — Thiết kế lại UI**: thanh địa chỉ ~52dp, gợi ý, badge shield chặn quảng
  cáo mỗi trang, bottom bar ẩn/hiện khi cuộn, lưới tab 2 cột, bottom-sheet menu,
  Home với shortcut favicon thật, gợi ý địa chỉ từ lịch sử/dấu trang, animation mượt.
- **Wave 3 — Tính năng**: tìm trong trang, máy tính, chia sẻ trang, pull-to-reload,
  fullscreen video, upload file, long-press link/image, chặn popup, quyền website
  (camera/mic/vị trí), khôi phục tab khi mở lại, tab ẩn danh cách ly.
- **Wave 4 — Chặn quảng cáo**: tải + tự cập nhật EasyList/EasyPrivacy/ABPVN, lọc
  cosmetic qua adblock-rust, cache engine để mở app nhanh.

## Đã hoàn thành

- [x] Phân tích môi trường, xác nhận quyền GitHub và repository `HyuiOWO/AERON`.
- [x] Cấu trúc dự án: `app/`, `core/`, `.github/workflows/`, `.devcontainer/`, docs.
- [x] Rust core (`adblock-rust` + UniFFI, UDL mode) với API: `new(rules)`,
      `check_network`, whitelist, `blocked_count`, `reset_stats`.
- [x] Rust unit/integration tests (`cargo test`) cho engine chặn quảng cáo.
- [x] App Android Kotlin + Jetpack Compose + WebView:
      - Thanh địa chỉ, phân biệt URL / từ khóa tìm kiếm.
      - Quay lại / tiến tới / tải lại / dừng tải / trạng thái tiến trình.
      - Quản lý nhiều tab (mỗi tab một WebView, giữ lịch sử riêng).
      - Trang chủ, xử lý lỗi kết nối.
      - Lịch sử (Room/SQLite): xem, xóa mục, xóa toàn bộ, tìm kiếm.
      - Dấu trang: thêm/xóa, sửa tên, tìm kiếm, mở.
      - Cài đặt: giao diện (Hệ thống/Sáng/Tối/Tối AMOLED), công cụ tìm kiếm.
      - Chặn quảng cáo: bật/tắt, thống kê số bị chặn, danh sách trắng, cập nhật
        danh sách lọc từ URL.
      - Tải xuống qua hệ thống DownloadManager.
      - Giao diện AMOLED tối giản, Material 3.
- [x] Tích hợp Rust core vào app qua UniFFI (Kotlin gọi `AdblockEngine` thật).
- [x] GitHub Actions: `android-build.yml` (build APK debug + test), `android-test.yml`
      (Rust tests + clippy + compile check).
- [x] Tài liệu: AGENTS.md, README.md, THIRD_PARTY_LICENSES.md, LICENSE (MPL-2.0).

## Giai đoạn hiện tại — Wave 1 (đã implement, chờ PR + CI xanh + merge)

- [x] Thêm `branding/logo.png` (bản gốc đúng nguyên gốc từ người dùng).
- [x] Adaptive icon: foreground (mark trong vùng an toàn) + background `#0A0A0A`
      + monochrome (ảnh silhouette trắng) cho mọi mật độ (mdpi→xxxhdpi).
- [x] Splash screen qua `androidx.core:core-splashscreen`; logo hiển thị khi khởi động.
- [x] Logo trên Home screen + About screen (trong tile tối cố định để luôn thấy).
- [x] README: ảnh logo + ghi chú 4 giao diện.
- [x] Bảng màu chung trích xuất từ logo (đen/trắng/xám) + accent teal; token
      corner-radius / spacing chung (`ui/theme/Tokens.kt`).
- [x] 3 giao diện: Light / Dark (gần đen) / AMOLED (đen tuyền). Thêm mode `AMOLED`
      vào `theme_mode` (SYSTEM|LIGHT|DARK|AMOLED).
- [x] Bump version `0.2.0` (versionCode 2).

### Chưa kiểm thử trên thiết bị thật (Wave 1)
- [ ] Render adaptive icon trên launcher thật (foreground nằm trong vùng an toàn?).
- [ ] Splash screen hiển thị đúng, không nháy, chuyển sang Theme.AERON mượt.
- [ ] Logo trên Home/About hiển thị đúng trên cả Light và Dark/AMOLED.
- [ ] Chuyển đổi 4 giao diện (Hệ thống/Sáng/Tối/Tối AMOLED) thực tế.
- [ ] Độ tương phản / dễ đọc của text trên Light và AMOLED.

## Đang thực hiện

- [ ] Mở PR Wave 1, theo dõi GitHub Actions đến khi APK build xanh.
- [ ] Người dùng merge PR Wave 1 → mới bắt đầu Wave 2.
- [ ] Kiểm thử thực tế trên thiết bị Android thật / emulator ARM64.
- [ ] Kiểm chứng tỷ lệ chặn quảng cáo thực tế với danh sách EasyList đầy đủ.

## Chưa thực hiện (Giai đoạn 2)

- [ ] Chế độ ẩn danh hoàn chỉnh (cách ly dữ liệu, không ghi lịch sử).
- [ ] Tìm kiếm nội dung trong trang (`WebView.findAllAsync`).
- [ ] Chặn popup.
- [ ] Giao diện quản lý quyền website (camera/mic/vị trí) hiển thị rõ ràng.
- [ ] Chế độ đọc (reader mode).
- [ ] Sao lưu / khôi phục dữ liệu bằng tệp.
- [ ] Bản địa hóa tiếng Việt / tiếng Anh hoàn chỉnh (chuỗi UI).

## Chưa thực hiện (Giai đoạn 3)

- [ ] Trình quản lý mật khẩu lưu cục bộ, bảo vệ bằng sinh trắc/bản mật khẩu.
- [ ] Đồng bộ dữ liệu không cần tài khoản (P2P/local).
- [ ] Userscript.
- [ ] Công cụ tiện ích bổ sung phù hợp.

## Lỗi / hạn chế hiện có

- WebView không cung cấp loại tài nguyên và URL nguồn đáng tin cậy cho tài nguyên
  phụ → chặn dựa trên domain nguồn trang, không hoàn hảo.
- Service Worker / một số preload requests không qua `shouldInterceptRequest`
  → không thể chặn bằng API WebView hiện có (ghi rõ trong AGENTS.md).
- Danh sách lọc mặc định chỉ là tập con nhỏ (file `easylist_base.txt`); nên cập
  nhật danh sách đầy đủ (EasyList/uBlock) qua màn hình cài đặt chặn quảng cáo.

## Công việc tiếp theo

1. Push nhánh, mở PR, theo dõi GitHub Actions đến khi APK build xanh.
2. Tải APK artifact, cài trên thiết bị, kiểm thử duyệt web + chặn quảng cáo.
3. Bổ sung Giai đoạn 2 (ẩn danh, tìm trong trang, popup block, quyền website).
4. Tối ưu: cache engine đã biên dịch, thu gọn resource icon, giảm APK.
