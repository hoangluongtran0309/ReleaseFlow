# Release v1.6.0

By default, the CLI no longer sends your password over plain http:// to another machine.

## What's New

This release includes 1 change: 1 security change.

## 🔒 Security

- **CLI enforces HTTPS for remote server connections by default** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — dbvault-cli now requires HTTPS for remote servers unless allow-plain-http=true or DBVAULT_ALLOW_PLAIN_HTTP=true is set. Localhost connections are not affected. Review your deployment if you use HTTP for remote CLI access.
  - If it applies to you: If you connect to a remote server over plain HTTP, switch to HTTPS or set allow-plain-http=true in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment to continue using HTTP.
