# AGENTS.md — Quy tắc làm việc với repo AERON (dành cho AI/agent)

Tài liệu này là nguồn quy tắc chính cho mọi phiên làm việc trên repo.
`TODO.md` ghi tiến độ; `CHANGELOG.md` ghi lịch sử thay đổi; `docs/ARCHITECTURE.md`
mô tả kiến trúc Action/UiState/Effect.

## Kiến trúc (không phá vỡ)

- **Mọi LOGIC nằm trong Rust core** (`core/src`): điều hướng/phiên, lưu trữ
  (SQLite qua rusqlite), chặn quảng cáo (adblock-rust), quyết định cache,
  thống kê, preset. Kotlin **chỉ vẽ UI (Compose), cầu nối Android API,
  WebView host/client, file IO và HTTP tải danh sách**.
- Kotlin gọi Rust qua UniFFI: khai báo trong `core/src/aeron_core.udl`, hàm
  Rust trong `core/src/lib.rs` (hoặc module tương ứng). Tên UniFFI đơn giản,
  không chữ số.
- Rust KHÔNG trả chuỗi hiển thị theo ngôn ngữ: trả id (tên danh sách), mã
  lỗi (HTTP_404, EMPTY_BODY...) để Kotlin dịch bằng string resource.

## Quy trình phiên bản

- Mỗi bản nhỏ = 1 PR (hoặc một chuỗi PR liên tiếp khi yêu cầu ghi rõ),
  merge vào `main` **chỉ khi CI xanh thật** (gồm cả emulator smoke).
- `versionName` chỉ bump ở bản phát hành cuối của chuỗi; các PR trung gian
  giữ nguyên version (release.yml tự bỏ qua khi trùng tag từ commit khác).
  Release theo phiên bản luôn mang nhãn **Latest** và kèm cả
  `app-debug.apk` + `app-release.apk` (R8, cùng applicationId + chữ ký nên
  cài đè được lẫn nhau). Sau phát hành kiểm tra bằng `gh release list`.
- Báo cáo `bash scripts/loc.sh` trước/sau mỗi PR. Không dồn lệnh vào một
  dòng để né ngân sách LOC.
- **Không TEMP-DIAGNOSTIC vào `main`:** nếu cần chẩn đoán CI, thêm step tạm
  trong PR, đọc lỗi qua annotations, sửa xong phải strip trước khi merge
  (kiểm tra sạch bằng grep "TEMP-DIAGNOSTIC").
- Không bao giờ chặn main-frame (`document`) ở tầng Rust lẫn Kotlin.
- Mọi đường WebView đều phải chịu được lỗi: bọc try/catch (Throwable),
  log + bỏ qua; WebView chỉ được gọi trên luồng chính (snapshot sang nền
  bằng dữ liệu thuần khi cần PixelCopy).

## Giới hạn của Android WebView (quan trọng khi chẩn đoán chặn quảng cáo)

- Không chặn được quảng cáo **nằm trong luồng video** YouTube (và các
  player tương tự): request media đi qua đường riêng của WebView, không
  qua `shouldInterceptRequest` như các tài nguyên thông thường.
- Không chặn được request của **Service Worker**: các request này không
  qua `shouldInterceptRequest`.
- Quảng cáo là **ảnh/script cùng tên miền với trang** (first-party) chỉ
  xử lý được bằng **lọc giao diện (cosmetic)**: rule `##.class`/`##id`
  generic được áp dụng qua JS thu thập class/id trên trang
  (`cosmetic_generic_css`), không phải bằng chặn mạng.
- Một số preload/prefetch có thể bỏ qua interceptor tuỳ phiên bản WebView.

## Kiểm thử

- Rust: `cargo test` (gồm fmt + clippy `-D warnings` trong CI); test mới
  phải có cho logic mới. Test cần mạng (danh sách lọc thật) nằm sau
  `#[ignore]`, chạy trong workflow `filterlists-live.yml`.
- Instrumented: chạy trên emulator qua `smoke-test.yml`
  (`am instrument` toàn bộ test APK): cold-start, regression chụp
  thumbnail sai luồng, tương phản theme, chặn quảng cáo thật qua HTTP
  cục bộ.
- Trung thực về phạm vi kiểm chứng: ghi rõ phần nào chỉ mới xanh CI/emulator,
  phần nào **chưa kiểm chứng trên máy thật** — không khẳng định quá mức.
