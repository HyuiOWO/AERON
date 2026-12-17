# TODO.md — Tiến độ AERON Browser

Cập nhật sau mỗi phiên làm việc để AI phiên sau tiếp tục mà không phân tích lại.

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
      - Cài đặt: giao diện (Hệ thống/Sáng/Tối AMOLED), công cụ tìm kiếm.
      - Chặn quảng cáo: bật/tắt, thống kê số bị chặn, danh sách trắng, cập nhật
        danh sách lọc từ URL.
      - Tải xuống qua hệ thống DownloadManager.
      - Giao diện AMOLED tối giản, Material 3.
- [x] Tích hợp Rust core vào app qua UniFFI (Kotlin gọi `AdblockEngine` thật).
- [x] GitHub Actions: `android-build.yml` (build APK debug + test), `android-test.yml`
      (Rust tests + clippy + compile check).
- [x] Tài liệu: AGENTS.md, README.md, THIRD_PARTY_LICENSES.md, LICENSE (MPL-2.0).

## Đang thực hiện

- [ ] Xác nhận APK debug build thành công trên GitHub Actions (artifact).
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
