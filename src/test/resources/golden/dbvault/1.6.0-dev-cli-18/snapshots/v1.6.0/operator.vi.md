# Bản phát hành v1.6.0

Theo mặc định, CLI sẽ không còn gửi mật khẩu của bạn qua kết nối http:// không mã hóa đến máy khác nữa.

## Có gì mới

Bản phát hành này gồm 1 thay đổi: 1 thay đổi bảo mật.

## 🔒 Bảo mật

- **CLI bắt buộc sử dụng HTTPS cho các kết nối máy chủ từ xa theo mặc định** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — dbvault-cli hiện yêu cầu HTTPS cho các máy chủ từ xa, trừ khi allow-plain-http=true hoặc DBVAULT_ALLOW_PLAIN_HTTP=true được thiết lập. Các kết nối localhost không bị ảnh hưởng. Hãy kiểm tra lại triển khai của bạn nếu bạn sử dụng HTTP để truy cập CLI từ xa.
  - Nếu áp dụng cho bạn: Nếu bạn kết nối với máy chủ từ xa qua HTTP thuần túy, hãy chuyển sang HTTPS hoặc đặt `allow-plain-http=true` trong `cli.properties` hoặc `DBVAULT_ALLOW_PLAIN_HTTP=true` trong môi trường để tiếp tục sử dụng HTTP.
