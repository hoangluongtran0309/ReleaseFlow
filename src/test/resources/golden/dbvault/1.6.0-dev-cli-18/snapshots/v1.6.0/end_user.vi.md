# Bản phát hành v1.6.0

Theo mặc định, CLI sẽ không còn gửi mật khẩu của bạn qua kết nối http:// không mã hóa đến máy khác nữa.

## Có gì mới

Bản phát hành này gồm 1 thay đổi: 1 thay đổi bảo mật.

## 🔒 Bảo mật

- **CLI hiện chặn việc truyền mật khẩu không an toàn đến các máy chủ từ xa** — Bạn không thể sử dụng dbvault-cli để kết nối với máy chủ từ xa qua HTTP trừ khi thay đổi cài đặt. Hãy sử dụng HTTPS hoặc cập nhật cấu hình nếu cần thiết.
  - Nếu áp dụng cho bạn: Nếu bạn kết nối với máy chủ từ xa qua HTTP thuần túy, hãy chuyển sang HTTPS hoặc đặt `allow-plain-http=true` trong `cli.properties` hoặc `DBVAULT_ALLOW_PLAIN_HTTP=true` trong môi trường để tiếp tục sử dụng HTTP.
