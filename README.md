<p align="center">
  <img src="brand/icon.png" width="120" alt="Band OTP icon">
</p>

<h1 align="center">Band OTP</h1>

<p align="center">Offline TOTP codes on the Xiaomi Smart Band 9, with a small Android app that fills the band from a 2FAS backup.</p>

<p align="center">
  <a href="#features">Features</a> |
  <a href="#what-this-fork-adds">What this fork adds</a> |
  <a href="#usage">Usage</a> |
  <a href="#development-and-build">Development and build</a> |
  <a href="#security-notes">Security notes</a>
</p>

## Introduction

Band OTP is a TOTP (Time-based One-Time Password) viewer that runs on the band. It receives the accounts from the companion Android app and calculates the codes on the band itself, so looking up a code needs no phone and no network.

This is a fork of [BandOTP (腕码) by lin945](https://github.com/lin945/mi_band_mfa). The band app is a [Xiaomi Vela quick app](https://iot.mi.com/vela/quickapp); its package name is `ovtk.bandotp` and its minimum platform version is `1000`.

Unlike the original, this repository holds both halves:

| Folder | What it is |
| --- | --- |
| `src/` | The band quick app (forked from the original). |
| `android/` | A companion Android app written for this fork. It imports a [2FAS](https://2fas.com) backup file and sends the accounts to the band. |

The layout is made for the Xiaomi Smart Band 9 (192 x 490). It has been used on that band only; other Vela devices are untested.

## Features

- Generates TOTP codes on the band, with SHA-1 or SHA-256.
- 6 to 8 digit codes and periods from 15 to 120 seconds.
- The code shows how long it is still valid: green, yellow at 10 seconds, red at 5 seconds, with the seconds left underneath.
- One account per screen or two; swipe up and down to move between accounts.
- Accounts grouped by category.
- A detail page with the account, category, algorithm, digits, period and a masked secret.
- Optional 4-digit PIN lock, asked each time the app is opened.
- Light and dark theme.
- Accounts are synced over `system.interconnect` and kept in the band's storage, so the codes keep working when the phone is away.

## What this fork adds

Band app:

- English interface.
- A layout sized for the Band 9 screen: a large Menu tap area, larger codes whose size follows the number of digits, a scrolling menu.
- SHA-256 accounts in addition to SHA-1.
- The progress bar is replaced by the colour-changing code (the bar animation stuttered on the Band 9).
- A short vibration confirms each tap.
- PIN lock: Menu › PIN lock. Five wrong tries start a 30-second wait that grows with further wrong tries.
- The band confirms each sync to the phone and answers a connection test.
- The band no longer sends stored secrets back to the phone on request.
- A new icon, shared with the Android app.

Android app (new):

- Imports a 2FAS backup file, plain or password-protected, and sends its accounts to the band in one step.
- Remove single accounts from the list before sending, or erase all accounts on the band.
- No internet permission, and no accounts are stored on the phone: the secrets are held in memory only while the app is open.
- Optional app lock with a PIN and fingerprint unlock.
- Plain Java with no third-party libraries besides Xiaomi's wearable SDK.

## Usage

### 1. Install the band app

Build the `.rpk` as described below, then install it on the band with a tool that installs Vela quick apps, such as [AstroBox](https://astrobox.online).

### 2. Install the Android app

Build the APK as described below and install it. It must be signed with the **same key** as the `.rpk`. The band only talks to a phone app with the same package name and the same signing certificate, so an `.rpk` and an APK from different builders do not work together.

The phone needs Mi Fitness with the band connected; the two apps talk through it.

### 3. Send your accounts

1. In 2FAS: Settings › 2FAS Backup › Export to file.
2. Open Band OTP on the band and leave it open.
3. In the Android app: grant the permission Mi Fitness asks for, choose the backup file, remove any account you do not want on the band, then send.
4. The app reports how many accounts the band saved. Delete the exported file afterwards if it has no password.

Sending replaces the band's list. To remove an account from the band later, load the backup again, remove the account from the list and send.

The band accepts a snapshot of this form:

```json
{
  "type": "mfa_config_snapshot",
  "version": 1,
  "sentAt": 1760000000000,
  "configs": [
    {
      "id": "a0",
      "issuer": "GitHub",
      "accountName": "name@example.com",
      "category": "Work",
      "secret": "BASE32SECRET",
      "digits": 6,
      "period": 30,
      "algorithm": "SHA1",
      "updatedAt": 1760000000000
    }
  ]
}
```

| Field | Required | Meaning |
| --- | --- | --- |
| `id` | no | Unique id of the account; generated when missing. |
| `issuer` | no | Service name, for example `GitHub`. |
| `accountName` | no | Account name or email. |
| `category` | no | Category name; `Default` when missing. |
| `secret` | yes | The TOTP secret, Base32. |
| `digits` | no | 6 to 8, default 6. |
| `period` | no | 15 to 120 seconds, default 30. |
| `algorithm` | no | `SHA1` or `SHA256`, default `SHA1`. |
| `updatedAt` | no | Time the entry was last changed. |

Other messages: the phone may send `{"type":"mfa_ping"}`, which the band answers with `{"type":"mfa_pong","count":n}`. After a snapshot the band answers `{"type":"mfa_config_saved","count":n}` or `{"type":"mfa_config_error","reason":"storage"}`.

### 4. Read codes on the band

1. Open Band OTP. If a PIN is set, enter it.
2. Swipe up or down to move between accounts; swipe left or right to leave the app.
3. Tap the top of the screen to open the menu: category, one or two cards, theme, PIN lock, exit, about.
4. Tap an account to see its details; swipe right to go back.

## Development and build

### The signing key

The band app and the Android app must be signed with the same key. Make one once and keep it private; the repository ignores these files.

```bash
# 1. A PKCS12 keystore for the Android app
keytool -genkeypair -alias bandotp -keyalg RSA -keysize 2048 -validity 10000 \
  -storetype PKCS12 -keystore android/release.p12

# 2. The same key and certificate as PEM files for the band app
mkdir sign
openssl pkcs12 -in android/release.p12 -nocerts -nodes -out sign/private.pem
openssl pkcs12 -in android/release.p12 -clcerts -nokeys -out sign/certificate.pem
```

Then copy `android/keystore.properties.example` to `android/keystore.properties` and fill in the keystore password and alias.

If you change the package name, change it in both `src/manifest.json` (`package`) and `android/app/build.gradle` (`namespace` and `applicationId`), and move the Java sources to match.

### Build the band app (.rpk)

Requirements: Node.js and npm.

```bash
npm install
npm test          # TOTP against the RFC 6238 vectors, and the PIN logic
npm run release   # signed package in dist/
```

The release command needs `sign/private.pem` and `sign/certificate.pem`. `npm run build` makes a debug build instead.

When you install a new build over an old one, raise `versionCode` in `src/manifest.json`. If you change the icon, give the file a new name as well: the band remembers the old icon by file name.

### Build the Android app (.apk)

Requirements:

- JDK 17.
- Android SDK with platform 36 and its build tools. Point to it with the `ANDROID_HOME` environment variable, or with a file `android/local.properties` containing `sdk.dir=/path/to/Android/Sdk`.
- Xiaomi's wearable SDK, `xms-wearable-lib_1.4_release.aar`, placed in `android/app/libs/`. It is not included here. The [original Android app](https://github.com/lin945/mi_band_mfa_android/tree/master/app/libs) carries a copy, and Xiaomi publishes it for wearable developers.
- The keystore and `android/keystore.properties` from the section above.

Build:

```bash
cd android
./gradlew :app:assembleRelease
```

On Windows you can also run `android\build.ps1`, which picks a JDK 17 that Gradle downloaded and keeps temp files inside the project.

The APK is written to `android/app/build/outputs/apk/release/BandOTP-1.0.apk`. Install it with:

```bash
adb install -r android/app/build/outputs/apk/release/BandOTP-1.0.apk
```

The app targets Android 12 and newer (`minSdk 31`).

### The icon

`brand/make_icon.py` draws the icon (it needs Python with Pillow) and writes the band's 100 x 100 PNG:

```bash
python brand/make_icon.py src/common/icon-ring.png 100
```

The Android app uses the same shapes as a vector in `android/app/src/main/res/drawable/ic_launcher_foreground.xml`; change both together.

## Project structure

```text
src/
├── app.ux                      # app entry
├── manifest.json               # quick app metadata and page routes
├── common/
│   ├── icon-ring.png           # app icon
│   └── scripts/
│       ├── totp.js             # TOTP, SHA-1 and SHA-256
│       ├── mfaConfig.js        # snapshot parsing, validation and storage
│       ├── pinLogic.js         # PIN hashing and wrong-try lockout
│       ├── pinStore.js         # PIN storage
│       └── feedback.js         # tap vibration
└── pages/
    ├── index/                  # codes, and the PIN prompt when locked
    ├── detail/                 # one account's details
    ├── menu/                   # settings menu
    ├── category/               # category picker
    ├── pin/                    # set, change or turn off the PIN
    └── copyright/              # about
android/
└── app/src/main/java/ovtk/bandotp/
    ├── MainActivity.java       # the one screen, and the lock screen
    ├── TwoFasBackup.java       # reads plain and encrypted 2FAS backups
    ├── BandLink.java           # messages to and from the band
    ├── Account.java            # one TOTP account
    └── AppLock.java            # PIN and fingerprint lock
test/                           # Node checks for totp.js and pinLogic.js
brand/                          # icon source
```

## Security notes

- A TOTP secret is a sensitive credential: whoever has it can generate your codes. Sync only between devices you trust.
- The band stores the synced accounts in its own storage so it can work offline. They are **not encrypted**. Uninstalling the band app removes them.
- The band's PIN hides the codes from someone who picks up the band. It does not protect against someone who can read the band's storage.
- The band shows only a masked secret, and it does not send secrets back to the phone.
- The Android app has no internet permission and keeps no accounts. Its only permission is the one for the fingerprint prompt.
- An exported 2FAS backup without a password contains your secrets in plain text. Delete it after sending.
- Forgot the band PIN: uninstall the band app, install it again and resend the accounts. Forgot the Android app's PIN: clear the app's data in Android settings.
- Before you sell, hand over or send in the band, uninstall the band app or erase its accounts from the phone app.

## Credits

- [BandOTP by lin945](https://github.com/lin945/mi_band_mfa), the project this fork is based on, and its [Android app](https://github.com/lin945/mi_band_mfa_android).
- [Xiaomi Vela](https://iot.mi.com/vela/quickapp) for the quick app runtime.
- [RFC 6238](https://www.rfc-editor.org/rfc/rfc6238) for the TOTP algorithm.
- [2FAS](https://2fas.com) for the open backup format.

Licensed under the Apache License 2.0, like the original. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
