# Bàn giao Smart Audio/Video Switch · Phase 4

Nhánh phát triển `smart-av-switch/phase-4-sqlite` của `Waugjw/morphe-patches` dựa trên Morphe `v2.5.0-dev.4` (`410b9714e70b39bb53605b7f7c92914bcf25245a`). Commit trước Phase 4 chứa toàn bộ thay đổi từ khảo sát Phase 1 đến Phase 3 Hotfix 05. [Lịch sử triển khai](../PROGRESS.md)

## Luồng xử lý

- `EnableAudioVideoSwitchPatch` điều phối chuyển thủ công trên shared worker. Fallback tra SQLite theo ID nguồn, rồi gọi PLAYER trong ngân sách hiện có để xác minh lại tối đa hai liên kết. Bỏ qua cache khi không đủ bằng chứng và tiếp tục Multi-Source Search với cùng bộ đếm request. Chuyển gốc của app, UI, Jam và Crossfade giữ nguyên.
- `AudioVideoSearch` chỉ cấp bằng chứng lưu nếu NEXT xác nhận đúng ID và credits nghệ sĩ nguồn có cấu trúc, đồng thời PLAYER xác nhận ID đích, loại, tiêu đề, thời lượng và liên kết trực tiếp với artist ID. Bỏ qua bản có tag phiên bản hoặc nhiều nghệ sĩ khi ghi lâu dài. Kết quả chỉ có chứng cứ từ search, RAM cũ hoặc liên kết native mâu thuẫn không thành bản ghi. Bản ghi mới hoặc thời điểm xác minh chỉ được ghi sau khi queue báo thành công.
- `SmartVideoCache` là SQLiteOpenHelper riêng của app, `smart_video_cache.db`. Khóa `(audio_id, video_id)` giữ nhiều video cho một audio. Có index hai chiều, truy vấn tham số hóa, mỗi lượt đọc tối đa hai hàng. Chọn thủ công được ưu tiên và bảo vệ khỏi cập nhật tự động. Hiện việc người dùng bấm nút chỉ kích hoạt chọn ứng viên tự động. Schema đã có `manual` và `offset_ms` nullable cho Phase 8. Negative cache chưa có đường ghi hoặc đọc, với tuổi tối đa dự kiến 24 giờ.
- Lỗi mạng, TIMEOUT và UNPLAYABLE chung không làm mất liên kết. Chỉ đánh dấu inactive khi PLAYER trả đúng ID và có mâu thuẫn kiểu media hoặc artist ID có cấu trúc. Schema v2 có migration từ v1 bằng `ALTER TABLE` thêm offset nullable. Phiên bản không hỗ trợ hoặc DB lỗi đi theo fallback, giữ file để phục hồi.
- `SmartVideoCachePreference` đọc số hàng đã lưu và kích thước DB kèm journal trên background worker. Xóa dùng hộp thoại rồi tăng generation, xóa map RAM ngay và xóa file DB trên worker. Ghi DB và xóa file tuần tự. Thao tác cũ mất quyền ghi RAM và SQLite dù chuyển bài vẫn đang tiếp tục. Chỉ map RAM của nút chuyển thuộc phạm vi xóa. Cache riêng nội bộ của AutoSongVersion giữ nguyên. Không chạy SQLite trên queue executor.

## Build và xác minh

Dùng JDK 21, Android SDK 36 và SDK Build Tools 36.0.0. Wrapper repo trỏ Gradle 9.9.2. Máy build Phase 4 dùng Gradle 9.9.1 và Patcher 2.6.0. Cấu hình chuẩn lấy plugin và dependencies từ kho của dự án. Cấp quyền kho phụ thuộc qua cấu hình Gradle cục bộ hoặc kết nối được cấp quyền, giữ thông tin xác thực ngoài Git.

```sh
./gradlew :patches:buildAndroid :patches:checkStringResources \
  -PpatchesName='Smart Audio/Video Switch · Phase 4'
```

Bundle sinh tại `patches/build/libs/patches-2.5.0-dev.4.mpp`. Khi thiếu gói đã phát hành, `settings.gradle.kts` tự nhận composite build của `morphe-patcher` và `morphe-patches-library` đặt cùng cấp. Các checkout dùng ở máy build là `0ddca867bd9d570fc073e5a2e93c4d8eda26ec13` và `142e22edddc96076f928856b23771e8ea1a5d552`. Plugin `app.morphe.patches` 2.1.2 và `quackjs-java` 0.1.4 được thay thế cục bộ từ source `855f27f0fbb21a448813efcd71bd347535cd638a` và `5d391fe264e953049ecb83f724671ae7cb4b8db1` khi kho phát hành không truy cập được. Dùng init script Gradle ngoài repo để cấu hình `pluginManagement.includeBuild` cho plugin và `includeBuild` thay `app.morphe:quackjs-java` bằng `:core` của checkout tương ứng.

```sh
./gradlew :extensions:music:testDebugUnitTest \
  --tests '*AudioVideoSearchTest' --tests '*EnableAudioVideoSwitchPatchTest' --tests '*SmartVideoCacheTest'
python3 extensions/music/src/test/sqlite/smart_video_cache_test.py
MORPHE_AUDIO_VIDEO_APK=/path/to/stock-ytmusic.apk MORPHE_AUDIO_VIDEO_TEST_JAM=1 \
  ./gradlew :patches:test --tests '*AudioVideoPillApkTest' \
  --tests '*PillAccessCheckTest' --tests '*JamQueueCommandTest'
```

Test Python dùng schema Java trên SQLite của máy build. Test JVM chạy điều kiện lưu, revalidate, lỗi DB và generation. Xác minh APK dùng Patcher 2.6.0, SDK dexdump/D8 và ART 33.10 trên host. Để tái hiện đúng cấu hình thiết bị, áp chính bundle đã build với cấu hình 63 patch riêng của người dùng trên APK gốc versionCode `93053240`. Các APK khác dùng Audio/Video, Hide layout components và Jam. Giữ APK và cấu hình Manager ngoài Git.

## Còn lại cho Phase 5

- MORPHE vẫn vượt 2 MiB trong báo cáo thiết bị. Đọc phản hồi có chọn lọc, giữ giới hạn rõ ràng.
- PLAYER trả HTTP 200 nhưng kết quả là UNPLAYABLE. Thu thập `playabilityStatus` thực tế để phân biệt từ chối có căn cứ và lỗi tạm thời.
- Hoàn thiện Remix và nhãn phiên bản.
- Tách ảnh hưởng của publisher khỏi nghệ sĩ nguồn.
- Kiểm tra native counterpart khi có mâu thuẫn tên bài hoặc nghệ sĩ. Phase 4 đã chặn ghi lâu dài khi chứng cứ không đủ. Luồng phát và queue của Phase 3 vẫn giữ nguyên.
