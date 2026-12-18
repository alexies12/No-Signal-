# Security Policy

Security and privacy matter deeply for an offline family-safety app. Thank you for helping keep **No Signal** safe responsibly.

## Supported Versions

| Version | Supported |
| :--- | :---: |
| `2.x` (latest) | Yes |
| `< 2.0` | No — please upgrade to the latest release |

## How to Report a Vulnerability

Please **do not** open a public GitHub issue for a security vulnerability, encryption flaw, or privacy leak.

Instead, report it privately using **GitHub Private Vulnerability Reporting** on this repository:

1. Open the **Security** tab at the top of this repository.
2. Select **Advisories**.
3. Click **Report a vulnerability** and share:
   - A clear description of the issue and potential impact.
   - Steps to reproduce (including Android version and device model, if relevant).
   - Any suggested fix or mitigation, if you have one.

If Private Vulnerability Reporting has not been enabled yet, please open a minimal issue asking `@alexyemi12` to enable it—without posting exploit details publicly.

## Security Model at a Glance

- **100% offline:** No accounts, cloud databases, backend servers, ads, or analytics.
- **On-device key storage:** Private keys, recovery phrases, and family group keys are stored encrypted using Android KeyStore.
- **End-to-end encryption:** Direct messages, family invites, and group messages are encrypted and authenticated before leaving the device.
- **Identity verification:** Handshakes verify key ownership, warn on unexpected key changes for already-paired contacts, and support face-to-face 24-digit safety number comparison.
- **Bounded transport & backups:** Incoming Wi-Fi Direct packets are size-capped and connection-limited, relay storage is capped, and portable `.nsbak` backups require a user password and integrity verification before restoring.

## Important Caveat

No Signal is provided **as-is** for non-commercial personal and community use and has not undergone a formal independent cryptographic audit. Do not rely on it as your sole means of communication in life-threatening emergencies.
