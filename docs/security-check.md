# Báo cáo kiểm toán bảo mật Bếp Nhà Android

- **Ngày rà soát** 03/12/2026
- **Phiên bản** Bếp Nhà Android `0.3.0-native`
- **Phạm vi** Đợt 3B của Kế hoạch Nâng cấp Bảo mật

## 1. Phạm vi và mô hình mối đe dọa (Audit Scope)

| Dữ liệu hoặc bề mặt | Mối đe dọa |
| --- | --- |
| Hồ sơ gia đình, dị ứng, chế độ ăn và thông tin sức khỏe | Dữ liệu có thể bị đọc từ tệp lưu cục bộ, bản sao lưu hoặc thiết bị dùng chung, thất lạc. |
| Lịch sử trò chuyện, nhắc nhở và hẹn giờ | Nội dung riêng tư có thể lộ qua thông báo màn hình khóa, ảnh chụp màn hình hoặc khi người khác mở lại ứng dụng. |
| Trợ lý AI trực tuyến và phiên nấu ăn trực tiếp | Câu hỏi, ngữ cảnh bữa ăn, lịch sử gần đây và âm thanh trong phiên trực tiếp đi qua ranh giới thiết bị. Văn bản tự do có thể chứa thông tin nhận dạng và sức khỏe. Yêu cầu dồn dập có thể làm cạn hạn mức dịch vụ. |
| Tra cứu dinh dưỡng USDA FoodData Central (FDC) | Dịch vụ nhận nội dung tra cứu nguyên liệu. Khóa API đặt trong URL có thể lọt vào nhật ký. Chuyển hướng có thể đưa yêu cầu tới máy chủ khác, còn phản hồi quá lớn có thể làm tăng mức sử dụng bộ nhớ. |
| Kho mã và bản phát hành | Cấu hình Firebase, khóa API hoặc keystore ký ứng dụng có thể bị đưa vào Git. Nhật ký bản phát hành có thể làm lộ dữ liệu vận hành. |

## 2. Các lớp phòng thủ đã triển khai (Findings)

### Mã hóa dữ liệu lưu cục bộ

`LocalCipher` dùng AES-256-GCM với khóa lưu trong Android Keystore và IV mới cho mỗi lần mã hóa. `PlannerStorage`, `ChatStore` và `ReminderStore` dùng lớp này để lưu hồ sơ và kế hoạch, lịch sử trò chuyện, cùng dữ liệu nhắc nhở. Khi đọc bản cũ, các kho tự di trú dữ liệu văn bản rõ và chỉ thay thế giá trị cũ sau khi ghi bản mã thành công. Manifest tắt sao lưu ứng dụng bằng `allowBackup="false"`.

### Bảo vệ dữ liệu truyền qua mạng và tương tác AI

- Công tắc AI trực tuyến cho phép chuyển trợ lý sang chế độ chỉ dùng trên máy (`LOCAL_ONLY`). Ở chế độ này, câu hỏi được xử lý cục bộ và luồng nấu ăn trực tiếp qua Gemini bị tắt. AI trực tuyến và tính năng ẩn thông tin nhận dạng cá nhân (PII) được bật mặc định.
- Khi bật ẩn PII, `PrivacyRedactor` che các mẫu nhận dạng như email và số điện thoại trong dữ liệu văn bản gửi tới AI, gồm câu hỏi, các trường ngữ cảnh liên quan và kết quả công cụ. `AiRateLimiter` giới hạn tần suất gọi AI để giảm nguy cơ lạm dụng hạn mức.
- Manifest tham chiếu Network Security Config. Cấu hình chặn lưu lượng cleartext, yêu cầu HTTPS cho các kết nối web và chỉ tin CA hệ thống.
- `UsdaFdcClient` gửi khóa qua header `X-Api-Key`, chặn chuyển hướng HTTP và giới hạn phần thân phản hồi ở 256 KB (262.144 byte).

### Bảo vệ thiết bị và trải nghiệm cho người lớn tuổi

- Khi người dùng bật khóa ứng dụng, `AppLockManager` dùng sinh trắc học hoặc thông tin xác thực khóa màn hình Android như PIN. Ứng dụng yêu cầu mở khóa khi khởi động và khi trở lại sau hơn 30 giây ở nền.
- Tùy chọn bảo vệ màn hình dùng `FLAG_SECURE` để hạn chế chụp và ghi màn hình. Khóa ứng dụng và bảo vệ màn hình đều tắt mặc định.
- Thông báo nhắc nhở dùng `VISIBILITY_PRIVATE` để Android che nội dung trên màn hình khóa theo cài đặt thiết bị. Các receiver khai báo trong manifest đều đặt `android:exported="false"`.
- Tùy chọn xóa toàn bộ dữ liệu trên máy yêu cầu xác nhận qua hai hộp thoại trước khi gọi `wipeAllLocalData`. Thao tác xóa dữ liệu ứng dụng trên thiết bị, gồm hồ sơ, kế hoạch, trò chuyện và nhắc nhở, đồng thời hủy các lịch nhắc đang hoạt động.

### Cứng hóa bản release

Bản `release` bật `minifyEnabled true` và `shrinkResources true` để R8 thu gọn mã và loại tài nguyên dư thừa. Quy tắc ProGuard cho phép R8 loại các lời gọi `Log.v`, `Log.d` và `Log.i`. Các mẫu bỏ qua của Git bao phủ `app/google-services.json`, `*.jks` và `*.keystore`.

## 3. Giới hạn của bản demo

- Bản debug/demo có thể dùng Firebase App Check Debug Provider khi cấu hình Firebase. Khi phát hành production, cần tích hợp Play Integrity, bật thực thi App Check cho dịch vụ Firebase liên quan và ký bản release bằng keystore phát hành riêng.
- Bộ lọc PII nhận diện theo mẫu. Văn bản tự do, ngữ cảnh sức khỏe và âm thanh gửi trực tuyến vẫn có thể tiết lộ thông tin nhạy cảm. Phạm vi của thao tác xóa trong ứng dụng là dữ liệu trên thiết bị. Dữ liệu đã gửi tới nhà cung cấp chịu chính sách của dịch vụ đó.
- Kiểm tra tĩnh áp dụng cho cấu hình và mã nguồn hiện tại. Việc xác nhận hành vi Keystore, khóa màn hình và lịch nhắc cần kiểm thử trên thiết bị hoặc trình giả lập phù hợp.

## 4. Danh mục kiểm tra tự động

| Kiểm tra | Phạm vi |
| --- | --- |
| `testDebugUnitTest` | Kiểm thử JVM bản debug, gồm các ca bảo mật trong `SecurityHardeningTest`. |
| `lintDebug` | Phân tích tĩnh mã, tài nguyên và manifest của bản debug. |
| `assembleRelease` | Xác nhận bản release có thể đóng gói với cấu hình R8 và thu gọn tài nguyên. |
| `NativeStorageTest` | Kiểm thử có thiết bị hoặc trình giả lập, gồm đọc/ghi dữ liệu, di trú văn bản rõ của hồ sơ và trò chuyện, và hủy lịch nhắc Android. |
| `pytest tests/test_security.py` | Giữ các kiểm tra kho Python và bổ sung kiểm tra manifest, cấu hình mạng, cấu hình release, quy tắc bỏ qua của Git, trạng thái theo dõi cấu hình Firebase và mẫu khóa trong mã Android. |

Đợt 3B chạy bộ pytest trên. Các tác vụ Gradle và kiểm thử trên thiết bị nằm trong danh mục xác minh Android.
