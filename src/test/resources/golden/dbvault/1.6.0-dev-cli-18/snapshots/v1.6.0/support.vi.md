# Bản phát hành v1.6.0

Theo mặc định, CLI sẽ không còn gửi mật khẩu của bạn qua kết nối http:// không mã hóa đến máy khác nữa.

## Có gì mới

Bản phát hành này gồm 1 thay đổi: 1 thay đổi bảo mật.

## 🔒 Bảo mật

- **CLI mặc định chặn việc gửi mật khẩu qua HTTP đến các máy chủ từ xa** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — Khách hàng sử dụng dbvault-cli để kết nối với các máy chủ từ xa qua HTTP giờ đây sẽ gặp lỗi trừ khi họ sử dụng HTTPS hoặc cho phép rõ ràng việc sử dụng HTTP thuần túy. Hãy khuyên khách hàng sử dụng HTTPS để đảm bảo an toàn, hoặc hướng dẫn họ thiết lập `allow-plain-http=true` trong `cli.properties` hoặc `DBVAULT_ALLOW_PLAIN_HTTP=true` trong biến môi trường nếu họ bắt buộc phải sử dụng HTTP.
  - Nếu áp dụng cho bạn: Nếu bạn kết nối với máy chủ từ xa qua HTTP thuần túy, hãy chuyển sang HTTPS hoặc đặt `allow-plain-http=true` trong `cli.properties` hoặc `DBVAULT_ALLOW_PLAIN_HTTP=true` trong môi trường để tiếp tục sử dụng HTTP.
  - Giới hạn: Không thực hiện tra cứu DNS cho tên máy chủ; chỉ các giá trị cụ thể như localhost, 127.0.0.0/8 và ::1 mới được chấp nhận là địa chỉ cục bộ.
