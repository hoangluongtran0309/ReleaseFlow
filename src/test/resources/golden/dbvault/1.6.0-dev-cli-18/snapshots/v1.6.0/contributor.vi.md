# Bản phát hành v1.6.0

Theo mặc định, CLI sẽ không còn gửi mật khẩu của bạn qua kết nối http:// không mã hóa đến máy khác nữa.

## Có gì mới

Bản phát hành này gồm 1 thay đổi: 1 thay đổi bảo mật.

## 🔒 Bảo mật

- **CLI đảm bảo việc truyền mật khẩu an toàn đến các máy chủ từ xa** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — CLI hiện chặn việc gửi thông tin đăng nhập qua HTTP thuần túy đến các địa chỉ không phải địa phương, tuân theo ADR-041. Chỉ các địa chỉ cụ thể như localhost, 127.0.0.0/8 và ::1 mới được chấp nhận là địa phương. Có thể tắt tính năng này bằng cách đặt allow-plain-http=true hoặc DBVAULT_ALLOW_PLAIN_HTTP=true. Các bài kiểm thử bao quát tất cả các trường hợp, bao gồm phân tích địa chỉ và hiển thị thông báo lỗi.
  - Lý do: Để ngăn mật khẩu của người dùng bị gửi qua mạng dưới dạng không được mã hóa, từ đó nâng cao bảo mật theo mặc định.
  - Cách triển khai: CLI chỉ chấp nhận http:// cho localhost, 127.0.0.0/8 và ::1 (không tra cứu DNS). Đối với bất kỳ máy chủ nào khác, yêu cầu phải sử dụng https:// trừ khi allow-plain-http=true được thiết lập trong cli.properties hoặc DBVAULT_ALLOW_PLAIN_HTTP=true được thiết lập trong môi trường. Nếu không, CLI sẽ thoát với mã lỗi 2 trước khi gửi bất kỳ thông tin đăng nhập nào.
  - Giới hạn: Không thực hiện tra cứu DNS cho tên máy chủ; chỉ các giá trị cụ thể như localhost, 127.0.0.0/8 và ::1 mới được chấp nhận là địa chỉ cục bộ.
  - Nếu áp dụng cho bạn: Nếu bạn kết nối với máy chủ từ xa qua HTTP thuần túy, hãy chuyển sang HTTPS hoặc đặt `allow-plain-http=true` trong `cli.properties` hoặc `DBVAULT_ALLOW_PLAIN_HTTP=true` trong môi trường để tiếp tục sử dụng HTTP.
