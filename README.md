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

Phase 2 (ledger, transfers and Sheet sync): the app now has two tabs, Ledger and Settings; budgets and
wealth live in the Google Sheet and web dashboard. Moves between your own accounts are paired (same amount
on two of your accounts within a few days, matched on reference or account digits when the SMS has them)
and are not counted as spending. Credit card bill payments are left out too, including CRED payments with no
card SMS. Spends get a category from merchant keywords, from the account's job (a bank that pays only one
category), or from your own choice on the row, optionally "always" for that payee. The Ledger filters by
date range and category and has a "Needs category" list. Sync sends spends and transfers with their
categories to the Spends tab of your own Google Sheet through a small Apps Script you add to the sheet
(Settings has the script and steps), and brings back categories you change there plus the sheet's
Categories tab. The database is encrypted with SQLCipher, with the key held by the Android Keystore; SMS
kept by earlier versions move across on first start.

Splits and refunds: a spend can be split with other people, equally or by each person's own amount, and
only your share counts in its category (and goes to the Sheet). An "Owed to you" list shows who still owes
what; credits from someone whose name matches, or of the exact amount owed, are suggested and linked with
one tap, and linked repayments are neither spending nor money in. Refunds (card credits, and credits into a
bank account from merchants or payment gateways such as Amazon or Razorpay) take the category of the
purchase they reverse and are sent to the Sheet as a minus amount.

Major and minor categories: every category is a minor under a major ("Food › Dining out"); budgets are
set on the majors in the dashboard. The first sync writes a starter list to the sheet's Categories tab
(Minor, Major, Paid from), keeping each old line's Paid from; after that the tab is the list. Picking a
category is two steps (major, then minor), and the Ledger filters by major or by minor. The Spends tab
gets Major and Confirmed columns. UPI payments to a person wait in "To confirm": small ones (up to ₹300,
set in Settings) are suggested as Everyday UPI and count there until confirmed; bigger ones are left
blank. One tap on Confirm accepts a suggestion. Shared costs paid in full, like a badminton court, use
Split.

Pass-through and paid for someone: "Paid for someone…" on a spend puts the whole amount in Owed to you
(your share ₹0); repayments are suggested and linked as for splits, a share unpaid after 30 days is
flagged, and closing it short counts the gap under People & Giving. A credit marked "Money I'm passing on"
suggests the payment that passed it on (up to 7 days later); both are left out of spending, and anything
not yet passed on shows under "Holding for others". "Link with…" on any row links it to any other rows,
past or present, as pass-through, paid for someone or a repayment, and "Unlink all" undoes it. The Sheet
gets Major "Pass-through" for these rows with Amount ₹0, plus Full amount, Person, Owed to me, Holding and
Link id columns.

Money in and out per account: the Sheet gets every row that moves money, not only spends. Money in goes as
Major "Income" (Salary, Interest, Cashback or Other income); salary is picked up from SAL, SALARY or
PAYROLL in the SMS, and otherwise one tap on "Always use this for money from …" marks that payer as
salary from then on. Both sides of a transfer go as "Transfer" with the same Transfer pair id, so the
dashboard can show money moving between accounts without counting it twice. Every row also has Direction
(Debit or Credit), Owner (the name set under "Whose phone is this" in Settings), Balance after (bank
accounts) and Available limit (credit cards), taken from the SMS when it gives them. Re-paste the setup
script after updating so the sheet gets these columns.

Sync speed: the app remembers a fingerprint of each row it sent and sends only new or changed rows; for
the rest it sends just the key and last category so the script can still pick up edits made in the
Sheet. The script writes all changed rows in one go. An older script (it doesn't answer "v": 2) gets
every row each time, as before, until it is re-pasted.

Simple setup and sample data: a first-run setup (allow SMS, your first name, sign in with Google) replaces
the pasted Apps Script for new users. Signing in asks only for `drive.file`, so Paisa can see and change only
the files it makes: it creates a "Paisa" sheet in the user's Drive (Spends, Categories with the starter list,
and the Setup, Accounts, Loans and Policies tabs the dashboard reads) and syncs to it with the Sheets API.
Settings can open the sheet, share it view-only with a household member, or sign out. Phones that already
sync through the Apps Script link keep doing so (Settings, "Older setup"). "Try sample data" (on the
welcome screen and in Settings) shows three months of made-up data for a fictional household from a
separate database, with an Exit strip at the top; sync is off, screenshots are allowed for demos, and new
SMS keep going to the real data in the background. The app targets Android 16 (API 36).

Google sign-in needs a one-time Google Cloud setup for each signing key: a project with the Google Sheets
API and Google Drive API turned on, an OAuth consent screen (External, scopes `drive.file` and `email`,
published to production), and an OAuth client of type Android for package `app.paisa` with the signing
key's SHA-1. Without it, sign-in shows "isn't registered with Google yet".

## For developers

- `core-parser`: pure Kotlin, SMS filtering, parsing and dedupe keys. Run `./gradlew :core-parser:test`.
- `app`: Jetpack Compose UI. Build with `./gradlew :app:assembleRelease` (minSdk 34, targetSdk 36).
- `keystore/paisa-sideload.jks`: shared signing key so each build installs over the last one. It lives in
  this private repo only; swap it for a secret-held release key before any public or Play Store release.
- GitHub Actions builds the APK on every push and publishes a release from `main`.
