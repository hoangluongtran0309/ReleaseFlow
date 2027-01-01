# Bản phát hành v1.6.0

Theo mặc định, CLI sẽ không còn gửi mật khẩu của bạn qua kết nối http:// không mã hóa đến máy khác nữa.

## Có gì mới

Bản phát hành này gồm 1 thay đổi: 1 thay đổi bảo mật.

## 🔒 Bảo mật

- **CLI hiện chặn việc gửi mật khẩu qua HTTP thuần túy đến các máy chủ từ xa** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — dbvault-cli hiện sẽ từ chối gửi mật khẩu qua HTTP thuần túy đến bất kỳ máy chủ nào ngoại trừ localhost, 127.0.0.0/8 hoặc ::1. Khách hàng kết nối với các máy chủ từ xa qua HTTP phải chuyển sang HTTPS hoặc cho phép rõ ràng việc sử dụng HTTP thuần túy bằng cách đặt allow-plain-http=true trong tệp cli.properties hoặc DBVAULT_ALLOW_PLAIN_HTTP=true trong biến môi trường. Bộ phận hỗ trợ nên khuyến nghị khách hàng sử dụng HTTPS để đảm bảo an ninh.
  - Nếu áp dụng cho khách hàng: Nếu bạn kết nối với máy chủ từ xa qua HTTP thuần túy, hãy chuyển sang HTTPS hoặc đặt `allow-plain-http=true` trong `cli.properties` hoặc `DBVAULT_ALLOW_PLAIN_HTTP=true` trong môi trường để tiếp tục sử dụng HTTP.
  - Giới hạn: Không thực hiện tra cứu DNS cho tên máy chủ; chỉ các giá trị cụ thể như localhost, 127.0.0.0/8 và ::1 mới được chấp nhận là địa chỉ cục bộ.
