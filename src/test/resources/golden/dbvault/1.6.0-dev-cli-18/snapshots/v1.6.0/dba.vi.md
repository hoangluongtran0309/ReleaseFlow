# Bản phát hành v1.6.0

Theo mặc định, CLI sẽ không còn gửi mật khẩu của bạn qua kết nối http:// không mã hóa đến máy khác nữa.

## Có gì mới

Bản phát hành này gồm 1 thay đổi: 1 thay đổi bảo mật.

## 🔒 Bảo mật

- **CLI yêu cầu HTTPS cho các máy chủ từ xa trừ khi được ghi đè rõ ràng** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — Khi sử dụng dbvault-cli, các kết nối đến máy chủ từ xa qua HTTP hiện bị chặn trừ khi allow-plain-http=true hoặc DBVAULT_ALLOW_PLAIN_HTTP=true được thiết lập. Các kết nối cục bộ (localhost, 127.0.0.0/8, ::1) không bị ảnh hưởng. Vui lòng kiểm tra cấu hình CLI của bạn nếu bạn sử dụng HTTP để kết nối với các máy chủ từ xa.
