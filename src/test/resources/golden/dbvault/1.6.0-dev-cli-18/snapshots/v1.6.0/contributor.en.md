# Release v1.6.0

By default, the CLI no longer sends your password over plain http:// to another machine.

## What's New

This release includes 1 change: 1 security change.

## 🔒 Security

- **CLI enforces secure password transmission to remote servers** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — The CLI now blocks sending credentials over plain HTTP to non-local addresses, following ADR-041. Only literal localhost, 127.0.0.0/8, and ::1 are accepted as local. Opt-out is possible via allow-plain-http=true or DBVAULT_ALLOW_PLAIN_HTTP=true. Tests cover all cases, including address parsing and error messaging.
  - Why: To prevent the user's password from being sent unencrypted over the network, improving security by default.
  - Implementation: The CLI accepts http:// only for localhost, 127.0.0.0/8, and ::1 (no DNS lookup). For any other host, https:// is required unless allow-plain-http=true is set in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true is set in the environment. Otherwise, the CLI exits with code 2 before sending any credentials.
  - Limitations: No DNS lookup is performed for hostnames; only literal localhost, 127.0.0.0/8, and ::1 are accepted as local.
  - If it applies to you: If you connect to a remote server over plain HTTP, switch to HTTPS or set allow-plain-http=true in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment to continue using HTTP.
