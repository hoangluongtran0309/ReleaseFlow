# Release v1.6.0

By default, the CLI no longer sends your password over plain http:// to another machine.

## What's New

This release includes 1 change: 1 security change.

## 🔒 Security

- **CLI requires HTTPS for remote servers unless explicitly overridden** ([!18](https://gitlab.com/dbvault1/dbvault-cli/-/merge_requests/18)) — When using dbvault-cli, connections to remote servers over HTTP are now blocked unless allow-plain-http=true or DBVAULT_ALLOW_PLAIN_HTTP=true is set. Local connections (localhost, 127.0.0.0/8, ::1) are unaffected. Check your CLI configuration if you use HTTP to connect to remote servers.
