# DiPlay for Geely Monjaro

English | [Русский](README.ru.md)

Independent fork of [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay) (GPL-3.0) for the Geely Monjaro KX11 head unit (ECARX, Android 9).
It builds on the Geely work in [kuanysh-baltagarayev/DiPlay](https://github.com/kuanysh-baltagarayev/DiPlay).

- Car builds keep the package `com.shihab.diplay`, because MConfig+ sends its DiPlay actions to that package.
- Upstream changes are ported by hand. Features that worked only on BYD (windshield HUD and cluster output, DiLink cluster routes, ambient lighting, vehicle data over ADB) are removed.
- MFi authentication files are never committed. Car builds read them from `DIPLAY_AUTH_ASSETS_DIR`.
- Like upstream releases, the release APK contains the experimental accessory identity from public Carlinkit firmware (`assets/offline-mfi/`); without it the iPhone refuses to connect.
- Version: the fork's own `MAJOR.MINOR.BUILD` (1.0.14 is build 014), set in `gradle.properties` (`diplayVersion`, `diplayBuild`). The build number grows by one with every car build and starts again at 0 with a new `MAJOR.MINOR` (1.1.0 follows 1.0.17); About shows the upstream version it is based on.
- Updates: the car build checks this repository's public GitHub releases every hour, without a token. A release is tagged `v1.0.14` and carries `DiPlay-1.0.14-geely.apk` and `SHA256SUMS.txt`; `scripts/publish-release.sh` publishes one with `gh`. Pre-releases are not offered to cars. Every build must be signed with the same key.
- License: GPL-3.0 (see [LICENSE](LICENSE)). Original copyright notices are kept.

## Install

Install DiPlay on the **car**, not the iPhone. Download `DiPlay-<version>-geely.apk` from the [latest release](https://github.com/harms-danil/DiPlay-Monjaro/releases/latest) and install it on the head unit; later versions arrive through **Settings → About**. Connect with a USB data cable or wirelessly over Wi-Fi Direct, the car hotspot or Existing Wi-Fi / Same LAN. See [Install and connect](docs/INSTALL.md).

![DiPlay home](site/assets/home.png)

## What it does on the Monjaro

- Wired and wireless CarPlay with local authentication.
- The car's speed and gear for the iPhone, meant to help navigation in tunnels (not yet confirmed). The KX11 has no working GPS receiver, so no position is sent; see [car data](docs/CAR_INTEGRATION.md).
- Steering-wheel keys for Siri, CarPlay's joystick and map zoom.
- The CarPlay map on the dashboard, over all of it or between the round dials of a dashboard app such as mSpeed (on by default where the head unit supports it), and, off by default, on the HUD, where its background can be darkened: **Settings → Navigation**. Direct video output, low-latency decoding (**Settings → Display**) and buffered music (**Settings → Audio**) are on by default on a Geely head unit.
- Features under test on **Settings → Experiments**, off by default: MConfig+ commands that open CarPlay screens, music and calls on the cluster, and more.
- Local diagnostic reports. They are sent only if you share them.

This is **not an Apple-certified product**. The APK bundles an experimental accessory identity recovered from public Carlinkit firmware, not a newly provisioned MFi identity for DiPlay. A bundled private key is extractable. Acceptance after future iOS updates is not guaranteed.

## Reporting a problem

Reproduce the problem on the latest release, then use **Settings → Diagnostics → Save diagnostic report**. Review the `.txt` and attach it to an [issue](https://github.com/harms-danil/DiPlay-Monjaro/issues). Include the head-unit firmware, iPhone and iOS version, wired or wireless, the steps and the time of the failure. Never post your hotspot password.

## Documentation

[Existing Wi-Fi / Same LAN](docs/EXISTING_WIFI.md) keeps the iPhone and head unit
on an external router. See the guide for setup, build requirements and validation.

- [Install and connect](docs/INSTALL.md)
- [Compatibility and troubleshooting](docs/COMPATIBILITY.md)
- [Smooth wireless CarPlay](docs/SMOOTH_WIRELESS.md)
- [Privacy and diagnostic reports](docs/PRIVACY.md)
- [Build from source](docs/BUILD.md) — select `mobile` for the main DiPlay app; `maphost` is a map sample.
- [Validation](docs/VALIDATION.md)
- [Release notes](CHANGELOG.md)
- [Credits and licenses](docs/THIRD_PARTY_NOTICES.md)

The app and the website are in English and Russian. Choose the app language in Settings; on Android 13+, it stays synchronized with Android’s per-app language setting. Any other system language shows the English text.

## Source and credits

Based on [xcertplay](https://github.com/shilapi/xcertplay), GPL-3.0. The home/settings UI and website adapt [DiAuto](https://github.com/shihabal3amri/DiAuto), AGPL-3.0; that license is included in `docs/licenses`. Preserve those notices when distributing modifications. CarPlay and its icon belong to Apple Inc.; no Apple or BYD affiliation or endorsement is implied.

This repository starts with a clean public source snapshot. Local research, tester reports and release-signing secrets are excluded. The complete source corresponding to the APK is provided with every release; experimental runtime identity assets are described separately in the build instructions and notices.

## Local release packaging

The release APK intentionally contains the experimental accessory identity. The Git repository and source archive exclude all accessory and Android signing keys; tests generate synthetic identities at runtime. Source/CI builds omit runtime identity assets by default. Local release builds explicitly select an external asset directory. Publishing the APK makes its bundled identity extractable; building locally does not preserve that identity's confidentiality.
