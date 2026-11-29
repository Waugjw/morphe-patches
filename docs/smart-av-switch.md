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

# Phase 5 — Search Recovery, Playback Synchronization & Crossfade

Phase 5 tiếp tục từ `3076a270c79b6faeb0ea08423376215fafb2f01a` trên cùng nhánh phát triển. Các mục Phase 4 phía trên ghi trạng thái tại thời điểm bàn giao cũ.

## Search và bằng chứng

- `AudioVideoSearchClient.MorpheProjection` dùng Gson đã được đóng gói trong shared-youtube. Chỉ trích renderer và các trường mà parser search đang dùng. Trần 8 MiB là số byte quét qua luồng, không phải kích thước JSON trong heap. Giới hạn thêm 32 cấp, 2.000 node giữ lại, 48 Ki ký tự giữ lại, 2.048 ký tự mỗi giá trị, 12 hàng danh sách và 2 thẻ. Nguồn khác giữ trần 1 MiB. Request có deadline và sẽ dừng khi ID nguồn hết hiệu lực.
- PLAYER ghi mã `playabilityStatus` thuộc danh sách giới hạn và nhóm nguyên nhân được phân loại tại chỗ. Log không ghi nội dung lý do thô hoặc response. Phân biệt trạng thái từ chối phát, lỗi client, thiếu metadata, sai ID/schema và lỗi đường truyền. Trường artist credits, loại media, album có thể vắng mặt. Các trường thiếu đi qua kiểm tra bằng chứng như đã nhận, không được bổ sung metadata giả.
- Metadata nghệ sĩ từ item native được giữ dưới dạng credit riêng. Kênh phát hành là trường khác. Native counterpart dùng cùng kiểm tra mâu thuẫn tiêu đề, phiên bản và nghệ sĩ trước và sau PLAYER. Tín hiệu bỏ dấu, chữ giản thể/phồn thể, dạng song ngữ và ICU Any-Latin chỉ dùng để xếp lượt xác minh. Lựa chọn tự động vẫn cần bằng chứng đúng bản, khả năng phát và độ dài phù hợp. Video thường giữ biên 5.000 ms.
- Tra tối đa một mapping cache qua PLAYER, với tối đa 650 ms cho request đó. Kết quả PLAYER lưu tạm theo ID trong thao tác, kể cả khi lỗi. Toàn bộ tìm kiếm vẫn có 8 request, 13 giây danh nghĩa, 4 lượt xác minh. Lỗi tạm thời để nguyên SQLite và tiếp tục các nguồn còn ngân sách.

## Phát và hàng chờ

- Hướng có liên kết native hợp lệ vẫn giao app xử lý đồng bộ. Fallback giữ item nguồn phát trong lúc tìm. Trên queue executor, patch ghép đúng đối tượng item nguồn, chèn target bằng PLAY_NEXT rồi xác nhận item mới. Chụp vị trí và trạng thái từ MediaSession local ngay trước lệnh `skipToNext`. Khi đích đã được trình phát và queue xác nhận, patch bỏ item nguồn và xác minh đã xóa đúng đối tượng.
- Seek tối đa một lần, sau khi có publication của MediaSession cho đúng ID và queue vẫn chọn đúng đối tượng đích. Offset từ SQLite áp dấu theo chiều chuyển. Khi offset chưa biết, vị trí là gần đúng và được chặn trước cuối bài 500 ms. Nếu thất lạc phiên, trạng thái chưa sẵn sàng, playback đã đổi, có lệnh transport mới hoặc tiến độ đích đã dịch đáng kể, bỏ hiệu chỉnh.
- Hủy trước khi phát lệnh sẽ dọn item vừa chèn nếu xác nhận được đúng đối tượng. Khi lệnh đã gửi mà kết quả chưa rõ, giữ item nguồn và không phát lệnh Next/Previous bổ sung. Không xác nhận thành công hoặc lưu mapping trong trường hợp này. Ca này vẫn có thể để lại item vừa chèn nếu đích xuất hiện muộn.
- Crossfade tạm ngưng ở runtime ngay trước chuyển, giữ preference của người dùng. Fallback đợi ngắn nếu một transition đã có chủ sở hữu. Native từ chối lần bấm đến trong transition chưa ổn định. Khi xác nhận Video, tiếp tục tạm ngưng. Khi quay lại Audio hoặc hết hạn thao tác, cho monitor khởi động lại theo preference và trạng thái phiên hiện tại.
- AutoSongVersion kiểm tra lựa chọn thủ công ở luồng current-track, fetch gate và lookahead. Queue vẫn dùng lock cũ ngoài thời gian tìm kiếm mạng. Lựa chọn Video được bảo vệ đến khi rời track. Không ghi lựa chọn bằng cờ preference.
- SQLite vẫn dùng schema v2 và generation Phase 4. Queue phải xác nhận đã chuyển trước khi lưu hay cập nhật thời điểm xác minh. Giữ bản ghi manual và offset đã xác minh. Negative cache tiếp tục hoãn.

## Build Phase 5

Dùng môi trường và lệnh kiểm thử ở trên. Bundle cuối dùng tham số sau.

```sh
./gradlew :patches:buildAndroid :patches:checkStringResources \
  -PpatchesName='Smart Audio/Video Switch · Phase 5'
```

Đối chiếu kết quả cụ thể và hạn chế runtime trong [PROGRESS.md](../PROGRESS.md).

## Phase 6 — Discovery và lựa chọn người dùng

`AudioVideoSearch.discover` xếp hạng ứng viên riêng với ngưỡng tự động của PLAYER. Bằng chứng mạnh gồm liên kết native, title/artist độc lập từ PLAYER và loại media đúng. Title rút gọn, dạng song ngữ, tên phiên âm, kênh, album và biên thời lượng đóng góp vào thứ hạng. Ứng viên tiềm năng chưa đạt ngưỡng tự động đi tới `AudioVideoChoiceDialog`. Bất đồng metadata trên cùng ID không xóa hàng ngay, nhưng chặn tự động khi còn mâu thuẫn. Lựa chọn gọi một PLAYER riêng, được ràng buộc với operation, lane và đối tượng nguồn. Tìm lại là một thao tác rõ ràng, dùng deadline và ngân sách tìm kiếm hiện có. Thumbnail từ CDN chính thức chạy ngoài UI thread với giới hạn byte, kích thước và thời gian.

`SmartVideoCache.Mapping` dùng cờ manual và schema hiện có. Chỉ lưu khi PLAYER đã xác minh ID/loại và queue đã xác nhận commit. Tra cứu ưu tiên manual và kiểm lại thời lượng bản đích đã lưu. Các ghi tự động và các cập nhật thiếu offset giữ dữ liệu được người dùng xác nhận.

`switchInQueue` so snapshot danh tính hàng trước và sau enqueue, cấm chèn ID đích trùng và chỉ gỡ item do thao tác sở hữu khi chưa gửi Next. Khi Next đã gửi mà kết quả không rõ, để nguyên nguồn và không gửi lệnh Previous tự động. Với Crossfade, lease tạm ngưng được lấy trước enqueue, mode Video được đặt im lặng trước preload và mode native được thông báo khi queue xác nhận chuyển. Thử trên thiết bị vẫn cần xác nhận khung hình đầu tiên và vị trí sau chuyển. [Kết quả và giới hạn](../PROGRESS.md)

## Phase 7 — Search nền và chờ Crossfade

`BackgroundAudioVideoSearch` chỉ chạy khi patch tùy chọn đã bật marker và cả hai công tắc Trình phát đều bật. Danh tính công việc gồm queue/lane/item/ID và thế hệ cache. Giữ một lần thử cho item hiện tại, không quét playlist hoặc dò tự động item tiếp theo chưa có loại media chắc chắn. SQLite và cặp đã chuyển trong phiên được kiểm tra trước request. Đề xuất xác minh được chỉ giữ RAM đến khi đổi item, đổi lane hoặc tắt tính năng. Luồng người dùng ưu tiên SQLite, rồi đề xuất RAM có kiểm lại PLAYER. Công việc nền nhận tín hiệu hủy từ công tắc, item/lane và thao tác trực tiếp. I/O đang chờ kết thúc theo timeout P5; worker bỏ kết quả đã hủy. Không có service, wakelock, preloading stream hoặc ghi SQLite từ nền.

Đường chuyển P6 có thể hết cửa sổ 1.500 ms khi Crossfade hợp lệ còn chạy. Phase 7 dùng tín hiệu kết thúc fade và thông báo đổi queue/playback. Yêu cầu chờ giữ queue/lane/item nguồn và thứ tự hàng, kiểm lại quyền native khi replay và được thay thế bằng lần bấm mới. Chờ không giữ lock chỉnh hàng chờ của AutoSongVersion. P7 đưa chế độ video đang bị ẩn về hành vi hiện hình ảnh của chính video hiện tại. Bảng chọn ứng viên chưa chắc chắn giữ vai trò P6. [Kết quả và giới hạn](../PROGRESS.md)

## Phase 8 — Chọn phiên bản video và chuyển hai chiều

Với video đang ở chế độ tai nghe, công tắc nền tắt hoặc thiếu patch nền sẽ đi thẳng đến đường hiện hình ảnh của P7. Khi nền bật, hộp thoại mở ngay với ba hành động Phát video hiện tại, Tìm MV gốc và Tìm bản chính thức. Hủy giữ nguyên playback. Chỉ hai lựa chọn tìm kiếm gọi discovery. Chúng dùng chung giới hạn của P7, xác minh bằng PLAYER và dùng bảng ứng viên P6 khi kết quả chưa đủ chắc chắn. Worker nền vẫn chỉ xử lý bài hiện tại và giữ tối đa một đề xuất. Với nguồn video, lượt nền đó ưu tiên một MV khác. Khi người dùng chọn tìm MV hoặc bản chính thức, đề xuất phù hợp được xác minh lại trước khi dùng.

Cặp Video–Video sống trong phiên phát, với ID theo hai chiều, slot, item và lane hiện tại. Queue xác nhận item mới đã thay đúng slot và các item khác giữ thứ tự trước khi cặp được ghi nhận. Nút tai nghe trên đích trả về ID video nguồn trong mode tai nghe. Nút Video từ nguồn đã khôi phục quay lại đích, không mở lại bảng chọn. Chuyển sang item hoặc hàng chờ khác làm mất cặp. AutoSongVersion giữ quyền ưu tiên của lựa chọn thủ công ở cả hai đầu cặp, kể cả khi video gốc phát dưới chế độ tai nghe. P8 không dùng bảng Audio–Video của SQLite để lưu quan hệ Video–Video. Không có migration.

Dispatcher dùng cùng đường setter native với Crossfade. Hook xác minh được sẽ đặt mode trước khi queue bắt đầu tải đích, sau đó phát thông báo mode khi queue xác nhận. Phiên bản chưa nhận diện được setter an toàn tiếp tục đường hiện hình P7. Chuyển hai chiều dùng MediaSession và bảo vệ thao tác tua của P5. Cùng một offset đã xác minh được áp với dấu ngược ở chiều về. Hiện chưa có nguồn xác minh offset Video–Video nên vị trí mặc định dùng offset chưa xác định. [Kết quả và giới hạn](../PROGRESS.md)

## Phase 9 — Discovery và tương thích native

Discovery dùng chung `AudioVideoSearch` và trả snapshot metadata, kết quả tự động và các hàng gợi ý có phân loại. Nó có thể được dùng bởi luồng tương lai mà không phụ thuộc dialog. Lượt nền chỉ chạy với occurrence hiện tại đã ổn định 6 giây. Một snapshot tối đa tám ID có TTL 5 phút. `SmartVideoCache` giữ SQLite và epoch riêng. Việc xóa cache fence cả tác vụ nền đang chạy. Patch chính tiếp tục dùng SQLite, fallback Search và xác minh PLAYER khi không cài patch nền.

Khi gặp Crossfade, yêu cầu đợi trong một slot sự kiện có deadline từ ngân sách chuyển hiện có. Callback playback chỉ đánh thức người chờ. Thay ID, occurrence hoặc queue mới hủy yêu cầu cũ. Audio–Video và Video–Video cùng dùng cặp đã xác nhận theo occurrence trước khi xét icon. Với video đang ở chế độ tai nghe, đường hiện hình dùng call stock đã nhận diện thay vì tự phát thông báo mode. Hook đọc mode dùng getter và predicate chính hàm stock tham chiếu. Badge chỉ gắn vào ImageView có ID Video khi tìm thấy. [Kết quả](../PROGRESS.md)
