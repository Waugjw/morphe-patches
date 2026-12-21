# Smart Downloads 2.0

## Phiên bản một bài

1. Dùng công tắc và thanh trượt YouTube Music cho phiên hiện tại. `hmi.g()` và `hmi.c()` đọc qua `Ljll`, lớp tự thêm tiền tố tài khoản vào khóa cài đặt. Hàng đợi thử có tối đa một bài và tôn trọng giới hạn trên thanh trượt. Kiểm tra lại phiên và điều kiện Wi-Fi, pin, sạc và dung lượng trước khi bắt đầu.
2. Xếp hạng ứng viên từ hồ sơ nghe cục bộ, Home và Mix. Bỏ qua bài đã có bản tải hoặc đang được tải. Chỉ gửi lệnh tải nguyên bản do dịch vụ cấp cho đúng bài và phiên, qua đường giữ nguyên kiểm tra quyền. `HistorySelector.audio()` hiện chỉ nhận diện bài từ watch endpoint. `aboz.K()` trả metadata, còn `saveVideoCommand()` tự đặt `offlineable=true`. Chưa có đầu vào đã xác minh cho bước gửi lệnh.
3. Dùng sự kiện của bộ tải để đếm bài đang truyền và đã hoàn tất. Thông báo Android và danh sách cùng đọc trạng thái của một tác vụ. Hiện phần trăm khi bộ tải cung cấp số byte đã truyền và tổng kích thước. Khi chưa có tổng kích thước, hiển thị tiến trình không xác định. Xác nhận native hoàn tất và xác nhận phát ngoại tuyến là hai mốc riêng.
4. Chỉ đưa bài vào mục có thể phát ngoại tuyến sau khi xác minh bản tải đầy đủ và trình phát dùng được nguồn offline có quyền hợp lệ. Gắn điều hướng vào Thư viện > Tải xuống > Tải xuống thông minh khi có thể định tuyến danh sách, ảnh bìa, phát nhạc và thao tác theo đúng nguồn dữ liệu. Nếu dùng bộ sưu tập Morphe, nó chỉ lưu tham chiếu và trạng thái của bài thuộc Morphe. PPSDST và PPSV tiếp tục do Google quản lý.
5. Phát qua trình phát native và giữ đường đồng bộ lịch sử của ứng dụng khi có Internet. Đọc `FEmusic_history` phục vụ lựa chọn bài. Việc này độc lập với xác minh lượt nghe offline đã được đồng bộ sau khi kết nối lại.

## Điều kiện bàn giao

Trên cùng một phiên, xác minh một ứng viên đủ quyền đi qua hàng đợi native, truyền dữ liệu và hoàn tất. Thông báo, số bài và danh sách phải phản ánh cùng tiến trình. Sau đó ngắt mạng, mở bài từ bộ sưu tập và xác nhận phát được. Kết nối lại và đối chiếu lịch sử đồng bộ qua ứng dụng. Kiểm tra PPSV/PPSDST và các bài tải sẵn vẫn còn nguyên. Thử thêm một trường hợp đổi tài khoản hoặc mất quyền để xác minh tác vụ dừng an toàn.

Hiện tại DEX 9.50.51 cho thấy ứng viên có video ID nhưng chưa có lệnh tải nguyên bản đã xác minh. Bước 2 vẫn là điều kiện để triển khai và bàn giao bản thử.
