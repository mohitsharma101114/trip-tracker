# Trip Tracker — Android App (like Google Timeline)

Records your location in the background — even with the screen off or the app minimized.
Shows start/end time, the full route on a map, total km, and **where you stopped and for how long**.

## Features
1. **Timer stops on END** — the timer freezes when the trip ends.
2. **No km while standing still** — small GPS drift is filtered out.
3. **Stops with duration** — staying within 500 m for 10 minutes or more counts as a "Stop".
   During a trip a yellow line shows "Stopped here for 25 min".
   Tap a past trip → a marker for each stop on the map, plus a list with arrival time,
   departure time, duration and place name.
4. **Auto END** — the trip ends automatically when you come back within 500 m of where you
   started. (You must first go at least 800 m away, otherwise it would end right after START.)
5. **Auto UPDATE** — push code changes to GitHub and every installed app shows
   "Update available". No uninstall/reinstall, saved trips are kept.
6. If Android kills the app during a trip, the unfinished trip resumes.

> To change the settings (500 m, 10 min, etc.), edit the numbers at the top of `TripStore.kt`.

---

## One-time setup

### Step 1 — Make the repo PUBLIC
The phone downloads new versions from GitHub, so the repo must be **Public**
(Repo > Settings > General > bottom "Change visibility" > Public).
Your signing key does NOT become public — it stays hidden in Secrets.

### Step 2 — Add two Secrets
Open `SIGNING-SECRETS.txt` (provided separately — do NOT upload it to the repo).
GitHub repo > **Settings > Secrets and variables > Actions > New repository secret**:
- Name `KEYSTORE_PASSWORD` → the password from the file
- Name `KEYSTORE_BASE64` → the long line from the file (the whole line)

Back up `SIGNING-SECRETS.txt` and `triptracker-release.jks` to Google Drive.
**If this key is lost, auto-update stops working.**

### Step 3 — Upload the code
Upload everything inside this `TripTracker` folder (`.github`, `app`, `build.gradle`,
`settings.gradle`, `gradle.properties` …) > **Commit changes**.
The "Build APK" workflow runs under **Actions** (~5 min). When it shows a green tick,
`TripTracker.apk` appears under **Releases** on the right side of the repo page.

### Step 4 — LAST reinstall (only this once)
The old app was signed with a different key, so:
1. Uninstall the old Trip Tracker from the phone.
2. Download `TripTracker.apk` from Releases and install it.
3. If asked during an update, turn ON "Allow from this source".

After this, **never uninstall again**.

---

## How to update in future
1. Change code on GitHub and **Commit**.
2. Actions builds a new version and publishes it as a Release (v2, v3, v4 …).
3. When anyone opens the app → "Update available → **Update**". It downloads and installs.
   (Android's security rules may ask for one "Update/Install" tap on some phones — fully
   silent updates aren't allowed outside the Play Store. Uninstalling is never needed.)
4. Tap "v5 • Update check" at the bottom right to check manually.
5. No update prompt appears while a trip is running, so tracking isn't interrupted.

---

## Using the app
1. On first launch allow **location** and **notifications**.
2. Tap **"Allow background location"** → choose **"Allow all the time"**.
3. Tap **▶ START TRIP**. You can put the phone in your pocket.
4. Tap **■ END TRIP** at the destination — or it ends by itself when you return to the start.
5. Tap a past trip → route, Start/End, and a marker for each stop (tap a marker for times).

### Important phone setting (otherwise Android may kill the app)
**Settings > Apps > Trip Tracker > Battery > Unrestricted**.
(On Xiaomi/Oppo/Vivo/Samsung also turn on "Autostart".)

---

## Technical
- Kotlin, minSdk 24, targetSdk 34, Foreground Service + FusedLocationProvider
- Map: osmdroid (OpenStreetMap)
- Stop detection: 500 m radius, 10 min minimum; distance frozen during a stop + drift rollback
- Updates: GitHub Releases API → PackageInstaller session (USER_ACTION_NOT_REQUIRED on Android 12+)
- versionCode = GitHub run number; release APK signed with a fixed keystore (from Secrets)
