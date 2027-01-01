# Release v1.6.0

By default, the CLI no longer sends your password over plain http:// to another machine.

## What's New

This release includes 1 change: 1 security change.

## 🔒 Security

- **CLI now blocks sending passwords over plain HTTP to remote servers** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — dbvault-cli will now refuse to send the password over plain HTTP to any server except localhost, 127.0.0.0/8, or ::1. Customers connecting to remote servers over HTTP must switch to HTTPS or explicitly allow plain HTTP using allow-plain-http=true in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment. Support should advise customers to use HTTPS for security.
  - If it applies to the customer: If you connect to a remote server over plain HTTP, switch to HTTPS or set allow-plain-http=true in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment to continue using HTTP.
  - Limitations: No DNS lookup is performed for hostnames; only literal localhost, 127.0.0.0/8, and ::1 are accepted as local.
