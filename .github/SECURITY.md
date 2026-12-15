# Security Policy

## Supported Versions

Security fixes target the current `1.3.x` release line. Older versions are not maintained once a newer minor release is available.

| Version | Supported | Notes |
| --- | --- | --- |
| `1.3.x` | Yes | Latest release: `v1.3.4` |
| `< 1.3.0` | No | Update to the latest release in GitHub Releases |

## Security Scope

Issues in the following areas are particularly relevant to YTMusic 2.0:

- WebView `@JavascriptInterface` bridges, URL routing, and request interception under `webview/`
- Android intents, foreground service controls, and `FileProvider` media access under `Download/YTMusic2/`
- Checksum verification and extraction of bundled or updated `yt-dlp` and `FFmpeg` binaries

## Reporting a Vulnerability

Please do not open a public GitHub issue for suspected security vulnerabilities.

Instead, submit a private report through [GitHub Security Advisories](https://github.com/bagas39/ytmusic2.0/security/advisories/new) or reach out to `@bagas39` (`https://github.com/bagas39`) privately.

When reporting an issue, please include:

- App version (for example, `v1.3.4`)
- Android version and device model
- Clear reproduction steps or a minimal proof of concept
- Affected component and potential impact

Reports are reviewed on a best-effort basis by a solo maintainer. There is no formal response SLA or bug bounty program.
