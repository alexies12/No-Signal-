# Contributing to No Signal

Thank you for your interest in improving **No Signal**! Bug reports, testing notes from real Android phones, documentation fixes, and pull requests are all welcome.

## Guiding Principles

- **Offline first:** Never add required internet calls, cloud logins, tracking, or analytics.
- **Privacy by default:** Keep all peer-to-peer traffic end-to-end encrypted; never add plaintext fallbacks.
- **Real functionality only:** Avoid fake/mocked transport data or dead-end buttons.
- **Accessible & clear UI:** Keep copy plain and calm, maintain generous touch targets, and follow Material 3 light-theme warmth.
- **No secrets in commits:** Never commit `.keystore`, `.jks`, `debug.keystore.base64`, `.env`, `.nsbak`, or `google-services.json` files.

## Ways to Help

1. **Test on real phones:** Wi-Fi Direct behaves differently across Android versions and manufacturers. Testing 2–8 phone groups and filing clear bug reports is hugely helpful.
2. **Report bugs:** Use the **Bug report** issue template and include your Android version, phone models, and steps to reproduce.
3. **Suggest features:** Use the **Feature request** template to explain the real-world offline problem you want to solve.
4. **Submit code changes (Pull Requests):**
   - Fork the repository and create a branch from `main` (for example, `fix/qr-scan-focus` or `feat/battery-warning`).
   - Keep changes focused and small so they are easy to review.
   - Verify the app builds locally (`./gradlew assembleDebug`) and unit tests pass (`./gradlew :app:testDebugUnitTest --tests "com.example.E2eeCryptoTest"`).
   - Open a Pull Request describing what changed and how you tested it.

## Note on Database & Signing Changes

- Never enable destructive Room migrations; add explicit schema migrations so existing users keep their data.
- Do not change `applicationId` or commit personal signing keys.

## License for Contributions

By submitting a contribution (code, assets, or documentation) to this repository, you agree that your contribution may be distributed by `@alexyemi12` under the project's license ([PolyForm Noncommercial License 1.0.0](./LICENSE)) and that you have the right to submit it.

## Community Standards

Please read and follow the [Code of Conduct](./CODE_OF_CONDUCT.md) in all issues, discussions, and pull requests.
