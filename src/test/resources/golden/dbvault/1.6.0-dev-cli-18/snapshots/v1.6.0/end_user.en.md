# Release v1.6.0

By default, the CLI no longer sends your password over plain http:// to another machine.

## What's New

This release includes 1 change: 1 security change.

## 🔒 Security

- **CLI now blocks insecure password transmission to remote servers** — You can no longer use dbvault-cli to connect to a remote server over HTTP unless you change a setting. Use HTTPS or update your configuration if needed.
  - If it applies to you: If you connect to a remote server over plain HTTP, switch to HTTPS or set allow-plain-http=true in cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment to continue using HTTP.
