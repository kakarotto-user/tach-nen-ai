# Tách Nền AI (Android Native)

Ứng dụng Android Native (Kotlin + Jetpack Compose) tách nền ảnh sang **PNG trong suốt** trực tiếp trên điện thoại bằng **Google ML Kit Subject Segmentation**.

## Tính năng chính
- **Chọn 1 ảnh hoặc nhiều ảnh cùng lúc** (tối đa 30 ảnh/lượt) qua Android Photo Picker (không cần xin quyền đọc toàn bộ thư viện trên Android 11+).
- **Tách nền ngay trên thiết bị**: sử dụng Google ML Kit Subject Segmentation tải 1 lần qua Google Play Services, sau đó hoạt động hoàn toàn offline và miễn phí.
- **Làm mượt viền & cắt sát viền tùy chọn**: thuật toán làm mượt biên alpha (Hermite feathering) giúp viền chủ thể sạch, không răng cưa; có nút bật/tắt **Cắt sát viền**.
- **Xem trước trực quan**: nền ô caro trắng xám chuẩn PNG trong suốt, hỗ trợ zoom 2 ngón, chạm đúp đặt lại, và nút **So sánh ảnh gốc**.
- **Lưu thẳng về máy**: lưu 1 ảnh hoặc **Lưu tất cả** dưới định dạng PNG không nén vào thư mục `Pictures/TachNen` (tự động hiện trong Google Photos / Bộ sưu tập).

## Yêu cầu hệ thống
- Thiết bị Android **8.0 (API 26)** trở lên có Google Play Services.
- Để build APK: **JDK 17** (hoặc 21) và **Android SDK Platform 35** (hoặc Android Studio Ladybug trở lên).

## Cách build file `.apk`

### Cách 1: Build bằng Android Studio (nhanh nhất trên máy tính)
1. Mở Android Studio → chọn **Open** → chọn thư mục `TachNenApp`.
2. Đợi Gradle đồng bộ thư viện.
3. Chọn menu **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. File `.apk` nằm tại: `app/build/outputs/apk/debug/app-debug.apk`.
5. Chép file `.apk` sang điện thoại Android và mở để cài đặt.

### Cách 2: Build bằng dòng lệnh (CLI)
```bash
cd TachNenApp
./gradlew testDebugUnitTest assembleDebug
```
Hoặc build bản tối ưu nhẹ hơn (có R8 shrink):
```bash
./gradlew assembleRelease
```
File đầu ra:
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release.apk`

### Cách 3: Tự động build APK trên đám mây bằng GitHub Actions (không cần cài Android Studio)
1. Đẩy thư mục `TachNenApp` lên một kho GitHub mới.
2. Vào tab **Actions** → workflow **Build Android APK** sẽ tự chạy (hoặc bấm **Run workflow**).
3. Tải file `TachNenAI-release-apk` ở mục **Artifacts**, giải nén và cài trực tiếp lên điện thoại Android.

## Cấu trúc mã nguồn
- `app/src/main/java/com/tachnen/app/MainActivity.kt` — Điểm khởi chạy ứng dụng.
- `app/src/main/java/com/tachnen/app/core/ImageProcessingUtils.kt` — Xử lý mặt nạ alpha mượt, tính khung cắt sát viền, tính tỉ lệ giải mã an toàn bộ nhớ, đặt tên tệp PNG và tiến trình batch.
- `app/src/main/java/com/tachnen/app/data/ImageLoader.kt` — Đọc ảnh từ URI, tự động xoay theo EXIF và giới hạn kích thước chống tràn RAM.
- `app/src/main/java/com/tachnen/app/data/BackgroundRemover.kt` — Tích hợp Google ML Kit Subject Segmentation + `ModuleInstallClient` theo dõi tiến trình tải mô hình.
- `app/src/main/java/com/tachnen/app/data/GallerySaver.kt` — Lưu PNG trực tiếp vào `Pictures/TachNen` (MediaStore cho Android 10+, Pictures + MediaScanner cho Android 8–9).
- `app/src/main/java/com/tachnen/app/ui/MainViewModel.kt` — Quản lý hàng đợi tách nền tuần tự, cache PNG chất lượng gốc và trạng thái lưu.
- `app/src/main/java/com/tachnen/app/ui/TachNenScreen.kt` — Giao diện Jetpack Compose Material 3 tiếng Việt.
- `app/src/main/java/com/tachnen/app/ui/components/CheckerboardCanvas.kt` — Nền ô caro trắng xám hiển thị vùng trong suốt.
- `app/src/test/java/com/tachnen/app/core/ImageProcessingUtilsTest.kt` — Unit test cho các thuật toán xử lý ảnh và batch.
