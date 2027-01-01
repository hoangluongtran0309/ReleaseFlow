# Release v1.6.0

By default, the CLI no longer sends your password over plain http:// to another machine.

## What's New

This release includes 1 change: 1 security change.

## 🔒 Security

- **CLI blocks sending passwords over HTTP to remote servers by default** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — Customers using dbvault-cli to connect to remote servers over HTTP will now see an error unless they use HTTPS or explicitly allow plain HTTP. Advise customers to use HTTPS for security, or guide them to set allow-plain-http=true in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment if they must use HTTP.
  - If it applies to you: If you connect to a remote server over plain HTTP, switch to HTTPS or set allow-plain-http=true in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment to continue using HTTP.
  - Limitations: No DNS lookup is performed for hostnames; only literal localhost, 127.0.0.0/8, and ::1 are accepted as local.
