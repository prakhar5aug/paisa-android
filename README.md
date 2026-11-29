# Paisa

A personal finance tracker for Android in India. It reads bank and card SMS on the phone, keeps a private
ledger, and syncs with your own Google Sheet. The full plan is in the project's Android app plan doc.

## Install on your phone

1. Open the latest release on this repo's **Releases** page on your phone and download the `.apk`.
2. Tap it and allow "Install unknown apps" for your browser or Files app when asked.
3. Later updates install over the old app the same way, and your data stays.

The app needs Android 14 or later.

## Status

Phase 0: app shell with five tabs (Home, Ledger, Budget, Wealth, Settings), app lock with fingerprint or
screen lock, screenshots blocked, no cloud backup of data. Every screen starts empty: there is no sample
data.

Phase 1a (SMS collector): after a disclosure screen, Paisa keeps every bank or card transaction SMS as it
arrives (plus a 15-minute catch-up and an inbox scan), so messages can be deleted from Messages. The Ledger
tab lists them and can export them as text. OTPs, offers and personal SMS are never stored. Parsing into
transactions follows once per-bank templates are built from these collected messages.

Phase 1b (SMS parser): `SmsParser` reads ICICI (account, credit card, prepaid, FASTag), HDFC (account,
card), SBI, Equitas, SBM, AU, Amex, BOBCARD, IndusInd, Canara and Axis formats into transactions. The
Ledger tab lists them with this month's money in and out; duplicate SMS are merged by dedupe key, and
bank SMS in an unknown format go to a "Couldn't read" list that can be shared for a new template.

Phase 2 (budget and transfers): moves between your own accounts are paired (same amount on two of your
accounts within a few days, matched on reference or account digits when the SMS has them) and left out
of spending, and so are credit card bill payments, including CRED payments with no card SMS. Spends get a
category from merchant keywords, from the account's job (the bank that pays only one budget line), or from
your own choice on the row, optionally "always" for that payee. The Budget tab holds monthly lines with
carry-forward of unspent budget and the web dashboard's signals, plus yearly bills set aside 1/12 a month
in their own fund. A plan can be pasted as text. The database is now encrypted with SQLCipher, with the
key held by the Android Keystore; SMS kept by earlier versions move across on first start.

## For developers

- `core-parser`: pure Kotlin, SMS filtering, parsing and dedupe keys. Run `./gradlew :core-parser:test`.
- `app`: Jetpack Compose UI. Build with `./gradlew :app:assembleRelease` (minSdk 34, targetSdk 35).
- `keystore/paisa-sideload.jks`: shared signing key so each build installs over the last one. It lives in
  this private repo only; swap it for a secret-held release key before any public or Play Store release.
- GitHub Actions builds the APK on every push and publishes a release from `main`.
