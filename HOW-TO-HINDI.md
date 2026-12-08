# Trip Tracker — Android App (Google Timeline jaisa)

Ye ek asli Android app hai jo **background me** aapki location capture karti hai —
screen band ho ya app minimize ho, phir bhi chalti rehti hai. Start/End ka time,
poora rasta map par, aur total km — sab milta hai.

---

## APK kaise banayein — bilkul FREE, sirf browser se (koi PC/software nahi)

Ye tarika GitHub par chalta hai. GitHub aapke liye APK bana dega.

1. **github.com** par free account banayein (agar nahi hai to).
2. Upar daayein **+** > **New repository** > koi naam dein (jaise `trip-tracker`)
   > **Private** chun sakte hain > **Create repository**.
3. Naye repo me **"uploading an existing file"** link par click karein.
4. Is folder (`TripTracker`) ke **andar ki saari files aur folders** ek saath
   drag-and-drop karke upload karein. (`.github`, `app`, `build.gradle`,
   `settings.gradle`, `gradle.properties` — sab.)
5. Niche **Commit changes** dabayein.
6. Upar **Actions** tab kholein. "Build APK" naam ka kaam apne aap chalega
   (ya use click karke **Run workflow** dabayein). ~3-5 minute lagte hain.
7. Jab hara tick aa jaye, us run ko kholein. Niche **Artifacts** me
   **TripTracker-APK** milega. Use download karein (zip me `app-debug.apk` hoga).
8. `app-debug.apk` apne phone me daalein aur install karein.
   (Phone me "Unknown sources / Is source se install" allow karna padega.)

> **Dusra tarika:** Agar aapke PC me **Android Studio** hai, to is folder ko
> "Open" karein aur **Build > Build APK** chalayein. Internet se dependencies
> khud download ho jaayengi.

---

## App kaise use karein

1. App kholte hi **location** aur **notification** permission maangega — Allow karein.
2. Fir **"Background location allow karein"** button dabayein aur
   **"Allow all the time"** chunein. (Timeline jaisa background tracking iske bina
   nahi hoga — ye ek baar hi karna hai.)
3. **▶ START TRIP** dabayein. Map par neeli line banni shuru ho jayegi, upar live
   **km** aur **time** chalega. Ab aap phone jeb me rakh sakte hain / screen band
   kar sakte hain — tracking chalti rahegi (ek notification dikhegi).
4. Manzil par pahunch kar **■ END TRIP** dabayein. Trip "Purani Trips" me save ho
   jayegi. Kisi bhi purani trip par tap karke uska poora rasta, start/end marker
   aur km dubara dekh sakte hain.

### Zaroori setting (warna Android app ko so-ne ke baad band kar deta hai)
Phone ki **Settings > Apps > Trip Tracker > Battery** me jaa kar
**"Unrestricted / No restrictions"** chun lein. Isse lambi trip me bhi tracking
beech me nahi rukegi. (Xiaomi/Oppo/Vivo/Samsung me "Autostart" bhi on kar dein.)

---

## Technical (agar banane wale ko chahiye)
- Kotlin, minSdk 24, targetSdk 34
- Foreground Service + FusedLocationProvider (background location)
- Map: osmdroid (OpenStreetMap, free, bina API key)
- Distance: Haversine formula; data phone me locally save hota hai
