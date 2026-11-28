# ReachCall

ReachCall is a native Android application built with Kotlin, Jetpack Compose (Material 3), and Firebase that keeps parents updated on their child's college-to-home commute using free services only.

## Build Stages

- **Stage 1 (Completed):** Google Sign-In via Credential Manager (with silent auto sign-in), local role persistence (`Parent` / `Child`) in DataStore, 6-digit pairing code generation on the parent device, atomic Firestore transaction pairing claim on the child device, and live pairing confirmation.
- **Stage 2 (Completed):** Child stop & home setup (`Use my current location` + OpenStreetMap `osmdroid`), weekly commute schedule, background location disclosure, `AlarmManager` exact alarms, `location` Foreground Service, Android Geofencing, and idempotent `events` creation.
- **Stage 3 (Completed):** Parent listener Foreground Service (`handled == false`), lock-screen incoming call activity (with Android 14+ heads-up fallback), ringtone/vibration + 30-second timeout, and English `TextToSpeech` spoken updates.
- **Stage 4 (Completed):** Guided permissions checklist screen covering location, background location, exact alarms, notifications, full-screen alerts, and battery optimization.

## Firebase Setup Steps (Manual / Standalone Project)

If you are connecting ReachCall to your own Firebase Spark-plan project:

1. **Create a Firebase Project:** Open the [Firebase Console](https://console.firebase.google.com/), click **Add project**, and create a free Spark-plan project (no billing account required).
2. **Add the Android App:**
   - Click **Add app -> Android**.
   - Enter the package name from `app/build.gradle.kts` (`com.aistudio.reachcall.kxmptq`).
   - Add your debug/release SHA-1 and SHA-256 signing fingerprints (required for Google Sign-In).
3. **Place `google-services.json`:** Download `google-services.json` and place it in `app/google-services.json`.
4. **Enable Authentication:**
   - In **Authentication -> Sign-in method**, enable **Google** (used by ReachCall's Credential Manager auto sign-in and fallback button) — or enable **Anonymous** if adapting the auth layer for anonymous sign-in.
5. **Enable Cloud Firestore & Rules:**
   - In **Firestore Database**, create your database and paste the security rules from `/firestore.rules`.
   - Ensure `app/src/main/res/values/firebase_applet_config.xml` contains your target `firestore_database_id`.

## Sharing (APK), Free Download Website & Publishing (Google Play Store)

1. **Free Download Website (`/docs/index.html`):**
   - A responsive landing and APK download page is ready in `/docs/index.html` (`href="./ReachCall.apk"`).
   - **GitHub Pages (automatic):** Push the repo to GitHub and enable **Settings -> Pages -> Source: GitHub Actions**. The workflow automatically builds `ReachCall.apk` and deploys the live download website at `https://<your-username>.github.io/<your-repo>/`.
   - **Any Static Host (Netlify Drop, Vercel, Cloudflare Pages, Firebase Hosting):** Copy your built `ReachCall.apk` into the `docs/` folder alongside `index.html` and upload/deploy the `docs/` folder for free.
2. **Direct APK Sharing (ShareMe, Nearby Share, WhatsApp):**
   - Download `ReachCall.apk` (`app-debug.apk`, `com.aistudio.reachcall.kxmptq`), which already has its SHA-1 registered in Firebase for Google Sign-In.
   - Recipients install it on Android by allowing **Install unknown apps** when prompted.
3. **Publishing on Google Play Store (for everyone to download):**
   - Generate a signed **Release App Bundle (`.aab`)** using `gradle :app:bundleRelease` with your own upload keystore.
   - In **Firebase Console -> Project Settings -> Your Android app**, add the **SHA-1 and SHA-256** fingerprints from **both** your upload keystore and **Google Play App Signing** (`Play Console -> Setup -> App signing`), then download the updated `google-services.json`.
   - In **Google Play Console**, add a Privacy Policy link, complete the **Data Safety** form (Google Sign-In account info + scheduled commute location), and submit the **Background Location** declaration (matching ReachCall's built-in pre-permission disclosure dialog).

## Copyright

Copyright © 2026 **Samarth**. All rights reserved.

