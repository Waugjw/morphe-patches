# Smart Audio/Video Switch — Phase 1/10

**Trạng thái:** Hoàn tất khảo sát tĩnh ngày 29/11/2026. Phạm vi là YouTube Music. Tài liệu này là thay đổi duy nhất trong workspace.

Workspace chưa có checkout Git. Mốc khảo sát được chọn là `Waugjw/morphe-patches`, nhánh `build/restore-queue-4863`, commit `feb6919601fd073200871d34c44e907cceaca76c`. Nhánh `main` của fork trỏ tới `56a2069a0ee1bae7210b249ecb41e57029e8d194`. Đã đối chiếu hash Git của 36 tệp nguồn và tài nguyên đọc trong khảo sát. Cả 36 blob giống nhau giữa hai mốc, nên các kết luận dưới đây áp dụng cho hai snapshot đó. Nhánh người dùng đang checkout ở môi trường khác chưa được xác nhận. [Nhánh khảo sát][branch] · [So sánh với main][compare]

## 1. Kiến trúc hiện tại và các hook có thể tái sử dụng

Các đường dẫn trong bảng tính từ gốc repository. Liên kết trỏ đến commit đã khảo sát.

| Thành phần | Tệp và hành vi đã xác minh từ mã |
| --- | --- |
| Điểm vào của patch | `patches/src/main/kotlin/app/morphe/patches/music/misc/audiovideoswitch/EnableAudioVideoSwitchPatch.kt` đăng ký hai tùy chọn ở màn hình Player, chèn `installAudioVideoSwitchInterceptor` sau `findViewById` của pill, cài bridge hàng chờ và hook `trackPlaylist(videoId, playlistId, playlistIndex)` cùng `setAccountPreferences`. [Nguồn][patch] |
| Xử lý chuyển thủ công | `extensions/music/src/main/java/app/morphe/extension/music/patches/EnableAudioVideoSwitchPatch.java` chỉ bắt chạm nửa trái của pill và các view con. `openCounterpart` chạy trong worker, ưu tiên ID ở hàng chờ rồi dùng `VideoInformation.getVideoId()` dự phòng. Nó tra cache cặp hai chiều tối đa 300 mục, tìm bản đối ứng nếu cần, gọi `keepChosenVersion` rồi thử `switchInQueue`. Nếu nhận `false`, nó đăng `openWatch` lên main thread để mở deep link trong YouTube Music. [Nguồn][switch] |
| ABI và quyền truy cập hàng chờ | `patches/src/main/kotlin/app/morphe/patches/music/misc/audiovideoswitch/QueueSwitchAbi.kt` dùng fingerprint và quan hệ kiểu có chung với Jam để tìm manager, executor, storage, enqueue, remove và ID mục. `QueueSwitchInstaller.kt` gắn interface lồng `EnableAudioVideoSwitchPatch.QueueAccess` lên manager. Các bridge `patch_atv*` lấy index, snapshot qua `toArray()`, ID, executor, primary lane, local mode, hoặc gọi enqueue/remove/move/listen. Manager được capture bằng weak reference từ hook constructor. Callback lane gọi `AutoSongVersionPatch.onQueueChanged()`. [ABI][abi] · [Installer][installer] |
| Lệnh hàng chờ | `extensions/music/src/main/java/app/morphe/extension/music/patches/jam/QueueCommand.java` mã hóa `PLAY_NEXT` và `ADD` cho một video ID. `encode(id, true)` tạo lệnh phát tiếp cho mục online. Comment ghi wire schema quan sát trên YTM 9.15.51. Kiểm thử `JamQueueCommandTest.kt` là điểm tham chiếu cho codec. [Codec][command] · [Kiểm thử][command-test] |
| Tự ưu tiên bản Audio | `extensions/music/src/main/java/app/morphe/extension/music/patches/AutoSongVersionPatch.java` dùng callback video ID, callback lane, hook playlist và `StreamingDataRequest.FetchGate`. `shouldPlaySongVersions` yêu cầu cả `AUTO_SONG_VERSION` lẫn `pref_key_dont_play_video` của app. `holdMusicVideo` có thể giữ luồng tải stream tối đa 1,5 giây ở worker. `replaceUpcomingMusicVideos` tra tối đa 15 mục tiếp theo mỗi lượt, rồi thử chèn, dời và xóa mục cũ. `queueEditLock` tuần tự hóa các thao tác AutoSongVersion. [Nguồn][auto] |
| Player, seek và lifecycle | `extensions/music/src/main/java/app/morphe/extension/music/shared/VideoInformation.java` giữ ID, thời lượng, tiến độ và controller bằng weak reference. `patches/src/main/kotlin/app/morphe/patches/music/video/information/VideoInformationPatch.kt` gắn `setPlayer`, `initialize`, `setVideoTime`, `setVideoId`, `setVideoLength` và `patch_seekTo`. Có hook dùng chung `onMusicCreateHook`, `musicVideoIdHook`, `musicVideoTimeHook`. `PlayerResponseMethodHookPatch.kt` là hook lúc dựng request, có ID và ngữ cảnh playlist. Các callback request và player phục vụ những thời điểm khác nhau. `SettingsPatch.kt` móc `MusicActivityHook.onMainActivityCreate` tại khởi tạo application. Luồng chuyển thủ công hiện chưa có hủy theo lifecycle. [Player][player] · [Hook player][player-patch] · [Hook request][response] · [Hook khởi tạo][settings-patch] |
| Streaming và Downloads | `extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/spoof/requests/StreamingDataRequest.java` điều phối tải stream trong worker, có cache playback, một `FetchGate` và một `VideoIdResolver` tĩnh. `fetchRequestForDownload` dùng đường tải riêng, không ghi cache playback và bỏ qua gate, nhưng constructor vẫn gọi resolver. `extensions/music/src/main/java/app/morphe/extension/music/patches/DownloadsPatch.java` lấy ID từ menu hoặc player tùy điểm vào. AutoSongVersion gọi `OfflineVideoExporter.isExportable` để giữ mục đã tải có thể xuất. Chuyển thủ công hiện thiếu bước này. [Streaming][streaming] · [Downloads][downloads] · [Kiểm tra offline][offline] |
| Settings, giao diện và Jam | `extensions/music/src/main/java/app/morphe/extension/music/settings/Settings.java` đặt mặc định tắt cho cả hai tùy chọn và liên kết `ENABLE_AUDIO_VIDEO_SWITCH` với `HIDE_AUDIO_VIDEO_TOGGLE`. Patch ẩn giao diện dùng cùng fingerprint pill. Jam ở `patches/src/main/kotlin/app/morphe/patches/music/interaction/jam/` bọc enqueue/remove/select để định tuyến lệnh của phiên. Runtime Jam có theo dõi kết quả enqueue và xác nhận phát theo ID của mục MediaSession. SponsorBlock dùng chung hook video ID và tiến độ. [Settings][settings] · [Ẩn pill][hide] · [Bridge Jam][jam-installer] · [Jam host][jam-service] · [SponsorBlock][sb] |

## 2. Vì sao có thể bỏ sót MV

**Từ mã nguồn.** `resolveCounterpart` lấy title và author qua oEmbed của YouTube, rồi gửi một truy vấn YouTube Music InnerTube bằng `ANDROID_MUSIC` cố định, ngôn ngữ `en`, vùng `US`. Kết quả được duyệt theo `watchEndpoint`. Loại của bài nguồn lấy từ chính kết quả tìm kiếm. Nếu dữ liệu thiếu hoặc ngoài `ATV`/`OMV`, hậu tố `- Topic` là suy luận dự phòng duy nhất. Vì vậy kết quả có đúng MV vẫn có thể bị bỏ nếu bài nguồn không xuất hiện trong kết quả hoặc thiếu loại. Ứng viên cũng bị loại nếu thiếu loại đối ứng chính xác, thiếu tiêu đề hữu dụng, hoặc điểm chuẩn hóa thấp hơn `1.0`. [Resolver và parser][resolve]

**Từ mã nguồn.** `collectItems` dùng tiêu đề gần nhất theo cấu trúc JSON và có thể ghép nhiều cột. Cách tính điểm chấp nhận chuỗi con hoặc tập từ nhỏ hơn trùng hoàn toàn, với ứng viên đầu tiên thắng khi bằng điểm. Tên nghệ sĩ xuất hiện trong truy vấn, còn lúc xếp hạng chỉ dùng tiêu đề. Hai bản trùng tên hoặc khác bản thu có thể đạt cùng điểm. Mất mạng, lỗi oEmbed và lỗi HTTP/JSON cũng có thể kết thúc mà không chuyển. Nhánh không tìm được bản đối ứng chỉ ghi debug `no counterpart`, không có thông báo “không có video” trong luồng Java này. Chưa xác định trạng thái UI gốc nào đã tạo thông báo người dùng thấy. [Xử lý thao tác][switch] · [So khớp và HTTP][resolve]

**Cần kiểm thử.** Chưa có ID bài, payload theo vùng/tài khoản hoặc log từ thiết bị gặp lỗi. Cần phân biệt trong log giữa nguồn chưa rõ loại, lỗi mạng, kết quả không chứa MV, ứng viên bị loại, hàng chờ từ chối và player không phát được. `AutoSongVersionPatch` có code xử lý khả năng nhãn dao động giữa `OMV` và `UGC`, đồng thời tra `videoDetails.musicVideoType` trong một số trường hợp. Chưa có dữ liệu để gán nguyên nhân này cho bài cụ thể. [Tra bản Audio][auto-lookup]

## 3. Thiết kế đề xuất và các giới hạn

### Tìm MV độc lập và giữ nút tương tác

- Xây đường tra cứu độc lập với `resolveCounterpart` bằng dữ liệu cặp từ album hoặc metadata đã xác minh, sau đó thử một nguồn ứng viên YouTube Music. `AutoSongVersionPatch` cung cấp mẫu tra `WEB_REMIX` cho `next`, `player` và search lọc Songs, cùng cách xác minh bản qua album, nghệ sĩ, thời lượng và dấu hiệu live/remix. Shape kết quả tìm Video, bộ lọc Video và độ ổn định của endpoint cần xác minh riêng. Chưa có lời gọi nào được kiểm thử với dịch vụ YTM trong Phase 1. [Đường tra và tiêu chí hiện có][auto-lookup]
- YouTube thông thường có đường độc lập được tài liệu hóa là YouTube Data API v3 `search.list` và `videos.list`. Có thể dùng để lấy ứng viên và kiểm tra metadata như kênh, thời lượng. Cần cấu hình API key/quota hợp lệ và đánh giá chi phí trước khi chọn cho bản phát hành. Kết quả tìm kiếm chỉ là ứng viên. Việc đúng bản thu, phát được trong YTM với tài khoản/vùng hiện tại và trạng thái Audio/Video thực tế cần tín hiệu riêng. Với ứng viên mơ hồ, giữ nguyên bài và cho phép người dùng chọn khi có UI phù hợp. [YouTube search.list][yt-search] · [YouTube videos.list][yt-videos]
- Hook hiện có chạy khi tìm thấy pill, thay listener chạm và dùng tọa độ nửa trái. Nó chưa có đường semantic click cho TalkBack, bàn phím và điều khiển tương tự, cũng chưa bảo đảm pill được tạo, hiển thị hay nhận input khi app gốc vô hiệu hóa hoặc khi bật patch ẩn. Khảo sát bind/render của nút theo từng layout rồi ưu tiên điểm click gốc nếu xác minh được. Nếu pill không có ở một trạng thái được hỗ trợ, đánh giá một hành động patch riêng. UI có thể nhận thao tác để báo đang tra cứu hoặc lý do chưa thể chuyển, còn thao tác ghi hàng chờ cần kiểm soát riêng. [Interceptor][switch] · [Fingerprint và patch ẩn][hide]
- Phân biệt bản thu bằng cặp ID có hướng `audioId ↔ videoId` và loại nội dung đã xác minh. Giữ chế độ hiển thị, loại stream và tuyến âm thanh tai nghe/Bluetooth thành tín hiệu độc lập. `VideoInformation` hiện chỉ có ID, thời lượng và tiến độ. `isAudioOnly` trong request hoặc việc nghe chỉ có tiếng không chứng minh ID là bản `ATV`. Nếu chưa xác định loại, giữ trạng thái chưa rõ và chưa tự chọn bản đối ứng. [Player][player] · [Cách lấy loại hiện tại][resolve]

### Giữ hàng chờ, xác nhận kết quả và khôi phục tiến độ

- **Từ mã nguồn:** `switchInQueue` chỉ sửa hàng chờ ở native local mode. Nó enqueue Play Next trên queue executor, đợi tối đa 2 giây thấy ID đích ở slot kế, gửi `KEYCODE_MEDIA_NEXT` qua `AudioManager`, rồi đợi tối đa 3 giây thấy index và ID đích. Sau đó mới thử xóa nguồn. ABI đã đọc cung cấp chèn/xóa/dời, chưa có thao tác thay tại chỗ nguyên tử. Trả về thành công ở đây xác nhận điều kiện index/ID cục bộ. Việc xóa có thể thất bại mà caller vẫn nhận thành công. [Luồng chuyển][queue] · [ABI][abi]
- **Đề xuất:** Đo một giao dịch có trạng thái rõ ràng, với snapshot primary lane, queue manager, phiên player, index và định danh mục. Xác thực lại trước mỗi bước ghi. Chỉ xóa đúng đối tượng nguồn sau khi player xác nhận mục đích. Jam có định danh mục MediaSession và luồng `playHost` làm mẫu cho một đường chọn mục có đích, nếu hook đó được xác minh cho cấu hình patch mục tiêu. Chỉ hoàn tác phần chèn thuộc giao dịch. Nếu hết hạn sau khi đã gửi thao tác, coi kết quả là chưa rõ và đối chiếu lại. Deep link hiện có thể chạy sau khi hàng chờ đã đổi một phần và có thể mở ngữ cảnh phát khác. Nên giữ playback hiện tại khi chưa xác nhận được trạng thái. [Luồng chuyển][queue] · [Chọn mục Jam][jam-service] · [Xác nhận phát và seek][jam-clock]
- **Máy chủ:** `QueueCommand` và bridge ở đây xác minh kiểu lệnh native và quan sát trạng thái client. Callback thành công/thất bại của Jam hữu ích để quan sát phản hồi enqueue, nhưng chưa chứng minh server lưu phép thay, giữ thứ tự sau khi reload hay đồng bộ sang thiết bị khác. Cần đo riêng kết quả callback, queue sau refresh/restart, và queue khi mở phiên trên thiết bị khác nếu sản phẩm có đồng bộ ngữ cảnh đó. Giữ các phép thử sửa queue ngoài Jam đang hoạt động, hàng chờ remote/cast và mục offline cho đến khi hành vi được xác minh. [Codec][command] · [Callback Jam][jam-installer] · [Ticket enqueue][jam-service]
- **Tiến độ:** Chụp tiến độ cùng với ID nguồn ngay trước khi chuyển, sau đó đợi đúng ID đích, player hiện hành và thời lượng/tiến độ mới. Callback ID chạy trước `setVideoLength`, các trường volatile được cập nhật riêng, tiến độ có thể trễ khoảng một giây và `initialize` chỉ reset thời lượng/tiến độ khi dựng player. `seekTo` yêu cầu main thread, cần time/length dương, và vị trí còn tối đa 500 ms tới cuối bị đẩy sang `Integer.MAX_VALUE`. Chỉ seek một lần cho đúng phiên, giới hạn an toàn theo thời lượng đích, bỏ qua khi dữ liệu cũ hoặc timeline khác nhau. Đo riêng trường hợp MV có intro/outro khác và khi nguồn đang pause. [Trạng thái và seek][player] · [Thứ tự hook][player-patch] · [Mẫu Jam][jam-clock]

### Phối hợp AutoSongVersion, dữ liệu và worker

- **Hiện trạng:** `keepChosenVersion` ghi sentinel vào cache AutoSongVersion theo ID và xóa key ID trước đó. Nó được gọi trước khi biết việc chuyển có thành công. Cơ chế này tác động theo ID trong cache và không biểu diễn việc tạm dừng theo phiên hay lần phát. Lookup đã chạy có thể cập nhật lại cache. `queueEditLock` hiện chưa bao quanh chuyển thủ công. [Điểm gọi][switch] · [Cache và hàng chờ][auto]
- **Đề xuất:** Khi bấm Video, đăng ký trạng thái tạm đình chỉ gắn với yêu cầu, phiên hàng chờ và video ID đích trước lúc enqueue. Kiểm tra trạng thái đó ở gate, callback video ID, look-ahead và ngay trước khi các tác vụ đang chờ ghi hàng chờ. Xóa trạng thái chờ khi thao tác bị hủy hoặc được xác nhận thất bại. Sau khi quay lại Audio, cho phép AutoSongVersion ở lần phát kế tiếp đã xác nhận, kể cả khi ID lặp nhưng mục/phiên đổi. Giữ cài đặt người dùng độc lập với trạng thái tạm thời, không thay cài đặt `Don't play music videos` và không can thiệp quyền Premium. Phạm vi cần xác minh gồm các mục mà look-ahead đã thay trước khi bấm Video. [Điểm chặn hiện có][auto]
- **SQLite và nền:** Android SQLite đủ để thử lưu cặp lâu dài trong DB riêng của extension. `OfflineVideoExporter` là ví dụ truy cập SQLite có sẵn và chỉ đọc DB tải xuống. Đề xuất lưu ID hai chiều, nguồn bằng chứng, trạng thái xác minh, thời điểm cập nhật và TTL. Phân vùng kết quả phụ thuộc account/vùng, giới hạn số bản ghi và bảo đảm hai chiều nhất quán bằng transaction. Phân biệt hết hạn, thiếu bằng chứng và lỗi tạm thời. Mở DB, tra cứu, dọn dữ liệu và mạng đều chạy ngoài main thread và ngoài queue executor. Không lưu cookie, token hay stream URL. Dùng cache RAM nhỏ, một lượt tra đang chạy cho cùng key và prefetch có giới hạn cho bài hiện tại sau khi playback ổn định. Bỏ kết quả khi phiên đã đổi. Ưu tiên cache đã xác minh hoặc giữ nguyên bài khi offline, mạng tính phí hay có áp lực tài nguyên. [Ví dụ truy cập SQLite][offline]

## 4. Rủi ro và điều cần đo

| Quan sát từ mã | Tình huống cần xác minh hoặc ngăn chặn |
| --- | --- |
| `busy` là volatile, chỉ chặn đường thủ công. Cache hai chiều cập nhật bằng hai lần `put`. AutoSongVersion dùng lock riêng. | Race khi người dùng bấm nhanh, Next/Previous, thay queue, đổi tài khoản hoặc có lookup cũ. Dùng một chủ thể điều phối thao tác ghi và kiểm tra lại phiên/mục trước khi áp dụng cache hoặc sửa queue. [Switch][switch] · [AutoSongVersion][auto] |
| Enqueue/remove dùng executor riêng, còn nhiều lần đọc index và `items()` diễn ra từ worker. `await` có thể poll mỗi 100 ms và `items()` tạo mảng mới. Latch timeout 5 giây chỉ ghi log, tác vụ đã xếp hàng vẫn có thể chạy. `removePrevious` có fallback tìm ID nguồn đầu tiên trong toàn lane. | Xác minh thread affinity, snapshot nhất quán và chi phí trên hàng chờ dài. Phải giữ đúng mục khi có ID lặp, không dựa vào ID hoặc index đơn lẻ để xóa. Kiểm thử timeout với enqueue đến muộn, tự chuyển bài và các nguồn thay đổi queue đồng thời. [Queue][queue] · [Bridge snapshot][installer] |
| Media Next gửi qua `AudioManager`. Loader mạng giữ worker với connect/read timeout cho từng request. Listener pill và tác vụ có thể giữ `Context` của view. | Đo chuyển nhầm media session, độ trễ, ANR, allocation và retention khi xoay màn hình hoặc thoát player. Tránh I/O ở các hook UI, giới hạn thời gian tổng và kích thước dữ liệu, hủy tác vụ khi phiên kết thúc. Các quan sát tĩnh chưa xác nhận crash, ANR hay memory leak thực tế. [Switch và lifecycle][switch] · [HTTP][resolve] |
| Jam bọc enqueue/remove ở tên method gốc và định tuyến thao tác theo vai trò. `patch_atvLocal()` kiểm tra mode của storage, còn Jam quyết định vai trò phiên ở tầng khác. `VideoIdResolver` có thể đổi stream trong khi queue vẫn giữ ID cũ, và resolver cũng được gọi khi tải xuống. | Làm regression với các thứ tự cài patch nếu có thể, Jam tắt/host/guest, Downloads mặc định/in-app/external, spoof bật/tắt, SponsorBlock và Hide Audio/Video Toggle. Giữ đồng nhất ID queue, player, segment và bản tải xuống. Tránh dùng resolver stream để thay mục trong hàng chờ. [Bridge Jam][jam-installer] · [Định tuyến Jam][jam-ui] · [Streaming][streaming] · [SponsorBlock][sb] |

## 5. Phase 2 đề xuất

1. Chạy baseline trên APK tương thích, bắt đầu với thiết bị Android cấu hình thấp và một bản YTM ổn định có trong `COMPATIBILITY_YOUTUBE_MUSIC`. Danh sách khai báo gồm 9.15.51, 9.20.53, 9.30.53 và các target thử nghiệm 9.44.52, 9.45.51, 9.46.51, 9.47.51. Danh sách khai báo chưa chứng minh fingerprint hoặc luồng phát chạy trên từng bản. [Compatibility][compat]
2. Thu ca có MV bị bỏ sót, ca không có MV và ca trùng tiêu đề/khác bản thu. Dùng payload rút gọn đã bỏ thông tin tài khoản, ghi riêng lý do loại ứng viên và kết quả phát. Xác minh layout, khả năng bấm và ngữ nghĩa của pill ở các chế độ.
3. Đo baseline hàng chờ với ID trùng, Next/Previous trong lúc tra cứu, timeout chèn, autoplay, seek gần cuối, pause, đổi player và khôi phục sau restart. Ghi thứ tự mục, mục đang phát, thời gian bắt đầu phát, tiến độ đích, số request và tài nguyên. Xác minh Jam, Downloads, spoof và các hook dùng chung trước khi chọn cơ chế thay mục.
4. Chốt Phase 2 bằng bảng bằng chứng thiết bị và điều kiện để triển khai. Yêu cầu giữ nguyên thứ tự các mục ngoài mục được xác nhận thay, giữ playback khi thao tác lỗi, và không chuyển khi ứng viên mơ hồ. Số liệu baseline sẽ là cơ sở chọn ngưỡng độ trễ và chi phí tài nguyên.

Phase 1 không bao gồm build APK, chạy thử thiết bị, gọi dịch vụ tìm MV thực tế hoặc xác minh trạng thái server. Không có thay đổi vào mã nguồn, fingerprint, copyright, NOTICE hay giấy phép. Không có commit, merge hoặc push. Dừng tại Phase 1.

[branch]: https://github.com/Waugjw/morphe-patches/tree/feb6919601fd073200871d34c44e907cceaca76c
[compare]: https://github.com/Waugjw/morphe-patches/compare/56a2069a0ee1bae7210b249ecb41e57029e8d194...feb6919601fd073200871d34c44e907cceaca76c
[patch]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/misc/audiovideoswitch/EnableAudioVideoSwitchPatch.kt#L34
[switch]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/EnableAudioVideoSwitchPatch.java#L122
[queue]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/EnableAudioVideoSwitchPatch.java#L241
[resolve]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/EnableAudioVideoSwitchPatch.java#L420
[abi]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/misc/audiovideoswitch/QueueSwitchAbi.kt#L25
[installer]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/misc/audiovideoswitch/QueueSwitchInstaller.kt#L27
[command]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/jam/QueueCommand.java#L186
[command-test]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/test/kotlin/app/morphe/patches/music/interaction/jam/JamQueueCommandTest.kt
[auto]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/AutoSongVersionPatch.java#L147
[auto-lookup]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/AutoSongVersionPatch.java#L540
[player]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/shared/VideoInformation.java#L35
[player-patch]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/video/information/VideoInformationPatch.kt#L67
[response]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/video/playerresponse/PlayerResponseMethodHookPatch.kt#L24
[settings-patch]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/misc/settings/SettingsPatch.kt#L248
[streaming]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/spoof/requests/StreamingDataRequest.java#L350
[downloads]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/DownloadsPatch.java#L227
[offline]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/patches/OfflineVideoExporter.java#L237
[settings]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/settings/Settings.java#L284
[hide]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/layout/hide/general/HideLayoutComponentsPatch.kt#L131
[jam-installer]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/interaction/jam/JamBridgeInstaller.kt#L42
[jam-service]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/jam/JamBridgeService.java#L264
[jam-clock]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/jam/JamClock.java#L108
[jam-ui]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/extensions/music/src/main/java/app/morphe/extension/music/patches/jam/JamUI.java#L804
[sb]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/layout/sponsorblock/SponsorBlockPatch.kt#L61
[compat]: https://github.com/Waugjw/morphe-patches/blob/feb6919601fd073200871d34c44e907cceaca76c/patches/src/main/kotlin/app/morphe/patches/music/shared/Constants.kt
[yt-search]: https://developers.google.com/youtube/v3/docs/search/list
[yt-videos]: https://developers.google.com/youtube/v3/docs/videos/list

# Smart Audio/Video Switch — Phase 2/10

**Mốc làm việc** ngày 29/11/2026, checkout `Waugjw/morphe-patches` tại `feb6919601fd073200871d34c44e907cceaca76c` và tạo branch cục bộ `smart-audio-video-switch-phase-2` trong `/workspace/morphe-patches`. Phần Phase 1 ở trên ghi lại hành vi trước khi sửa.

## Thay đổi

- `AudioVideoPillHook.kt` xác định constructor của thanh gốc qua tài nguyên `audio_video_switch_toggle`. Hook thay giá trị alpha tại bộ render gốc và nối vào đoạn riêng của thanh trong listener gốc, kể cả ở bản có listener dùng chung. Patch không thêm view hay listener, không đo tọa độ bấm và không ghi trực tiếp trạng thái được chọn. Accessibility action, hình dạng, màu, bố cục RTL và trạng thái được chọn tiếp tục do view gốc quản lý.
- Nguồn xác định nội dung đủ điều kiện là `musicVideoType` từ model player response đang cấp ID cho `VideoInformation`. Chỉ `ATV` và `OMV` được áp dụng. Hook constructor player reset nội dung đang theo dõi. Các enum podcast, livestream và loại không rõ giữ xử lý gốc. Khi tắt patch, click đi theo app và lần render gốc dùng lại alpha gốc. Tùy chọn hiện có yêu cầu khởi động lại.
- Trong APK 9.15.51 đã xác minh chữ ký Google, listener của pill gọi bộ xử lý có hai nhánh. Nhánh được phép dùng cơ chế chuyển gốc. Nhánh còn lại đọc tùy chọn từ player response và gửi renderer/command của bảng mời đăng ký. Patch đọc kết quả kiểm tra quyền của app, giữ nhánh chuyển gốc khi quyền và trạng thái cho phép, và chặn nhánh quảng cáo qua đúng thao tác bấm của pill khi dùng xử lý riêng. Không đổi entitlement, cài đặt Premium, hay các hộp thoại ngoài luồng này.
- Fallback dùng một nguồn tìm kiếm Morphe sẵn có. Hướng tìm lấy từ loại bản thu và trạng thái được chọn của thanh gốc. Xác minh sơ bộ `playabilityStatus` và ID của bản đối ứng trước khi gửi lệnh hàng chờ. Kết quả thiếu, lỗi mạng hoặc trạng thái không phát được có thông báo ngắn tiếng Anh hoặc tiếng Việt. Đã bỏ fallback deep link nên thao tác thất bại không tự mở Mix, playlist hay watch page khác. `resolveCounterpart` là điểm tích hợp cho bước tìm kiếm kế tiếp.
- Một yêu cầu fallback chạy tại một thời điểm. Đường gốc bỏ qua lần bấm lặp trong 500 ms với cùng bài. Công việc mạng và tra offline chạy ở worker. Trước enqueue và Next, kiểm tra lại phiên bài, queue manager và đúng đối tượng mục nguồn. Chỉ thử xóa mục nguồn sau khi queue và ID từ player xác nhận đích. Không giữ Activity hoặc View trong tác vụ. AutoSongVersion dùng cùng lock sửa queue và bỏ qua ID đích trong lúc thao tác tay đang diễn ra. Kết quả lookup đến muộn được kiểm tra lại trước khi ghi cache hoặc thay bài.

## Giới hạn và kiểm thử thiết bị

- Hook chỉ tác động lên pill mà app tạo và render. Nếu app hoặc patch ẩn layout đã ẩn cả thanh thì thao tác vẫn không hiện. Với OMV đang ở chế độ chỉ tiếng, patch giữ đường đổi chế độ gốc khi được phép. Fallback đổi ID giữ nguyên bài nếu đích yêu cầu hiển thị hình của chính OMV đó.
- Kiểm tra `playabilityStatus` dùng client tìm kiếm Morphe hiện có. Kết quả tải stream theo tài khoản, vùng, trạng thái app và phiên thiết bị vẫn cần xác nhận. Proxy môi trường từ chối kết nối tới `music.youtube.com` khi thử một video công khai, nên chưa có kết quả xác minh dịch vụ trong môi trường build.
- Fallback chỉ dùng hàng chờ local và bỏ qua mục tải xuống nhận diện được cùng phiên có Jam mirror. Nếu native đã nhận lệnh chèn mà bài đổi hoặc chờ xác nhận quá hạn, mục vừa chèn có thể còn trong hàng chờ. Cơ chế Play Next gửi phím media vẫn cần đo race với thao tác ngoài app. Cơ chế thay hàng chờ nâng cao và khôi phục vị trí phát thuộc phase sau.
- Chưa chạy trên thiết bị Android. Những ca cần chạy trên điện thoại gồm bài có/không có MV, cả hai hướng chuyển, bấm liên tục trong khi tải, Next trong lúc tìm, thu nhỏ/mở lại, tái tạo player, bật/tắt kèm khởi động lại, TalkBack, RTL, hai chế độ giao diện và AutoSongVersion bật/tắt. Cần xem log crash/ANR và đo giữ view/Activity, RAM, CPU trên Android 13 cấu hình thấp.

## Kết quả kiểm thử và bàn giao

| Kiểm thử | Kết quả |
| --- | --- |
| `EnableAudioVideoSwitchPatchTest` | 8/8 qua. Bao gồm bật/tắt, độ sáng khi stock làm mờ, nhánh chuyển gốc, bấm liên tục, đổi bài/tái tạo player, lọc podcast/livestream, từ chối response không phát được và ngăn ghi vào mục trùng ID. |
| `JamQueueCommandTest` | 1/1 qua. Codec tiếp tục nhận lệnh một mục online và từ chối mục playlist/tải xuống hoặc payload lỗi. |
| `AudioVideoPillApkTest` | Áp patch và xác minh DEX bằng `dexdump`/D8 trên APK YTM 9.15.51 với Hide layout components, và 9.47.51 với Hide layout components và Jam. Kiểm tra này xác nhận mã và tài nguyên patch được ghi, chưa kiểm tra chạy app. Các target còn lại chưa chạy kiểm tra áp patch đầy đủ. |
| Tài nguyên chuỗi | `:patches:checkStringResources` qua với 247.878 chuỗi. |
| Diff và bundle | `git diff --check`, `animalsnifferMain` và `:patches:buildAndroid` qua. Bundle đã kiểm tra ZIP, DEX và extension Music nhúng bên trong. |

**Bundle thử nghiệm** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-2.mpp`, 19.397.527 byte, phiên bản 2.4.0. Bundle build cục bộ chưa ký chính thức.

**SHA-256** `91a966e210241a0560b37b014646138b1075f413df1da38aa353bcd04995db5a`.

Build dùng Gradle 9.9.1, JDK 21 và Android SDK 36. Các phụ thuộc Morphe hạn chế truy cập qua GitHub Packages được resolve từ mã nguồn cùng phiên bản bằng Gradle composite build cục bộ. Không cần chỉnh cấu hình build được theo dõi trong repository.

Dừng ở Phase 2. Không push lên upstream, không merge.

# Phase 2 — Hotfix 01

## Tái hiện và nguyên nhân

Báo lỗi từ Samsung SM-A035F chạy Android 13, YTM 9.30.53, Manager 2.9.0-dev.1 và Patcher 2.6.0. Tệp cài đặt Manager cung cấp đúng 63 patch đã chọn và hai tùy chọn Custom branding. Tệp không cung cấp versionCode hoặc SHA-256 của APK trên thiết bị.

Đã kiểm tra chữ ký Google của ba APK arm64-v8a bằng `apksigner`. APK 9.30.53 dùng để tái hiện có versionCode `93053240` và SHA-256 `1fe8d535ae445265c7250ed76a24c340e1dc89f2ab5d265f755800fe23ad334e`. Bundle 2.4.0 tái hiện đúng lỗi và stack trace với Patcher 2.6.0, đủ 63 patch và tùy chọn đã xuất.

| APK gốc | Dispatcher | Kiểm tra quyền và nhánh kết quả |
| --- | --- | --- |
| 9.15.51, `91551240` | `Lnjz;->e()V` | Gọi kiểm tra quyền riêng của dispatcher bằng `invoke-direct`. Giá trị đúng dẫn đến cập nhật chế độ phát, giá trị sai dẫn đến đọc lựa chọn quảng cáo từ player response. |
| 9.30.53, `93053240` | `Lnkr;->d()V` | Gọi `Lnkr;->g()Z` bằng `invoke-direct` ở đầu mã gốc. Sau khi áp Crossfade, dispatcher mở đầu bằng `invoke-static CrossfadePatch.shouldBlockVideoToggle`, theo sau bởi nhánh thoát sớm. Lệnh `invoke-direct` gốc chuyển xuống instruction thứ sáu. |
| 9.47.51, `94751240` | `Lhvf;->d()V` | Gọi `Lhvf;->g()Z` bằng `invoke-direct` ở mã gốc, với cùng hai nhánh như các bản cũ. Listener có thể chia sẻ với các view khác. |

Bundle 2.4.0 chỉ nhìn instruction đầu của dispatcher và yêu cầu nó là `invoke-direct` đến hàm Boolean không tham số của chính dispatcher. Crossfade đã sửa dispatcher trước khi Audio/Video đọc được nó. Lỗi có thể xảy ra trên APK gốc đã xác minh khi hai patch được áp cùng nhau theo thứ tự đó.

## Sửa đổi

- Nhận diện lời gọi kiểm tra quyền từ receiver thật của dispatcher và lần theo giá trị Boolean đến hai nhánh. Nhánh được phép phải ghi chế độ phát gốc, còn nhánh bị từ chối phải đi qua dữ liệu mời đăng ký của dispatcher. Chấp nhận biến thể gọi trực tiếp, virtual, range, đổi register và chiều rẽ nhánh đã được kiểm tra.
- Nhận diện đoạn thoát sớm của Crossfade qua đúng API `shouldBlockVideoToggle`, đối chiếu register và đích nhảy rồi tiếp tục tìm kiểm tra quyền gốc. Cấu trúc chưa được nhận diện sẽ báo lỗi trước khi hook Audio/Video sửa bytecode.
- Đường chuyển gốc giữ đoạn chặn Crossfade. Đường fallback đọc trạng thái Crossfade trước khi gửi yêu cầu Video và kiểm tra lại trước khi sửa hàng chờ. Quy tắc này không gọi đoạn đổi chế độ của Crossfade từ worker và không lưu dispatcher trong tác vụ. Bản Video độc lập vẫn dùng kiểm tra khả năng phát và đường hàng chờ Phase 2.


## Kiểm thử Hotfix 01 và bàn giao

| Kiểm thử | Kết quả |
| --- | --- |
| YTM 9.15.51 | Bundle 2.4.1 áp được và qua xác minh DEX bằng Patcher 2.6.0 với Audio/Video, Hide layout components và Jam. |
| YTM 9.30.53 | Chính bundle 2.4.1 áp thành công toàn bộ 63 patch và hai tùy chọn từ tệp Manager. Patcher 2.6.0 xác minh 11 DEX bằng Android SDK. |
| YTM 9.47.51 | Bundle 2.4.1 áp được và qua xác minh DEX bằng Patcher 2.6.0 với Audio/Video, Hide layout components và Jam. |
| JVM | 8/8 ca runtime Audio/Video, 5/5 ca nhận diện access check và 1/1 ca codec Jam qua. |
| Bộ regression Jam trên 9.30.53 | 6/7 ca qua. Ca `queue ABI rejects ambiguous constructors` kỳ vọng từ chối constructor giả, nhưng resolver vẫn trả về constructor chính. Đã tái hiện cùng lỗi với bundle Phase 2 2.4.0 trên cùng APK và bộ kiểm thử. |
| Diff và bundle | `git diff --check`, `animalsnifferMain`, `:patches:buildAndroid` và kiểm tra ZIP qua. |

**Bundle 2.4.1 chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-2-Hotfix-01.mpp` (19.412.481 byte).

**SHA-256** `b120ff48413bd1dbdc271b1c244cc9babf3d45a06a810d766da21e20a81c2e7c`.

Xác minh trên máy build, chưa chạy lại trên Samsung. Nhánh `smart-audio-video-switch-phase-2` vẫn cục bộ. Dừng tại Hotfix 01 của Phase 2.


# Nâng nền Morphe dev

Đã chuyển Smart Audio/Video Switch Phase 2 và Hotfix 01 sang Morphe Patches `v2.5.0-dev.4` (`410b9714e70b39bb53605b7f7c92914bcf25245a`), bản dev mới nhất được phát hành tại thời điểm kiểm tra. Bundle lấy các patch YouTube theo bản dev chính thức. Mã nguồn nằm ở nhánh cục bộ `smart-audio-video-switch-dev` trong `/workspace/morphe-dev/morphe-patches`. [Bản phát hành Morphe](https://github.com/MorpheApp/morphe-patches/releases/tag/v2.5.0-dev.4)

Build dùng Patcher 2.6.0 và patches library 2.3.1. Bundle bàn giao đã áp đủ 63 patch cùng hai tùy chọn Custom branding từ tệp Manager trên YTM 9.30.53 và qua xác minh DEX. Đã áp và xác minh DEX trên YTM 9.15.51 và 9.47.52 với Audio/Video, Hide layout components và Jam. Cả 14 ca JVM liên quan đều qua. Chưa chạy trên điện thoại.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Morphe-2.5.0-dev.4.mpp`.

**SHA-256** `258e424a80046c017511002199992d91234f1feabc2ed24a432feb5f16bdd0dc`.

# Phase 2 — Hotfix VerifyError

## Nguyên nhân và bản sửa

- Tái hiện đúng lỗi Android 13 trong `classes7.dex` trên APK gốc YouTube Music 9.30.53, versionCode `93053240`, sau khi áp bundle cũ với đủ 63 patch và hai tùy chọn từ Manager. ART từ chối `bcpn.patch_atvSetTrackInfo(aqdn, java.lang.String)` ở `0x19` vì đối số thứ hai của `setCurrentTrack(String, String)` có kiểu `Object`.
- Trong bridge cũ, `v0` lần lượt chứa response, details, enum, giá trị rỗng hoặc tên enum. Nhiều nhánh `if-eqz` hội tụ tại lời gọi báo trạng thái. ART hợp nhất kiểu của các giá trị tham chiếu tại điểm này thành `Object`.
- Bridge mới cấp thêm một thanh ghi local. `v0` giữ các giá trị trung gian. `v1` khởi tạo bằng `null` và chỉ được ghi lại bởi `move-result-object` ngay sau `Enum.name()Ljava/lang/String;`. Tại điểm hội tụ, `v1` luôn có kiểu chuỗi hoặc null. Chữ ký bridge giữ nguyên và không cần `CHECK_CAST`. Caller vẫn lấy video ID từ lời gọi trả về `String` và truyền nguyên giá trị đó vào bridge.
- Đã rà DEX sinh ra của hai helper đi kèm. `patch_atvCanSwitchNatively()Z` dùng `move-result` và trả Boolean. `patch_atvHandlePillClick()Z` trả Boolean trên cả hai nhánh và truyền tham chiếu dispatcher vào vị trí tham số tương ứng. Hai helper không có điểm hội tụ kiểu tham chiếu như bridge.

## Xác minh và bàn giao

| Kiểm tra | Kết quả |
| --- | --- |
| YouTube Music 9.30.53, 63 patch | Patcher 2.6.0 áp thành công. Kiểm tra cả 11 DEX, bao gồm DEX nguyên bản không đổi. ART 33.10 Android 13 trên máy build tái hiện đúng lỗi `[0x19]` với bundle cũ và hoàn tất xác minh bundle mới với chế độ dừng khi gặp lỗi verifier nghiêm trọng. `oatdump` ghi nhận lớp `bcpn` ở trạng thái `VerifiedNeedsAccessChecks`. |
| YouTube Music 9.15.51, 9.47.51 và 9.47.52 | Áp bundle mới với Audio/Video, Hide layout components và Jam. Bộ DEX của từng bản hoàn tất cùng bước xác minh ART. |
| Hồi quy JVM và bytecode | 15/15 ca liên quan qua, gồm 8 ca Audio/Video, 5 ca nhận diện access check, 1 ca codec Jam và 1 ca áp APK thật với Jam. Ca áp APK phân tích hai kiểu thanh ghi tại đúng lời gọi `setCurrentTrack` trong DEX sinh ra. |
| Build và bundle | `:patches:buildAndroid`, kiểm tra ZIP và `git diff --check` qua. Bundle build cục bộ chưa ký, dựa trên Morphe `2.5.0-dev.4`, với tên hiển thị riêng cho VerifyError Hotfix. |

**Bundle** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Morphe-2.5.0-dev.4-VerifyError-Hotfix.mpp` (19.875.809 byte).

**SHA-256** `b3af96cd12b2e5a222d2a3f8ca7152ed82144e4ca4085773904642556292bdaa`.

Chưa cài hoặc mở APK đã vá trên Samsung SM-A035F. Khả năng khởi tạo màn hình player và chuyển Audio/Video trong phiên phát thực tế vẫn cần xác nhận trên thiết bị. Bản sửa giữ phạm vi Phase 2 và chỉ thay bridge cùng ca kiểm thử tương ứng.

# Smart Audio/Video Switch — Phase 3/10

## Giao diện gốc và trạng thái phát

- Trên APK 9.30.53, `Lnln.j(Z)V` chọn alpha của toàn thanh ở đường cũ. Khi cờ `45762151` bật, method bỏ qua `setAlpha` và đưa trạng thái khả dụng sang view. `AudioVideoSwitcherToggleView.g(Z)V` đặt drawable và tint riêng cho từng icon. Hàm chọn tint `m(Z)` dùng `ytTextDisabled` cho cả hai icon khi trạng thái khả dụng là sai. Đây là đường render Phase 2 còn bỏ sót.
- Trong controller và view đã rà, không có lệnh đặt `enabled` hoặc `clickable` để làm mờ icon. View gốc dùng drawable dạng viền/đặc, thanh chỉ báo và màu theo chủ đề. Controller có các lệnh đổi visibility của thanh. Phase 3 giữ hành vi visibility và alpha của view cha, chỉ sửa alpha và điều kiện chọn tint tại đúng thanh. Khi phù hợp, app dùng `ytTextPrimary` và `ytTextSecondary` của chủ đề. Khi tắt patch hoặc không đủ điều kiện, app dùng giá trị gốc.
- Renderer vẫn giữ drawable và trạng thái Audio/Video thực tế. Khi metadata bài hoặc player thay đổi, một lần cập nhật được gộp trên UI thread để áp lại alpha và tint gốc khi cần. View được lưu bằng khóa yếu. Bridge nhận metadata sau khi ID và thời lượng của cùng model đã được công bố. Ngoài ATV và OMV, patch nhận diện hai loại nhạc mà DEX 9.30.53 xác nhận là `OFFICIAL_SOURCE_MUSIC` và `UGC`. Podcast, livestream và metadata không rõ giữ hành vi gốc.
- Crossfade vẫn giữ chốt an toàn Video của Phase 2, cả trong đường native và trước khi sửa hàng chờ bằng fallback. AutoSongVersion vẫn dùng cơ chế khóa sửa hàng chờ sẵn có. Jam vẫn giữ giới hạn phiên mirror và hàng chờ local.

## Nguồn và cách chọn

- Ưu tiên chuyển gốc nếu app cho phép. Fallback đọc cặp Audio/Video gắn trực tiếp với đúng ID đang phát từ `playlistPanelVideoWrapperRenderer` của YouTube Music `/next`, hoặc dùng liên kết bài trong album theo decoder đã có của Morphe. Guest response có thể không cung cấp cặp. Nguồn Morphe tiếp tục dùng đường `ANDROID_MUSIC /search`. Hai nguồn độc lập dùng YouTube Music `WEB_REMIX /search` và YouTube thường `WEB /search`. Cả hai chỉ lấy metadata. Cấu trúc request/response được đối chiếu với mã sẵn có trong Morphe và các client mã nguồn mở. [YouTube.js Music](https://github.com/LuanRT/YouTube.js/blob/main/src/core/clients/Music.ts) · [YouTube.js wrapper](https://github.com/LuanRT/YouTube.js/blob/main/src/parser/classes/PlaylistPanelVideoWrapper.ts) · [Mô hình wrapper và điều kiện guest](https://github.com/ZemerTeam/zemer-app/blob/main/innertube/src/main/kotlin/com/metrolist/innertube/models/PlaylistPanelVideoWrapperRenderer.kt)
- Đối chiếu tên bằng Unicode NFKC, bỏ dấu câu và nhãn trình bày nhận diện được, rồi xác nhận nghệ sĩ chính, nghệ sĩ kết hợp, ID, album và kênh nếu có. Tên giống nhau không đủ để chọn. Với bản cover, remix, live và các biến thể khác, yêu cầu metadata đủ để nhận diện cùng bản thu. Xếp MV chính thức trước video nhạc chính thức và video có bằng chứng về bản thu. MV chính thức nhận diện từ OMV hoặc bằng chứng nghệ sĩ/kênh cùng nhãn rõ ràng. Video thường phải có thời lượng và lệch tối đa 5.000 ms ở bước xác minh cuối. Ưu tiên bản ATV đúng album cho chiều Video → Audio.
- Video từ mọi nguồn phải qua kiểm tra `/player` của YouTube Music, trạng thái `OK`, đúng ID và không phải live hoặc sắp phát. Có thể thử ứng viên kế tiếp. Giới hạn 36 ID, 8 request và tối đa 4 lần gọi kiểm tra playback/metadata player. Có connect timeout 1,5 giây, read timeout 2 giây và ngân sách tìm kiếm 13 giây. Không lấy media hay dùng truy cập Premium giả. Khi quá hạn, thiếu bằng chứng hoặc bài đã đổi, worker dừng hoặc bỏ kết quả. Queue chỉ nhận lệnh sau kiểm tra yêu cầu hiện hành, ID, mục nguồn và trạng thái Crossfade/Jam.

## Ba bài được báo lỗi

| Bài | Dữ liệu công khai đối chiếu |
| --- | --- |
| 勇气 — 棉子 | YouTube có bản audio tự động của nhà phân phối. Chưa xác nhận một MV chính thức phát được trong Music. [Bản phát hành audio](https://www.youtube.com/watch?v=nQsrBHdPHq0) |
| 多情种 — 司夏 | Kênh công khai của 司夏 trên Bilibili ghi đây là bản do 司夏 hát lại từ bản gốc 胡杨林. Chưa xác nhận bản video đúng bản thu trên YouTube Music. [Video của 司夏](https://www.bilibili.com/video/BV1M7411g7pb/) |
| 下辈子还要和你成个家 — 彤大王 | YouTube có bản audio tự động, với tên phát hành chứa `女生版`. Chưa xác nhận MV chính thức phát được trong Music. [Bản phát hành audio](https://www.youtube.com/watch?v=obz5QCSHsRA) |

Đã dùng ba tên bài và nghệ sĩ trong các ca fixture. Proxy môi trường trả HTTP 403 cho kết nối đến cả hai host YouTube, nên chưa thực hiện được request InnerTube trực tiếp từ APK. Kết quả công khai ở trên chỉ xác minh thông tin phát hành hoặc phiên bản, chưa xác minh khả năng phát trong tài khoản hoặc khu vực của người dùng.

## Kiểm tra APK và artifact

| APK YouTube Music | Cấu hình | Kết quả DEX |
| --- | --- | --- |
| 9.15.51 (`91551240`) | Audio/Video, Hide layout components, Jam | SDK và ART Android 13 qua với 10 DEX. |
| 9.30.53 (`93053240`) | Đủ 63 patch và hai tùy chọn từ Manager, gồm Crossfade và Jam | SDK và ART Android 13 qua với 11 DEX. |
| 9.47.51 (`94751240`) | Audio/Video, Hide layout components, Jam | SDK và ART Android 13 qua với 10 DEX. |
| 9.47.52 (`94752240`) | Audio/Video, Hide layout components, Jam | SDK và ART Android 13 qua với 10 DEX. |

Tất cả kiểm tra APK dùng chính bundle bàn giao, Patcher 2.6.0 và ART 33.10 ở chế độ dừng khi có lỗi verifier nghiêm trọng. DEX gốc không thay đổi được bổ sung khi Patcher chỉ trả DEX đã sửa. `:patches:buildAndroid`, kiểm tra ZIP và `:patches:checkStringResources` (241.757 chuỗi) qua.

- Đã rà các bridge chèn vào DEX trên cả bốn APK. `patch_atvSetTrackInfo` giữ `v1` làm đối số chuỗi hoặc null, và hai bridge xử lý quyền/bấm nút vẫn trả Boolean. Bridge render đọc cờ lựa chọn Boolean rồi gọi renderer icon gốc. Trên 9.30.53, `oatdump` ghi nhận lớp `bcpn` ở trạng thái `VerifiedNeedsAccessChecks`. Cả bốn lần áp patch không gặp lỗi access check.
- **26/26** ca Audio/Video, tìm kiếm, access check, codec Jam và áp APK thật qua. Bao gồm MV lâu hơn audio, MV thiếu OMV, biên đúng 5.000 ms và vượt 1 ms, tên trùng khác nghệ sĩ, biến thể bản thu, metadata thiếu, lỗi mạng/API, đổi bài, bấm lặp, alpha/tint và settings. Ca áp APK kiểm tra interface của renderer và kiểu của hai đối số tại lời gọi `setCurrentTrack` bằng dexlib.
- Bộ hồi quy Jam riêng qua **6/7** ca. Ca `queue ABI rejects ambiguous constructors` vẫn thất bại như đã ghi ở Phase 2. SHA-256 của `JamABIKt.class` trùng giữa bundle VerifyError Hotfix và Phase 3, xác nhận bộ phân giải này giữ nguyên.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Morphe-2.5.0-dev.4.mpp` (19.893.623 byte).

**SHA-256** `5ca19352d3b7792a42c008db89f9285c00e2e3b77071696631a623dc87b193d6`.

Chưa cài APK trên Samsung SM-A035F. Cần đối chiếu màu thực tế trên giao diện sáng/tối, TalkBack và RTL, thời gian tìm trên mạng di động, playback thực tế của ba bài và phiên dùng đồng thời AutoSongVersion hoặc Jam. Dừng ở Phase 3. Mọi thay đổi nằm trong workspace cục bộ.

# Phase 3 — Hotfix 02

## Báo cáo thiết bị và nguyên nhân xâu chuỗi từ mã

Samsung SM-A035F chạy Android 13 và YouTube Music 9.30.53 đã hiển thị thanh chuyển đúng. Một số bài đổi được. `山茶花读不懂白玫瑰 — Lil笑笑` hiện toast từ `Status.API_ERROR`. Phase 3 gộp phản hồi HTTP ngoài 200 và lỗi JSON/schema vào trạng thái đó. Mã cũ cũng có thể kết thúc trước khi gọi cả ba nguồn search nếu thiếu metadata từ `/next` và `/player`. Log được báo chưa cung cấp HTTP status hay endpoint thất bại, nên nguyên nhân cụ thể của ca trên điện thoại vẫn chưa xác định.

## Thay đổi

- Dùng hai accessor tên bài và nghệ sĩ từ ABI hàng chờ gốc đã xác định qua luồng now-playing của Jam. Bridge Audio/Video hoạt động độc lập với việc bật Jam. Đọc trên queue executor trong tối đa 300 ms và kiểm tra trước/sau bằng đúng video ID, đối tượng mục nguồn và yêu cầu chuyển hiện hành. Nếu phiên bản không resolve được accessor, tìm kiếm dùng các đường metadata mạng sẵn có. Đã đối chiếu oEmbed của bản cũ. Hotfix dùng metadata hàng chờ làm đường dự phòng và giữ giới hạn request hiện tại.
- Khi metadata native đủ, có thể tìm mà không cần gọi `/player` cho ID nguồn. Kết quả search có đúng ID đang phát có thể bổ sung liên kết nghệ sĩ/kênh nếu tên và phiên bản nhất quán. Các nguồn còn lại tiếp tục trong ngân sách khi một nguồn lỗi.
- Tách ứng viên có thể xác minh khỏi ứng viên đủ điều kiện phát. Ứng viên thiếu title, owner, type hoặc nhãn có thể được probe giới hạn. Audio cần ATV ở `/player`. MV có bằng chứng loại chính thức hoặc tín hiệu trình bày và nghệ sĩ đã liên kết được có thể dài hơn; video thường cần thời lượng xác minh và lệch tối đa 5.000 ms. Bản có nhãn phiên bản cần cùng bản thu và album xác thực được qua ID hoặc tên album nhất quán khi thiếu ID. Topic, VEVO và kênh chính thức cần liên kết qua ID nghệ sĩ có cấu trúc hoặc ID kênh đã đối chiếu, hậu tố chỉ dùng chuẩn hóa. Metadata người biểu diễn mâu thuẫn làm ứng viên bị loại.
- Giữ tối đa 8 request và 13 giây danh nghĩa. Có thời gian dành riêng cho các nguồn độc lập sau và cho xác minh cuối. Mỗi request có hạn 2 giây, giai đoạn metadata nguồn có hạn 3 giây và discovery có hạn 8 giây. `/player` tra metadata nguồn không trừ bộ đếm tối đa 4 lượt candidate. Nếu dùng cả hai request metadata và cả ba nguồn thì trần 8 request vẫn còn 3 lượt xác minh. Cấu hình client Android giữ nguyên. Web dùng cách định phiên bản theo ngày của AutoSongVersion và dùng phiên bản tĩnh đã có của Morphe khi đồng hồ lùi quá mốc đó.
- Phân biệt HTTP, JSON/schema, timeout, lỗi mạng, thiếu metadata, không có kết quả, không phát được, hết ngân sách và đổi bài. Debug Log `SmartAVSwitch` có operation ID, metadata rút gọn, nguồn, HTTP status, exception class, thời gian, số ứng viên, lý do loại, ngân sách và kết quả queue. Log không in URL, nội dung response hay header.
- Queue chỉ xác nhận thành công khi gọi được lệnh xóa mục nguồn và snapshot xác nhận mục nguồn cụ thể đã biến mất, đồng thời mục đích vẫn phát. Mapping chỉ được ghi sau xác nhận. Không thêm cơ chế tự phục hồi queue. Giữ render Audio/Video và chốt Crossfade của Phase 3.

Proxy Cloud trả HTTP 403 ở bước CONNECT tới cả hai host YouTube. Lần chạy đó chưa có HTTP status từ endpoint, không suy ra nguyên nhân trên điện thoại.

## Kiểm thử và bàn giao

- **34/34** ca liên quan qua. Gồm 17 ca tìm kiếm, 10 ca runtime Audio/Video và queue, 5 ca access check, 1 ca áp APK với Jam và 1 ca codec Jam. Fixture tiếng Trung mô phỏng dùng metadata native đúng ID khi `/next` lỗi, bỏ lượt `/player` của nguồn và tiếp tục sau khi nguồn search đầu timeout. Ca ID cũ xác nhận metadata nguồn không được dùng nhầm.
- Áp chính bundle Hotfix 02 với Patcher 2.6.0. ART 33.10 Android 13 qua trên 9.15.51, 9.47.51 và 9.47.52 với Audio/Video, Hide layout components và Jam. Cả 11 DEX của 9.30.53 với đủ 63 patch qua SDK dexdump/D8 và ART. Đã đối chiếu hai accessor tên/nghệ sĩ chèn vào DEX trên cả bốn phiên bản.
- `:patches:buildAndroid`, `:patches:checkStringResources` (241.761 chuỗi) và kiểm tra ZIP qua. Chưa chạy Hotfix 02 trên điện thoại, nên chưa xác nhận bài được báo chuyển thành công hay endpoint nào đã lỗi trên Samsung.

**Bundle** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-02.mpp` (19.900.090 byte, Morphe `2.5.0-dev.4`, build chưa ký).

**SHA-256** `d06acbdfe74fae1b76e6ca6128c500ce771558a171254864691a6a66fafd0926`.

**Git diff cho review** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-02.diff`, so với snapshot Phase 3 trước hotfix và không chứa dữ liệu xác thực.

# Phase 3 — Hotfix 03

## Bằng chứng và nguyên nhân

Logcat của `99次我爱他 — 很美味` trên Android 13 ghi nguồn `2R6z2-Mw-Yo`, ATV, 188.000 ms. NEXT, MORPHE, MUSIC và YOUTUBE đều trả HTTP 200. MORPHE báo `JSONException`/`SCHEMA_ERROR`. MUSIC và YOUTUBE trả lần lượt 13 và 12 ứng viên. Có 13 dòng loại do rank và không có request PLAYER cho ứng viên, dù chỉ dùng 4/8 request trong khoảng 1,65 giây.

Mã Hotfix 02 có thể coi tên uploader là tên nghệ sĩ và loại trước khi kiểm tra PLAYER. Mã đó cũng có thể dùng badge/kênh chung để hòa giải hai artist ID tường minh khác nhau. Lỗi schema ở một nguồn có thể quyết định kết quả cuối dù các nguồn khác trả kết quả hợp lệ. Log thiết bị chưa có đủ metadata từng ứng viên hoặc chi tiết phản hồi HTTP 200 của MORPHE để xác định chính xác ứng viên nào bị loại vì lý do nào, hay nguyên nhân của `JSONException`.

## Thay đổi

- Tách tên/ID kênh phát hành khỏi credits nghệ sĩ có cấu trúc. Kênh khác tên nghệ sĩ làm liên kết ở trạng thái chưa rõ. Ứng viên có tiêu đề, loại hoặc thời lượng phù hợp vẫn có thể đến PLAYER trong ngân sách. Hai artist ID có cấu trúc khác nhau là mâu thuẫn kể cả khi tên và kênh có badge giống nhau. Chỉ phát khi đủ bằng chứng về bài, phiên bản và nghệ sĩ. Giữ ưu tiên MV chính thức và ngưỡng 5.000 ms cho video thường.
- Xếp lượt PLAYER theo tier và chất lượng bằng chứng, bỏ suất cuối cố định cho ứng viên yếu. Nếu còn thiếu kết quả và có ít nhất một nguồn trả hợp lệ, phân biệt `PARTIAL_NO_MATCH` với `NO_MATCH` và lỗi toàn bộ. Một kết quả đã xác minh có thể thành công dù một nguồn khác lỗi.
- Tách `RESPONSE_TOO_LARGE`, `INVALID_JSON` và `SCHEMA_ERROR`. Log số byte thực đọc, MIME đã lọc và loại lỗi, cùng metadata ứng viên, trạng thái liên kết và lý do ở từng bước. Giữ trần phản hồi 1 MiB, 8 request và 13 giây danh nghĩa. Đã đối chiếu Android Music 7.27.52 dùng `Requester` và endpoint Morphe hiện có với đường `WEB_REMIX` của AutoSongVersion. Giữ client hiện tại vì HTTP 200 chưa xác định lỗi nằm ở phiên bản client.
- Giữ nguyên render, thao tác queue và chốt Crossfade của Hotfix 02. Thay đổi phần giao diện người dùng chỉ gồm thông báo riêng cho kết quả tìm kiếm một phần thất bại.

Proxy Cloud trả 403 ở bước CONNECT tới cả hai host YouTube, nên chưa xác minh được endpoint hoặc bài thực tế trên Samsung. Fixture dùng ID, nghệ sĩ và thời lượng được báo cùng metadata ứng viên giả lập.

## Kiểm thử và bàn giao

- **41/41** ca liên quan qua. Gồm 24 ca tìm kiếm/đọc phản hồi, 10 ca runtime Audio/Video và queue, 5 ca access check, 1 ca áp APK với Jam và 1 ca codec Jam. Fixture `99次我爱他` kiểm tra ứng viên do kênh phát hành đăng vẫn đến PLAYER dù MORPHE báo lỗi schema. Chỉ chọn khi có bằng chứng nghệ sĩ. Ca khác kiểm tra hai ID mâu thuẫn cùng publisher, suất xác minh cuối, kết quả một phần, giới hạn phản hồi và phân loại JSON/schema. Biên lệch 5.000 ms tiếp tục được kiểm tra.
- Bundle Hotfix 03 qua ART 33.10 Android 13 với 10 DEX mỗi bản trên 9.15.51, 9.47.51 và 9.47.52, dùng Audio/Video, Hide layout components và Jam. YouTube Music 9.30.53 với đủ 63 patch qua SDK dexdump/D8, kiểm tra phân cấp lớp và ART trên cả 11 DEX.
- `:patches:buildAndroid`, `:patches:checkStringResources` (241.763 chuỗi) và kiểm tra ZIP qua.

**Bundle** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-03.mpp` (19.901.973 byte, Morphe `2.5.0-dev.4`, build chưa ký).

**SHA-256** `76e07f368b39ace59ebf504b15075948ef3027c591b22d2852269ed83bba841b`.

**Git diff cho review** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-03.diff`, so với Hotfix 02 và đã kiểm tra bằng `git apply --check`.

# Phase 3 — Hotfix 04

## Bằng chứng thiết bị

`归寻 — 等什么君`, nguồn `CIok9-6s6ks`, 195.000 ms, bản thường. MORPHE trả HTTP 200 và chạm trần ở byte 1.048.577. MUSIC và YOUTUBE trả lần lượt 13 và 12 ứng viên. Nhật ký ghi 18 lượt loại, gồm 11 khác tiêu đề, 5 sai loại media và 2 khác phiên bản. Bốn video ID cần đối chiếu là `cq9hEYcYI4E` (195.000 ms), `7XgFvaa5NEA` (196.000 ms), `ScRbB7ovaFY` (193.000 ms) và `WvHKbpywdbg` (193.000 ms). Chưa biết metadata PLAYER hoặc liên kết nghệ sĩ thật của bốn ID này.

## Thay đổi

- Giản thể/phồn thể, Pinyin, phần song ngữ có dấu phân cách hoặc ngoặc và chú thích Vietsub, lời nhạc, phụ đề hoặc MV chỉ giúp đưa ứng viên vào hàng xác minh. Dùng ICU sẵn có để đối chiếu dạng chữ và Pinyin trên Android hỗ trợ. So toàn bộ dạng tiêu đề đã tách hoặc toàn bộ cách đọc, không dò tùy ý một mẩu tiêu đề trong chuỗi.
- Ứng viên chỉ khớp qua tín hiệu tiêu đề được xếp sau các ứng viên có bằng chứng mạnh hơn. PLAYER phải xác nhận tiêu đề và phiên bản theo tiêu chí hiện có. Bằng chứng nghệ sĩ, loại media, phiên bản và ngưỡng 5.000 ms vẫn áp dụng. Khi cùng video ID có một dòng tiêu đề khớp nghiêm ngặt và một dòng có chú thích, ưu tiên dòng khớp nghiêm ngặt khi credits và phiên bản không mâu thuẫn.
- Không thêm lời gọi API. Giữ trần 8 request, 13 giây danh nghĩa, 4 lượt PLAYER cho ứng viên và tối đa 1 MiB cho phản hồi. MORPHE vẫn có thể báo vượt trần và các nguồn còn lại vẫn được dùng trong ngân sách. UI, Crossfade và queue giữ nguyên.

Fixture dùng bốn ID, thời lượng và thông tin nguồn được báo. Tiêu đề search, phản hồi PLAYER và credits trong fixture là dữ liệu giả lập. Chưa xác minh video nào là bản phù hợp trên Samsung.

## Kiểm thử và bàn giao

- 44/44 ca liên quan qua, gồm 27 ca tìm kiếm, 10 ca runtime Audio/Video và queue, 5 ca access check, 1 ca áp APK với Jam và 1 ca codec Jam. Fixture đưa cả bốn ID tới PLAYER trong bốn lượt hiện có. Nó từ chối tiêu đề chưa xác nhận, nghệ sĩ mâu thuẫn, video lệch 5.001 ms, bản remix/cover và mẩu tiêu đề Han dễ gây nhầm.
- ICU trên máy build cho kết quả `歸尋 → 归寻` và `归寻 → guī xún`. Ca JVM mô phỏng hai phép chuyển đổi vì Android ICU bị mock trong JVM.
- Kiểm tra chính bundle bàn giao. ART 33.10 Android 13 qua trên 9.15.51, 9.47.51 và 9.47.52. Bản 9.30.53 với đủ 63 patch qua SDK dexdump/D8, kiểm tra phân cấp lớp và ART trên cả 11 DEX.

**Bundle** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-04.mpp` (19.903.993 byte, Morphe `2.5.0-dev.4`, build chưa ký).

**SHA-256** `2dd549f1b4b8daae56ea36c8eff252ff2fae02410c2414f4a72d91671f5e0d5f`.

**Git diff** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-04.diff`. Đã kiểm tra bằng `git apply --check` trên snapshot Hotfix 03.

# Phase 3 — Hotfix 05

## Bằng chứng thiết bị

Hotfix 04 vẫn thất bại với `归寻 — 等什么君`. MORPHE trả HTTP 200 và dừng ở `bytesRead=1048577`. Đây là byte vượt trần cũ, chưa phải kích thước đầy đủ của body. Nhật ký ghi 18 lượt loại (12 khác tiêu đề, 5 sai loại media, 1 khác phiên bản). Không có request PLAYER dù đã dùng 4/8 request.

## Thay đổi

- Chỉ tăng giới hạn body tìm kiếm MORPHE từ 1 MiB lên 2 MiB. MUSIC, YOUTUBE, NEXT và hai đường PLAYER vẫn giữ 1 MiB. Phản hồi vượt trần vẫn trả `RESPONSE_TOO_LARGE`. Giữ cách đọc có giới hạn và kiểm tra deadline cả sau khi parse. Đây là giới hạn riêng theo nguồn, chưa dùng parser streaming.
- Đối chiếu từng cặp nghệ sĩ và tiêu đề theo dấu phân cách, cả hai thứ tự. Dùng ICU cho dạng giản thể/phồn thể. Xử lý ranh giới song ngữ `||`, nhãn đầu tiêu đề, chú thích lời nhạc và dấu nhạc cuối. Chỉ bỏ trích lời có ngoặc ở cuối khi tiêu đề cũng có nhãn lời nhạc. So toàn bộ thành phần tên và bài, không khớp theo chuỗi con.
- Các dạng tiêu đề trang trí được thử qua PLAYER trong ngân sách hiện tại. Khi PLAYER vẫn trả tiêu đề trang trí, nó phải cung cấp cặp tên bài/nghệ sĩ đầy đủ và bằng chứng liên kết nghệ sĩ độc lập với dòng search. Giữ kiểm tra phiên bản, khả năng phát và ngưỡng 5.000 ms cho video thường. Giữ 8 request, 13 giây danh nghĩa và 4 lượt PLAYER. UI, Crossfade và queue giữ nguyên.

Fixture dùng nguyên văn cả ba tiêu đề search và ID trong báo cáo. Phản hồi PLAYER và dữ liệu phản hồi lớn trong test là dữ liệu giả lập. Chưa chạy Hotfix 05 trên Samsung và chưa biết phản hồi MORPHE thực tế có vượt 2 MiB hay không.

## Kiểm thử và bàn giao

- 47/47 ca liên quan qua. Ba tiêu đề nguyên văn đều tới PLAYER trong fixture. Ca xác minh từ chối ứng viên sai nghệ sĩ, thiếu liên kết nghệ sĩ hoặc lệch 5.001 ms, và chấp nhận bản thường lệch đúng 5.000 ms khi đủ bằng chứng. ICU trên máy build xác nhận `等什麼君 - 歸尋 → 等什么君 - 归寻`.
- Ca phản hồi lớn đọc và trích được ứng viên từ JSON hợp lệ vượt 1 MiB trên đường MORPHE. Các đường còn lại vẫn dừng ở byte 1.048.577. MORPHE dừng ở byte 2.097.153 khi quá trần.
- Chính bundle bàn giao qua ART 33.10 Android 13 trên 9.15.51, 9.47.51 và 9.47.52. Bản 9.30.53 với đủ 63 patch qua SDK dexdump/D8, kiểm tra phân cấp lớp và ART trên 11 DEX.

**Bundle** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-05.mpp` (19.904.858 byte, Morphe `2.5.0-dev.4`, build chưa ký).

**SHA-256** `244f3d97fc69cf47ff40970924a51b2989b51931d4b3c248dc6cffbd91e0def8`.

**Git diff** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-3-Hotfix-05.diff`. Đã qua `git apply --check` trên snapshot Hotfix 04.

# Phase 4 — Persistent SQLite Cache

- `SmartVideoCache` dùng SQLite native trong thư mục database riêng của app. Khóa cặp Audio/Video và index hai chiều hỗ trợ nhiều video cho một bài. Mỗi lookup lấy tối đa hai hàng, ưu tiên lựa chọn thủ công và lần xác minh gần nhất. Bản ghi giữ loại video, tên bài/nghệ sĩ và artist ID, hai thời lượng, nguồn tìm, bằng chứng, mốc lưu/xác minh, nguồn lựa chọn và offset nullable. Giữ DB qua khởi động lại và cập nhật cùng package khi dữ liệu ứng dụng được giữ.
- Fallback Audio/Video tra SQLite trước search và xác minh lại đích qua PLAYER trong ngân sách đang có. Timeout, mất mạng và UNPLAYABLE chung để nguyên mapping. Chỉ đánh dấu inactive khi PLAYER trả đúng ID và xác nhận mâu thuẫn loại hoặc artist ID có cấu trúc.
- Chỉ ghi sau khi queue xác nhận chuyển thành công. Để ghi lâu dài, phải có credits nguồn từ NEXT gắn đúng ID và artist ID được đối chiếu trực tiếp bằng PLAYER, cùng kiểm tra tiêu đề, loại và hai thời lượng. Các trường hợp bản biến thể hoặc credits nhiều nghệ sĩ được giữ ngoài đường ghi lâu dài trong khi matching còn hạn chế. Mapping RAM và AutoSongVersion cũ tiếp tục chỉ là đầu mối tìm kiếm. Native counterpart có metadata mâu thuẫn không được lưu.
- Cài đặt Player hiện số liên kết và dung lượng file DB kèm journal. Xóa cần xác nhận, đồng thời dọn map RAM Audio/Video và nâng generation để công việc cũ không ghi lại. SQLite luôn chạy trên worker, ngoài queue executor. Schema v2 có migration thêm offset nullable. Phiên bản chưa hỗ trợ và lỗi DB đi theo fallback. Hoãn negative cache với TTL dự kiến tối đa 24 giờ. UI nút chuyển, Crossfade và queue giữ nguyên.

## Ghi lại cho Phase 5

1. MORPHE vẫn vượt 2 MiB. Cần đọc phản hồi có chọn lọc trong giới hạn rõ ràng.
2. PLAYER trả HTTP 200 nhưng bị đánh giá UNPLAYABLE. Cần xác định `playabilityStatus` thực tế trên thiết bị.
3. Matching Remix và nhãn phiên bản chưa hoàn thiện.
4. Metadata publisher có thể ảnh hưởng nghệ sĩ nguồn.
5. Native counterpart cần kiểm tra mâu thuẫn bài hát và nghệ sĩ. Phase 4 chặn ghi lâu dài khi chứng cứ không đủ.

Tài liệu thiết kế, dependency build và lệnh kiểm thử nằm trong [docs/smart-av-switch.md](docs/smart-av-switch.md).

## Bàn giao

Nhánh phát triển `smart-av-switch/phase-4-sqlite` trên fork `Waugjw/morphe-patches`. Bản build chưa ký dùng Morphe `2.5.0-dev.4`. SDK resources kiểm tra 241.775 chuỗi.

- 53/53 ca JVM và áp APK thử qua. Hai ca SQLite trên host qua, gồm mở lại file, nhiều video cho một Audio, tra hai chiều, bảo vệ lựa chọn thủ công, migration và rollback. Ca JVM kiểm tra không lưu khi thiếu bằng chứng hoặc chuyển thất bại, giữ mapping khi mạng lỗi và chặn tác vụ cũ sau xóa.
- Chính bundle bàn giao qua ART 33.10 Android 13 trên 9.15.51, 9.47.51 và 9.47.52. Bản 9.30.53 với đủ 63 patch qua SDK dexdump/D8, kiểm tra phân cấp lớp và ART trên 11 DEX.
- Chưa chạy cài đặt và SQLite Android trên Samsung, chưa xác minh mạng YouTube thật. Các kiểm tra cache vật lý thực hiện trên SQLite của máy build.

**Bundle** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-4.mpp` (19.916.117 byte).

**SHA-256** `73f6220122b3762bbd40e29121e6e44bfce940761decaf27026d8b0adbe22668`.

# Phase 5 — Search Recovery, Playback Synchronization & Crossfade

Base `3076a270c79b6faeb0ea08423376215fafb2f01a`. Nhánh `smart-av-switch/phase-4-sqlite` trên fork `Waugjw/morphe-patches`. [Thiết kế và hướng dẫn build](docs/smart-av-switch.md)

| Vấn đề | Vị trí sửa hoặc kiểm tra | Kiểm thử |
| --- | --- | --- |
| Hotfix 01 access-check; Hotfix VerifyError | Giữ fingerprint và bridge P2/P3. Hook Phase 5 dùng lời gọi MediaSession có descriptor xác định | `PillAccessCheckTest`, `AudioVideoPillApkTest` kiểm kiểu thanh ghi bridge bằng DEX analyzer, ma trận ART bên dưới |
| Hotfix 02 thiếu nguồn fallback, sai credits và báo thành công sớm | `EnableAudioVideoSwitchPatch.readSourceMetadata`, `AudioVideoSearch.enrichSource` / `verify`, `EnableAudioVideoSwitchPatch.finishSwitch` | `nativeQueueMetadataKeepsChineseSearchWorkingWhenSourceEndpointsFail`, `playerArtistConflictRejectsTheSearchWinner`, `queueFinishRequiresPlaybackAndRemovalOfTheExactSource` |
| Hotfix 03 ứng viên rớt trước PLAYER và lỗi nguồn che khuất kết quả | `AudioVideoSearch.rank`, `titleHint`, `failure` | `labelOnlyCandidateFromReportedTrackReachesPlayerDespiteMorpheSchemaError`, `distinguishesPartialAndCompleteNoMatchFromCompleteFailure` |
| Hotfix 04–05 MORPHE quá 2 MiB | `AudioVideoSearchClient.MorpheProjection` | `morpheProjectsMetadataFromAResponseAboveTwoMiB` kiểm trích ứng viên thực tế từ JSON giả lập, giữ trần nguồn khác và trần byte quét MORPHE |
| Hotfix 04–05 tiêu đề Unicode, biến thể và 5.000 ms | `AudioVideoSearch.titleHint`, `versionTags`, `closeDuration` | `guiXunDeviceTitlesReachPlayerWithTheirOriginalSearchMetadata`, `checksCollaboratorsAndIgnoresUnicodeWidthAndFormatting`, `localVersionLabelsCannotTurnAnOrdinaryRecordingIntoARemix`, `regularVideoAcceptsExactlyFiveSecondsAndRejectsOneMillisecondMoreOrUnknown` |
| PLAYER HTTP 200 thiếu / sai nội dung | `AudioVideoSearchClient.parsePlayback` / `playbackReason` | `parsesPlayerStatusWithoutInventingCreditsOrMediaType` chạy JSON qua parser production. Có fixture OK thiếu trường, ID mâu thuẫn, LOGIN_REQUIRED và UNPLAYABLE do client |
| Publisher ghi đè nghệ sĩ hoặc native counterpart sai | `AudioVideoSearch.enrichSource`, `classify` và `verify` | `nativeArtistSurvivesIndependentPublisherMetadata`, `nativeCounterpartWithConflictingTitleIsNeverSelected`, `publisherBadgeCannotReconcileConflictingStructuredArtistIds` |
| Cache chặn fallback hoặc gọi PLAYER lặp | `AudioVideoSearch.revalidateCache` và memoization theo thao tác | `failedCacheCheckDoesNotRepeatPlayerOrConsumeDiscovery`, `cachedLinksRevalidateInBothDirectionsWithoutDiscoveryCalls`, `temporaryFailuresPreserveCacheAndOnlyConfirmedConflictsInvalidate` |
| Đồng bộ vị trí và trạng thái hai chiều | `AudioVideoSwitchPlayback.Transition`, hook publication/lệnh transport, xác nhận queue cùng đối tượng | `playbackSyncHandlesBothOffsetsAndNeverSeeksPastTheEnd`, `playbackSyncOnlyCorrectsAnObservedStateMismatch`. Kiểm tra tính toán và chính sách bằng JVM |
| Crossfade và AutoSongVersion | `CrossfadePatch.startSmartSwitch` / `finishSmartSwitch`, `AutoSongVersionPatch.protectsManualChoice` và gate current/queue lookahead | `crossfadeSuspendsOnlyForSwitchAndActualVideo`, `autoSongVersionProtectsNativeManualVideoUntilTrackChanges`. Kiểm tra trạng thái mô phỏng JVM |
| Hủy thao tác, item trùng ID và bảo vệ SQLite | `switchInQueue`, `finishSwitch`, `SmartVideoCache` schema và generation P4 | `queueMutationRechecksRequestOnExecutor`, `repeatedVideoIdCannotReplaceAnotherQueueOccurrence`, `SmartVideoCacheTest` và test SQLite hệ thống |

Vẫn cần thiết bị thật để xác nhận cả hai chiều chuyển trong khi đang phát hoặc đang pause, thao tác từ UI nội bộ xen giữa lệnh chuyển, Crossfade đang fade, Shuffle/Repeat, Cast, Jam, offline và timing trên Samsung RAM thấp. Hướng native giao đồng bộ cho app. Hướng fallback bỏ hiệu chỉnh nếu thiếu publication đích đáng tin cậy hoặc có lệnh transport mới. Nếu lệnh Next đã gửi và kết quả chưa rõ, giữ item nguồn. Item được chèn muộn có thể còn xuất hiện trong queue. Nhánh P5 không đụng tới khôi phục hàng chờ nâng cao.

Cloud proxy trả `403 CONNECT` tới cả hai host YouTube. Chưa xác định nguyên nhân từ chối PLAYER của các ca trên điện thoại, chưa kiểm thử request MORPHE, matching hay playback trên mạng thật. Tín hiệu phiên âm và tiêu đề song ngữ chỉ đưa ứng viên tới xác minh, không mở rộng điều kiện chọn. Giữ SQLite v2, không kích hoạt negative cache.

## Kết quả xác minh

- 61/61 ca JVM và patcher qua, gồm fixture JSON production, phân tích thanh ghi `patch_atvSetTrackInfo` và áp APK thật kèm Jam. Hai ca SQLite host qua. Kiểm tra tài nguyên qua 241.775 chuỗi.
- ART 33.10 Android 13 chạy trên host x86_64 với kiểm tra lỗi verifier nghiêm trọng. Kết quả áp từ chính bundle bàn giao.

| YouTube Music | Patch được chọn | DEX qua ART | Xác minh bổ sung |
| --- | ---: | ---: | --- |
| 9.15.51 | 3, gồm Audio/Video và Jam | 10 | — |
| 9.30.53 (93053240) | 63, gồm cấu hình người dùng có Crossfade và Jam | 11 | SDK dexdump/D8 và phân cấp lớp xuyên DEX |
| 9.47.51 | 3, gồm Audio/Video và Jam | 10 | — |
| 9.47.52 | 3, gồm Audio/Video và Jam | 10 | — |

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-5.mpp` (19.934.418 byte, Morphe `2.5.0-dev.4`).

**SHA-256** `0e7921a19b4cf35bd7dc090f390e856b1d9323e8710416acf8b436b6072a2ab5`.

# P5 Fix — Search & Android Compatibility

Base `bafc77672b7d1899fa8e1c44b4966512ee67e745`. Phạm vi sửa gồm đường PLAYER, parser Search và matching. SQLite, đồng bộ phát, Crossfade và AutoSongVersion giữ hành vi P5.

- **PLAYER**. Dùng phiên từ hook dựng request native hiện có. Chỉ nhận header xác thực của request HTTPS `/youtubei/v1/player` từ các origin Music/API YouTube hợp lệ. Dùng lại trong RAM tối đa 2 phút, chỉ cho PLAYER cùng origin, và xóa snapshot khi thấy request PLAYER ẩn danh mới. Không dùng cho Search. PLAYER gửi phiên bản app và API level thực của thiết bị, cùng header định danh client theo cơ chế Morphe hiện có. Nếu server trả `LOGIN_REQUIRED`, kết quả vẫn bị từ chối. Log chỉ ghi có hay không có phiên và nhóm kết quả.
- **Phản hồi lớn của MORPHE**. Tái hiện `RESPONSE_TOO_LARGE bytesRead=32768` trên đúng source P5 bằng một tên trường dài. Stack trace chỉ vào `ProjectionReader` cũ, nơi ngân sách đọc một token cạn ở 12.288 ký tự wire. Con số byte trong Logcat không đủ để khẳng định trường hoặc giới hạn đã chạm trên thiết bị thật. Parser mới đọc qua token quá lớn và loại giá trị hoặc tên trường đó. Log tách wire, token, depth, nodes và retained characters. Giữ trần quét 8 MiB, giữ tối đa 32 cấp trong projection, 2.000 node và 48 Ki ký tự. Bỏ qua nhánh sâu bằng giới hạn cấu trúc JSON cứng 96 cấp. Hàng hiện đại `musicListItemWrapperModel` được lấy qua watch endpoint, giữ tên kênh ở mức thông tin hiển thị.
- **Matching**. Nhận diện cặp tiêu đề/nghệ sĩ hai thứ tự, ngoặc, gạch nối, tiêu đề song ngữ và trích lời ở cuối. Phát hiện DJ, remix và nhãn phiên bản địa phương. Ứng viên từ tiêu đề trang trí vẫn cần PLAYER xác nhận đúng bản, nghệ sĩ và khả năng phát. Video thường giữ ngưỡng 5.000 ms. Fixture dạng hiển thị đa ngôn ngữ và DJ dùng để kiểm thử, không gắn logic với video ID.
- **API Android**. `minSdk` của extension Music và Shared YouTube là 26 (Android 8.0). APK YouTube Music 9.15.51 và 9.30.53 dùng trong kiểm thử khai báo API 26. Hai APK 9.47.51 và 9.47.52 yêu cầu API 28. MediaSession và thao tác transport dùng API 21 trở lên. Transliterator của Android được gọi từ API 29, còn API 26–28 vẫn chạy NFKC, đối chiếu metadata chính xác, tách tiêu đề/nghệ sĩ và nhận dạng nhãn phiên bản qua regex. Gson đóng gói cùng shared-youtube. Kiểm tra R8 backport các factory Java mới và giữ API ngoài lớp ICU có điều kiện ở mức nền.

## Bằng chứng mạng và giới hạn

- Truy cập ẩn danh endpoint Google của YouTubei được từ Cloud. PLAYER của ứng viên thử cho cả 7.27.52 và 9.30.53 đều trả HTTP 200 với `LOGIN_REQUIRED`. Hai phản hồi Search ẩn danh từ client 9.30.53 và 7.27.52 có kích thước lần lượt 4.015.142 và 4.196.406 byte. Parser production trên host trích 8 ứng viên từ mỗi phản hồi và bỏ qua các trường quá dài hoặc sâu. Mẫu 9.30.53 có độ sâu JSON tối đa 60 cấp và chứa tiêu đề DJ trong báo cáo. Hai video 188 giây không xuất hiện trong danh sách thu được từ mẫu này.
- Hai host `music.youtube.com` và `www.youtube.com` vẫn bị proxy chặn. Chưa xác minh phiên tài khoản Android hoặc kết quả chuyển bài trên Samsung. Desktop ART xác minh DEX, không thực thi UI, phát nhạc hoặc đi qua phiên tài khoản.

## Kết quả kiểm thử và bàn giao

- 67/67 ca JVM và patcher, 2/2 ca SQLite host và 241.775 chuỗi tài nguyên qua kiểm tra. Có fixture cho phiên PLAYER, giới hạn token/depth/node/ký tự, schema Search mới, tiêu đề nhiều ngôn ngữ và DJ. Kiểm tra DEX xác nhận hook phiên native trên APK 9.30.53 và Gson `setNestingLimit` có trong bundle.
- YouTube Music 9.15.51, 9.30.53, 9.47.51 và 9.47.52 đều qua ART 33.10 trên host. Cấu hình đủ 63 patch trên 9.30.53 qua SDK dexdump/D8 và ART 33.10, 34.18, 35.14 trên cùng 11 DEX.
- Android 8–12 và 16 trở lên chưa chạy ART hoặc thiết bị. API tối thiểu được đối chiếu bằng manifest, Android SDK API metadata và DEX thực. Chưa chạy UI hoặc phiên đăng nhập trên thiết bị ở bất kỳ phiên bản Android nào.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-5-Fix.mpp` (19.939.692 byte).
**SHA-256** `5c7d90ea47b7fdadb99636c92d22f18296ba86c595c1cbe31515a952bf2fb4c4`.

# P5 Hotfix — PLAYER Verification

Base `f1571a3781e9e929eb8e312208c42b3fcfeb2503`. Phạm vi sửa là định tuyến PLAYER và phân loại xác minh. Các ngưỡng title/artist/version/duration, parser MORPHE, SQLite, Crossfade và đồng bộ phát dùng logic P5.

| Quan sát | Bằng chứng trước và sau |
| --- | --- |
| Ứng viên `t-bTnf90IJw` trả HTTP 200 nhưng `LOGIN_REQUIRED` | Tái hiện trước khi sửa bằng Android Music 9.30.53 trên endpoint YouTubei công khai, cùng trạng thái cho bài nguồn `HtsXPgf830k` và video công khai đối chứng. Phản hồi nêu yêu cầu đăng nhập. Parser mới trả `AUTH_REQUIRED`, giữ kết quả trống. |
| Đường native có thể không tạo phiên cho P5 cũ | Bytecode APK 9.30.53 và hook Spoof đều có đường `get_watch`. P5 cũ chỉ quan sát `/youtubei/v1/player`, nên request `get_watch` chắc chắn không tạo được snapshot P5. Với đường `/player`, P5 còn yêu cầu Bearer, đúng họ client và tuổi dưới hai phút. Log `nativeSession=false` cũ không ghi đủ dữ kiện để xác định nhánh nào đã xảy ra trên thiết bị báo lỗi. |
| Các client khác không giải quyết được ca thử ẩn danh | WEB_REMIX, WEB và MWEB đều trả HTTP 200 với thông báo tải lại trang trên ứng viên và video đối chứng. Android Music `reel_item_watch` cũng đòi đăng nhập. Không tự động chuyển sang các client này sau khi server từ chối. Parser mới phân loại yêu cầu tải lại hoặc chống bot là `CLIENT_ERROR`. |
| Đọc đúng trả lời PLAYER dạng `get_watch` | Gửi `get_watch` tối giản chỉ với `playerRequest` cho ứng viên, HTTP 200, 5.993 byte, đúng một segment `playerResponse`. Đưa dữ liệu API thật qua parser production và nhận `AUTH_REQUIRED`. Các mẫu WEB, MWEB, WEB_REMIX thật qua parser trả `CLIENT_ERROR`. |
| Phiên đăng nhập | Khi quan sát được `get_watch` gần đây, patch chọn endpoint tương ứng và mượn snapshot đã có của Spoof nếu cùng origin HTTPS, còn hạn và đúng loại client. Hook `get_watch` chỉ quan sát tuyến và thời điểm. Giữ đường `/player` có phiên native P5. Tắt redirect, dùng request ẩn danh chuẩn nếu thiếu phiên hợp lệ và giữ quyết định của server. Đường này chỉ dùng response ứng viên của chính request xác minh. |

Log mới có loại tuyến quan sát, nguồn phiên và lý do snapshot Spoof không dùng được. Dữ liệu xác thực vẫn đi từ bộ nhớ sẵn có tới request xác minh cùng origin, ngoài Logcat, Search và SQLite. Chưa quan sát được header runtime, đăng nhập, hay PLAYER `OK` đối với ứng viên trên điện thoại. Cloud chỉ xác minh được luồng ẩn danh và cách phân loại từ chối thực tế.

Các ca hồi quy bổ sung gồm xác thực origin của `get_watch`, tách riêng segment PLAYER, từ chối envelope trùng/thiếu PLAYER, phân loại đăng nhập và lỗi client, giữ quyết định về quyền truy cập và không chọn ứng viên chưa xác minh.

## Kiểm thử và bàn giao

- 69/69 ca JVM và patcher, 2/2 SQLite host, 241.777 chuỗi tài nguyên qua kiểm tra. Đọc lại response thật bằng production parser cho `/player`, `get_watch`, WEB_REMIX, WEB và MWEB.
- Bundle áp vào YouTube Music 9.15.51, 9.30.53, 9.47.51 và 9.47.52 đều qua ART 33.10 trên host. Cấu hình 63 patch của 9.30.53 qua SDK dexdump/D8 và ART 33.10, 34.18 và 35.14 với đủ 11 DEX.
- Mức API tối thiểu của extension là 26. Android 8–12 và từ 16 trở lên chưa chạy ART thực tế. Chưa thử phát nhạc, chuyển hàng chờ hoặc xác minh phiên đăng nhập trên điện thoại.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-P5-PLAYER-Hotfix.mpp` (19.942.674 byte).

**SHA-256** `c1100af49e8f70275d683657065b1b348f2813c35d7e0fa77ab39430404eb737`.

# P5 Hotfix — UI & Smart Matching

Base `b92dd6d123edd1feebf09714c25666e7343fb621`. Hotfix giới hạn ở mode native và đối chiếu ứng viên. PLAYER, xác thực, Spoof, timeout và số request dùng đường P5 hiện có.

- **UI**. Trong mô phỏng host, với video đang phát và nút Audio báo chọn, bản cũ chặn thao tác đảo chiều trước khi gọi worker, bản mới cho phép tìm Audio nếu ID hiện tại là đích của một lần chuyển fallback đã xác nhận. Sau khi hàng chờ xác nhận chuyển, Hotfix phát ATV/OMV qua bộ điều phối trạng thái native trên main thread. Bridge dùng setter phát thông báo như Crossfade, với kiểm tra operation, queue và ID đích. Không đổi icon thủ công; tham chiếu dispatcher là weak. Khi app đã đúng mode và có getter Crossfade, bỏ qua phát trùng. Nếu phiên bản tương lai không tìm thấy provider duy nhất, bridge không được chèn và đường đảo chiều fallback vẫn được bảo vệ bằng ID.
- **Matching**. Fixture ca hai catalog có cùng tên nghệ sĩ và ID khác nhau trả `null` trên source base. Hotfix đưa các ứng viên này vào danh sách xác minh, với thứ hạng thấp hơn ứng viên có liên kết ID. Một tên kênh khác được chấp nhận khi credits có cấu trúc ở Search xác nhận tên nghệ sĩ và title PLAYER độc lập chứa đủ cặp tên bài/nghệ sĩ, kể cả tiêu đề có nhãn hiển thị. Tên được chuẩn hóa và có thể so sánh qua giản thể/phồn thể hoặc phiên âm. Credits có cấu trúc mâu thuẫn từ PLAYER vẫn bị chặn. Tiêu đề, loại media, version, quyền phát và ngưỡng 5.000 ms cho video thường tiếp tục được xác minh. Bằng chứng mới này không hạ điều kiện ghi SQLite.
- **Giới hạn kiểm thử**. Ca UI trên host xác nhận lựa chọn được gửi theo cả hai chiều và đường xử lý thao tác ngược không còn bị chặn bởi trạng thái nút cũ. Chưa quan sát Android phát thông báo mode, thay đổi biểu tượng, tua hoặc phát lại sau thông báo trên thiết bị thật. Ca matching là fixture và hồi quy, chưa kiểm tra tỷ lệ tìm được video trên mạng thực.

71/71 ca JVM và patcher, 2/2 SQLite host và 241.777 chuỗi qua. Bridge gọi setter native trong DEX của cả 9.15.51, 9.30.53, 9.47.51 và 9.47.52. Bốn APK qua ART Android 13 trên host. 9.30.53 với 63 patch qua thêm SDK dexdump/D8 và ART Android 14–15.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-P5-UI-Matching.mpp` (19.946.768 byte).
**SHA-256** `1f476fcd25b261f1ed15358cacb9cc1265e55f3fb9c9d80d1c2c5bd053b5ba44`.

# Phase 6 — Flexible Matching, Manual Selection & Queue Stability

Base `91ff5d2a56f97816d4823555d0812e99f28fb206` trên nhánh phát triển hiện tại. Đường PLAYER, Spoof và xác thực dùng nguyên cơ chế P5.

- Discovery chấm metadata theo nhóm bằng chứng: tiêu đề chuẩn hóa, tên rút gọn, dạng trang trí, tên nghệ sĩ/ID, thời lượng, MV, kênh và album. Thiếu trường hoặc tên/kênh xuất bản khác có thể giữ ứng viên. Khi các nguồn bất đồng cho cùng video ID, ưu tiên hàng phù hợp hơn cho xác minh và đánh dấu cần xác nhận. Kiểm tra tự động vẫn cần bằng chứng mạnh từ PLAYER và giữ biên 5 giây cho video thường. Hai kết quả tự động đồng hạng đi tới bảng chọn.
- Bảng chọn giữ tối đa tám ứng viên, kể cả chỉ có một. Hiển thị thumbnail, tên bài, nghệ sĩ, kênh và thời lượng nếu có. Cho phép nhập lại từ khóa hoặc hủy. Lựa chọn chủ động gọi một PLAYER mới ngay trước khi chuyển. Item nguồn và lane phải còn đúng trong suốt thao tác. Nếu video hiện tại đang ở chế độ tai nghe và công tắc native có quyền, có thêm lựa chọn hiện hình ảnh hiện tại.
- Mapping thủ công chỉ được ghi sau xác nhận PLAYER và queue commit. Ưu tiên mapping manual trong truy vấn SQLite. Đối chiếu lại ID, loại media và thời lượng bản đích đã lưu thay vì so chênh lệch với bài nguồn. Giữ offset đã xác minh khi cập nhật cặp hiện có.
- Trước lệnh Next cho thao tác thủ công, kiểm tra queue chỉ thay đổi bởi đúng một item mới đã chèn, còn các item cũ giữ danh tính và thứ tự. Nếu target đã hiện trong queue, hủy thay vì nhân đôi hay đổi chỗ. Trước khi đã gửi Next, chỉ gỡ chính item mới được xác định là thuộc thao tác và chưa được chọn. Sau khi đã gửi Next mà kết quả không rõ, bảo toàn item nguồn; item mới có thể còn lại để tránh gỡ nhầm bài hoặc tiến bài lần hai. Luồng seek/pause, AutoSongVersion và cập nhật mode dùng cơ chế P5. Không ghi Shuffle, Repeat hoặc Autoplay.
- **Crossfade và màn hình đen**. P5 mở mode Video sau khi queue đã xác nhận target, nên media có thể được tạo dưới mode Audio. P6 giữ lease tạm ngưng Crossfade và chuẩn bị mode Video im lặng trước bước enqueue có thể kích hoạt preload. Sau khi target được xác nhận, phát thông báo mode native để đồng bộ các subscriber. Khi hủy trước Next và vẫn ở đúng nguồn, trả load mode Audio. Khi bắt đầu Audio, lease theo track cho Crossfade hoạt động lại. Không ghi thiết lập người dùng.

## Bằng chứng và giới hạn

Replay hai phản hồi Search thật được lưu ở P5 cho truy vấn *八千里路明月照 — 泽国同学*. Mỗi bộ có 8 hàng sau parser. Với cùng mô phỏng lỗi đường truyền PLAYER, P5 gọi một ứng viên và trả danh sách trống. P6 gọi ba ứng viên và giữ ba hàng để người dùng xem. Đây là replay metadata thật với lỗi PLAYER mô phỏng, chưa xác nhận quyền phát các hàng đó. Phản hồi PLAYER P5 đã có ca `LOGIN_REQUIRED` thật; P6 giữ loại từ chối này.

Chưa có điện thoại/emulator để xác nhận khung hình đầu tiên, độ ổn định khi chuyển hai chiều với Crossfade, màn hình chọn thực tế, hay cách các biến thể Shuffle/Repeat/Autoplay phản ứng với việc chèn item. Ca Crossfade mới kiểm tra chuẩn bị mode trước tải mà không phát thông báo tới nguồn; ART chỉ xác minh DEX.

## Kiểm thử và bàn giao

75/75 ca JVM và patcher, 2/2 SQLite host, 241.789 chuỗi tài nguyên qua. Dùng đúng bundle bàn giao, YouTube Music 9.15.51, 9.30.53, 9.47.51 và 9.47.52 đều qua ART Android 13 trên host. 9.30.53 với cấu hình đủ 63 patch qua dexdump/D8 và thêm ART Android 14–15.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-6.mpp` (19.956.289 byte).
**SHA-256** `bfacc7415ab6cb99a5337f697eb18b118fb2be4437358fc5af4644c74c38fc72`.

# Phase 7 — Background Audio/Video Search

Base `294d9bbfb59216b59136e81052b1738bb3478800` trên `smart-av-switch/phase-4-sqlite`.

- **Crossfade**. Replay host dùng guard P6 và mô phỏng Crossfade kéo dài 2.100 ms. Lệnh chờ 1.500 ms trả false sau khoảng 1.518 ms, dù đúng guard cho phép chuyển sau khi hiệu ứng kết thúc. Trong fallback, false này được trả từ `switchInQueue` ra `completeSwitch` và dẫn tới `showSwitchMessage`. Đường stock cũng từng từ chối ngay khi Crossfade bận. Đây là đường lỗi đã tái hiện từ mã, chưa gắn chính xác từng lần bấm trong Logcat vào một thao tác runtime cụ thể.
- **Giữ yêu cầu**. Worker chờ tín hiệu kết thúc Crossfade hoặc thay đổi playback/queue. Kiểm tra lại queue, lane, thứ tự hàng, item nguồn, quyền truy cập và thao tác hiện tại trước khi thực hiện. Người dùng bấm chuyển lần nữa có thể thay thế yêu cầu đang chờ. Nếu fade bắt đầu trở lại trước khi chèn queue, trả quyền điều khiển rồi chờ lại ngoài lock của AutoSongVersion. Không ngắt fade, không đặt thêm thời gian chờ tối đa. Guard Cast tiếp tục có hiệu lực.
- **Patch tùy chọn**. `Background Audio/Video Search` phụ thuộc `Enable audio/video switch`, mặc định không được chọn. Công tắc nhóm Trình phát mặc định tắt và có mô tả pin/dữ liệu. Khi tắt, đánh dấu công việc cũ bị hủy và xóa đề xuất RAM. Request đang chờ I/O có thể cần hết timeout mạng hiện có để trả về. Kết quả cũ bị bỏ và không phát request kế tiếp.
- **Giới hạn nền**. Chỉ dùng một worker và một item hiện tại có ID, loại media và danh tính hàng chờ rõ ràng. Chưa dò bài kế tiếp vì ABI hiện tại chưa cung cấp loại media của item tiếp theo đủ tin cậy. Bỏ qua nếu đã có SQLite hoặc mapping phiên phát. Chỉ giữ tối đa một đề xuất đã xác minh chặt trong RAM, kiểm tra lại khi dùng cho chuyển thủ công. Nền không ghi mapping, mở bảng chọn, hiện toast, tải stream hay sửa queue. Bấm nút chuyển hủy phép suy đoán ngay, cho thao tác trực tiếp chạy theo luồng riêng.
- **Phạm vi P8**. Khi video hiện tại đang ở chế độ tai nghe và quyền native cho phép, nút Video yêu cầu hiện hình ảnh của chính video đang phát. Áp dụng giống nhau khi nền bật/tắt hoặc thiếu patch. Giữ bảng chọn P6 cho các ứng viên tìm kiếm chưa chắc chắn.

## Kiểm thử và bàn giao

- 79/79 ca JVM và patcher, gồm 2 ca SQLite và ca tương thích Jam. Kiểm tra 241.791 chuỗi tài nguyên. Regression bao gồm Crossfade còn bận, hủy khi đổi nguồn, đổi thứ tự queue, giữ tác vụ nền duy nhất, ưu tiên thao tác trực tiếp và hiện hình ảnh của video đang phát.
- Áp chính bundle bàn giao cho YouTube Music 9.15.51, 9.30.53, 9.47.51 và 9.47.52. Cả bốn qua ART Android 13 trên host. 9.30.53 với 63 patch qua dexdump/D8 và ART Android 14–15. Cấu hình 64 patch có thêm tìm kiếm nền qua ART Android 13. Kiểm tra DEX xác nhận marker patch nền tắt ở cấu hình 63, bật ở 64 và gate vẫn tồn tại trong cả hai.
- Chưa kiểm thử playback, hiện khung hình đầu tiên hoặc lưu lượng tìm kiếm nền trên điện thoại thật. Các bài kiểm tra nền trên host xác minh gate, hủy và xếp lịch bằng mô phỏng. ART kiểm tra bytecode. Chưa chạy ART Android 8–12 hoặc từ 16 trở lên.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-7.mpp` (19.961.239 byte).
**SHA-256** `74ab9d518e8d89b3d4e5e04b95fea1fe819ba25ff84ebe00e6883194c35b1aa3`.

# Phase 8 — Advanced Version Selection & Reversible Switching

Base `fd70bb9bce9670050b08f152c53a97b753ff8fda` trên `smart-av-switch/phase-4-sqlite`.

- **Điều kiện hiển thị**. Từ video đang ở chế độ tai nghe, khi patch nền thiếu hoặc công tắc tắt thì yêu cầu native hiện hình của chính ID đang phát. Khi có patch nền và đã bật, mở ngay menu Phát video hiện tại, Tìm MV gốc, Tìm bản chính thức và Hủy. Tìm kiếm chỉ bắt đầu theo lựa chọn, giữ bảng ứng viên P6 cho trường hợp chưa chắc chắn. Dùng lại đề xuất nền nếu PLAYER xác minh lại đúng mục tiêu. Nguồn video dành lượt nền duy nhất cho MV khác cùng bài.
- **Quay về video gốc**. Cặp giữ hai ID và khóa phiên theo queue, lane, slot và danh tính item. Khi queue xác nhận đã thay đúng slot và các item khác giữ thứ tự, có thể chuyển qua lại giữa hai ID mà không tìm Audio hoặc mở lại menu. Lựa chọn cũ bị hủy khi thao tác đổi, hoặc nguồn hay thứ tự queue đã thay đổi trước enqueue. Quan hệ Video–Video không đi qua RAM mapping Audio–Video hay SQLite. Guard AutoSongVersion bảo vệ cả ID video gốc khi nó trở lại chế độ tai nghe.
- **Mode và đồng bộ**. Nhận diện cùng setter native mà Crossfade sử dụng để đặt mode trước tải đích. Chờ Crossfade bằng tín hiệu P7, rồi cập nhật mode theo item đã xác nhận và dùng lại MediaSession P5. Offset chỉ dùng khi có nguồn xác minh. Ca host kiểm tra cộng/trừ 10 giây hai chiều và trường hợp chưa biết offset. P8 chưa tự đo offset từ nội dung hoặc độ dài.

## Kiểm thử và bàn giao

- 84/84 ca JVM và patcher, 2/2 ca SQLite host bổ sung và 241.799 chuỗi tài nguyên đã qua. Ca hồi quy P7 và P8 bao gồm gate tuỳ chọn, hiện hình với cùng ID, chờ Crossfade và hủy khi nguồn thay đổi, chọn MV hoặc bản chính thức, dùng lại đề xuất nền và fallback khi PLAYER từ chối, bảo toàn cùng slot và offset hai chiều. Các ca chuyển hai chiều trên host dùng đối tượng hàng chờ mô phỏng.
- Áp đúng bundle bàn giao vào YouTube Music 9.15.51, 9.30.53, 9.47.51 và 9.47.52. ART Android 13 trên host qua cả bốn, gồm cấu hình 63 patch và 64 patch có tìm kiếm nền trên 9.30.53. Cấu hình 63 patch qua thêm dexdump/D8 và ART Android 14–15. Kiểm tra DEX xác nhận marker nền ở hai cấu hình và cầu nối đặt mode native trước tải ở tất cả APK đã áp.
- Chưa có kết quả trên điện thoại thật cho menu, phát khung hình đầu tiên, tua/phát/tạm dừng khi chuyển qua lại, mạng PLAYER hoặc hành vi Crossfade giữa hiệu ứng. Android 8–12 và 16 trở lên chưa chạy ART ở P8.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Phase-8.mpp` (19.971.873 byte).
**SHA-256** `ec2b12d2a91300dee9f006659e8a37bbb47ae20f091cbf5910796374a5e21cdc`.

# Phase 9 — Final Optimization and Background Discovery

Base `96bdb59f5a8af7cf670dd9712fb22bc9e3a0c381` trên `smart-av-switch/phase-4-sqlite`.

| Báo lỗi P8 | Bằng chứng và thay đổi P9 |
| --- | --- |
| Thông báo lỗi khi Crossfade đang chuyển | Mã P8 lấy mẫu trạng thái fade rồi lấy mẫu lại qua `canStartSmartSwitch`. Hai mẫu có thể cho kết quả khác nhau khi chuyển bài bắt đầu hoặc kết thúc giữa hai lời gọi. Nhánh queue còn lấy mẫu lần ba sau khi bị từ chối và có thể báo lỗi khi fade vừa kết thúc. P9 dùng một quyết định READY/WAIT/CAST cho mỗi lần kiểm tra, giữ đúng occurrence, đợi cả tín hiệu fade và playback. Yêu cầu có hạn theo ngân sách sẵn có của Crossfade và không chiếm worker trong lúc đợi. |
| Nút tai nghe vẫn phát Video B | Với loại nội dung video và UI đang chọn Video, điều kiện `stalePill` của P8 là false nên đường stock được xét trước cặp Audio–Video. Tắt hình làm điều kiện đảo chiều ở lần bấm sau. P9 ghi cặp đã chuyển tại đúng slot/occurrence trong session và tra cặp trước native hoặc icon, cho cả Audio–Video lẫn Video–Video. Đường stock chỉ được ghi nhận nếu xác nhận đúng hướng, ID và ngữ cảnh queue. |
| Phát video hiện tại bị đen | Đối chiếu bytecode 9.30.53 cho thấy đường same-item stock gọi bộ điều phối playback trước setter mode. Đường P8 chỉ dùng setter. P9 gọi hàm native có kiểm tra quyền và để stock điều phối playback. Khi có Crossfade, nhánh rút gọn từng chỉ phát thông báo mode sẽ nhường quyền cho hàm stock trong yêu cầu này. Xác nhận này dựa trên bytecode và test đường gọi, chưa đo khung hình trên điện thoại. |

- Background dò đúng bài hiện tại sau 6 giây ổn định. Giữ một worker và một snapshot tối đa tám ID trong RAM, TTL 5 phút. Một lượt discovery phân loại MV chính thức, bản phát hành chính thức và phiên bản khác. Phân loại chính thức dựa trên PLAYER cùng bằng chứng bài/nghệ sĩ. Metadata chưa đủ bằng chứng vẫn có thể đi vào bảng chọn ở nhóm phiên bản khác, với PLAYER xác minh mới theo lựa chọn. Tùy chọn Wi-Fi chỉ chi phối lượt nền. Quyền mạng dùng quyền sẵn trong manifest YTM.
- Nếu chưa có hoặc không có kết quả, mở thẳng video hiện tại và để lượt nền còn hợp lệ tự chạy xong. Có kết quả thì dùng danh sách P6 với nút hiện video hiện tại. Dấu chấm là overlay drawable của ImageView Video khi nhận diện được, không tạo view nhận sự kiện hoặc mục TalkBack. Đổi nguồn, hết TTL, tắt và xóa cache loại đề xuất cũ.
- SQLite tiếp tục chỉ lưu mapping Audio–Video đã xác nhận sau queue commit. Đề xuất nền không dựa vào việc có một mapping để kết luận hết ứng viên. Foreground có thể dùng lại discovery cùng occurrence và hướng Audio → Video. Khi dùng kết quả đã chuẩn bị, xác minh PLAYER vẫn được thực hiện theo quyền hiện hành.
- Search dùng nguyên trần 8 request, deadline 13 giây và các giới hạn response. Fixture ba ứng viên gọi ba catalog và kiểm tra ba ID đúng một lần trong lượt phân loại, kể cả khi MV xuất hiện ở hai nguồn. Chọn một hàng gọi thêm một PLAYER riêng. P8 giữ một đề xuất tự động và có thể chờ tới deadline Search sau khi người dùng chọn một nhánh. P9 mở bảng từ RAM hoặc đi thẳng vào video hiện tại mà không đợi Search. P9 giữ tới tám hàng, với tối đa khoảng 80 KiB dữ liệu ký tự UTF-16 cho một nguồn và tám hàng, trước overhead đối tượng. Thumbnail chỉ tải khi mở bảng và mỗi ID một lần trong vòng đời bảng. Adapter tái sử dụng row. Không có số liệu latency, RSS hay pin trên điện thoại để so sánh.

## Kiểm thử và bàn giao

- 85/85 ca JVM và patcher đã qua, gồm hồi quy P1–P8 và các fixture discovery P9. Hai ca SQLite host và 241.803 chuỗi tài nguyên đã qua.
- Áp đúng bundle bàn giao vào YouTube Music 9.15.51, 9.30.53, 9.47.51 và 9.47.52. Cả bốn qua ART Android 13 trên host. 9.30.53 chạy cả 63 patch và 64 patch có tìm kiếm nền. Bản 63 patch qua thêm dexdump/D8 và ART Android 14–15. Kiểm tra DEX xác nhận marker nền đổi đúng theo cấu hình và các bridge đọc mode, chuẩn bị mode và gọi stock có mặt trong cả bốn phiên bản. Cả bốn APK gốc có resource `video_icon`.
- Ca tái hiện P8 cho hai thứ tự cập nhật Crossfade và việc nút tai nghe ở Video B dùng mô phỏng điều kiện trên source gốc. Ca màn hình đen được đối chiếu với thứ tự lời gọi trong bytecode native. Chưa xác nhận trên thiết bị thật các khung hình, tua/phát/tạm dừng, Crossfade giữa hiệu ứng, Shuffle/Repeat/Autoplay, TalkBack, Wi-Fi, Cast, Jam hoặc mạng PLAYER. Các phiên bản Android 8–12 và 16 trở lên chưa chạy ART ở P9.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Final.mpp` (19.984.719 byte, tăng 12.846 byte so với P8).
**SHA-256** `4d463baf837573d1772489ce019ae702e62281402e547f709bf10502b1edc7ec`.

## P9 Hotfix — SOURCE_OCCURRENCE_UNAVAILABLE

Base `2a8019eba35acf869df7cfb495c0e09b5d7f8f43`. Hai dòng log từ điện thoại chỉ có lý do tổng hợp, kể cả khi Crossfade tắt. Chúng chưa xác định được điều kiện thực tế đã chặn op 16 và op 17.

- **QueueAccess trên YTM 9.30.53**. Bridge trong `Lnzi;` dùng đúng storage `Lbais;` của manager. `patch_atvCurrentIndex` gọi `Lbais.a()` → `Lbaio.gc()`. Getter stock `Lbais.j()` cũng dùng `gc()` và đọc item qua `Lbaio.P(0, index)`. `patch_atvItems` đọc `Lbais.p(0)` rồi chuyển snapshot lane 0 sang mảng. `patch_atvPrimaryLane` gọi `Lbais.d(0)`. `patch_atvVideoId` gọi `Lbajo.t()`. Triển khai `Lnpz.t()` trả ID từ playback endpoint hoặc từ trường ID của renderer. ABI index/lane khớp với getter stock. Việc constructor đăng ký manager được xác nhận trong DEX. Log cũ thiếu dữ liệu để xác nhận instance nào đang giữ queue trên điện thoại.
- **Bất đồng bộ có thể tái hiện trên host**. Index phía local là trường được đọc trong `Lbaie.gc()`, danh sách và model playback được đọc/cập nhật qua đường riêng. Fixture giữ playback A khi native index còn trỏ B, sau đó phát tín hiệu index chuyển tới A. Điều kiện P9 cũ từ chối ngay ở mẫu đầu, hotfix đợi và kiểm tra lại trong ngân sách 1.000 ms hiện có của AutoSongVersion. Chỉ chờ với yêu cầu chưa ràng buộc item khi thiếu item, ID chưa khớp hoặc index/lane đổi ngay trong lúc đọc mẫu. Phải giữ đúng queue/lane, video playback và thế hệ quan sát. Recheck chỉ dùng index native, từ chối phục hồi nếu có thêm bản trùng ID. Yêu cầu đã ràng buộc item tiếp tục đòi đúng danh tính.
- **Điều kiện bản tải**. `OfflineVideoExporter.isExportable` truy vấn bản đã lưu đủ trong cơ sở dữ liệu, kể cả theo tài khoản khác. Trong DEX, `patch_atvLocal` đối chiếu enum LOCAL/REMOTE của queue. Cả hai tín hiệu đều không xác định nguồn stream đang phát. Giữ guard hiện có khi chưa xác minh được tín hiệu playback offline đủ tin cậy. `SOURCE_OFFLINE_BLOCKED` cùng `savedCopy=true` chỉ xác nhận guard bản tải đã chặn thao tác. Bài có bản tải vẫn có thể được phát trực tuyến.
- **Chẩn đoán**. Debug Log tách `SOURCE_ITEM_NULL`, `SOURCE_OCCURRENCE_MISMATCH`, `SOURCE_VIDEO_ID_MISMATCH` và `SOURCE_OFFLINE_BLOCKED`. Log có phase, index, size, trạng thái playback/queue, lane, kết quả occurrence/ID, bản trùng và cờ Crossfade. `savedCopy=null` nghĩa là DB chưa được kiểm tra ở mẫu đó. `SOURCE_ALIGNED` xác nhận đồng bộ hàng chờ ở bước recheck. Không ghi ID bài hát hoặc dữ liệu xác thực trong các dòng mới.

**Kiểm thử**. 87/87 ca JVM và patcher đã qua cùng 2/2 ca SQLite host và 241.803 chuỗi tài nguyên. Fixture kiểm tra bốn mã lỗi với cài đặt Crossfade bật/tắt, snapshot đổi index ngay trong lúc đọc, chuyển index sau tín hiệu, hủy khi nguồn mất hiệu lực và từ chối bản trùng. Bundle qua ART Android 13 trên YTM 9.15.51, 9.30.53, 9.47.51 và 9.47.52. YTM 9.30.53 qua với cấu hình 63 và 64 patch, với SDK dexdump/D8 và ART Android 14–15 bổ sung cho cấu hình 63 patch. DEX queue bridge của 9.30.53 giống bản P9. Chưa kiểm thử trên điện thoại và chưa xác nhận nguyên nhân hai lần lỗi đã báo.

**Bundle chưa ký** `/workspace/shared/downloads/Smart-Audio-Video-Switch-Final-Hotfix.mpp` (19.988.037 byte).
**SHA-256** `0a2b71299796a8f4a2a06c56eca3b150d77c62afc931d5f7cb9b02a47d936dea`.
