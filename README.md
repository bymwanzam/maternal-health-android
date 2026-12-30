# Maternal Health Risk Alert: Android app

Antenatal risk screening for health workers, working offline and synchronising when connected. The pages (`src/`) run inside
an Android shell (Capacitor, `android/`), with an offline engine (`src/mobile/`). The app works with the live website's server,
**https://anc.rhduer.online**.

This is a separate project from the website (`maternal-health-risk-alert-main`), which has the PHP server and its own copy of `src/`.
**A page or rule changed in one project does not change in the other**: copy risk rules and record formats across, so that both assess alike.

## Install on a phone

Android 8.0 or later. Copy `release/maternal-health-<version>.apk` to the phone, open it, and allow
"install unknown apps" for the app you open it with. A newer version installs over the old one and keeps the records.

**The first sign-in on a phone needs the internet**, to check the account and fetch its records. After that the
app also opens, signs in and saves without internet.

## What works offline

| Without internet | Needs internet |
|---|---|
| Seeing all records of your area, dashboard, risk alerts, reports, map areas and facility points | Background map pictures (streets, satellite) not seen before |
| Registering women, visits, diagnoses, corrections; Excel import and export; PDF and picture exports | First sign-in on a phone; sign-in after 30 days without contact with the server |
| Deletions, deletion requests and decisions; feedback on SMS alerts | Creating, disabling and resetting accounts; changing your own password or profile |
| Labour and maternal death tools, with reviews (when those tools are switched on in `src/lib/modules.js`) | Changing the shared risk rules and SMS setup |
| Automatic high-risk SMS alerts are queued and sent when the phone is online | SMS sent by hand: the app says clearly when it was **not** sent |

## How synchronising works

- Every change is stored on the phone first, then sent. It is sent within a second when online; otherwise as soon as the
  internet returns, when the app is opened, and every minute while something is waiting. **The app must be open:** nothing is sent
  while it is closed.
- The bar at the top shows the state. Tap it for the **Sync** page: what is waiting, what the server refused, and *Sync now*.
- Before sending, the app fetches the server's records and merges. Two people who changed different fields or added
  different visits both keep their work. If both changed the same field, the value of the phone that syncs last is kept and the Sync page shows both.
- A record deleted on the server while it had unsent changes is not put back silently: the Sync page offers to send it again or discard it.
- A sign-in lasts 12 hours, as on the website. After an offline sign-in and a restart, the app asks for the password once to reconnect.

## Patient data on the phone

- Records are in the app's private storage. They are excluded from Google backup and phone-to-phone transfer. They are not separately encrypted
  by the app: use a **screen lock** on every phone, which also turns on Android's own encryption.
- Passwords are kept only as a salted PBKDF2 hash. Five wrong offline attempts lock sign-in for 15 minutes.
- Disabling an account or resetting its password on the website locks it out of the phone at the next contact with the server.
- **Lost phone:** reset that user's password on the website at once.
- **Handing a phone over:** Sync page › *Remove my records from this phone*.
- Exported files (Excel, PDF, backup) go to the phone's Downloads folder, where other apps may read them.

## Build

Needs Node.js, and Android Studio with the Android 17 (API 37) SDK.

```bash
npm install
npm run android                                                # signed APK → release/
npm run android -- --debug --server=http://10.0.2.2:8787       # emulator, with "npm run dev" of the website project on this computer
npm test                                                       # the engine tests also need PHP 8 and the website project's php/ folder
```

The engine tests look for `../maternal-health-risk-alert-main/php`; set `MHRA_SERVER_DIR` for another place. Without it they are skipped.

For a new version, raise **both** `versionCode` and `versionName` in `android/app/build.gradle` first.

### The signing key

`Documents/mhra-android-signing/` (outside this project, never commit it) holds the key and its password. Android only installs an update
signed with the **same key**. **Back this folder up**: without it, every user must uninstall the app, losing unsent changes, to get a new version.

## Code

| File | What it does |
|---|---|
| `src/mobile/engine.js` | answers the server's addresses from the phone; the queue, synchronising, offline sign-in |
| `src/mobile/merge.js` | three-way merge of one record |
| `src/mobile/store.js` | the phone's database (IndexedDB) |
| `src/mobile/boot.js`, `Sync.jsx` | start-up; the sync bar and page |
| `src/lib/platform.js` | the few places where website and app differ |
| `android/.../DevicePlugin.java` | server calls with the private session cookie, Downloads, printing |
| `src/mobile/engine.test.js` | tests with simulated phones against the website's real PHP server (`npm test`) |
