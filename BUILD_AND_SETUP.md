# Kinetix AI — Android Video Editor & Self-Learning AI Studio

## What Is Pre-Baked Into This App
1. **Two Learned Starter Templates** extracted directly from your uploaded reference videos (`app/src/main/assets/starter_templates.json`):
   - **Cutout HUD Editorial (`@THE.FIGURED.OUT` style):** Pure black background cutout with crisp white subject contour outline, giant crimson condensed impact headlines behind the speaker, animated `(x, y)` motion-tracker HUD bounding boxes with dotted vector lines, kinetic captions, and a 35mm film-scratch outro card.
   - **Depth Serif Behind-Subject (`@PARITOSPHERE_` style):** Preserves raw cinematic footage while ML Kit person-segmentation depth masking composites giant high-contrast condensed editorial serif text behind the speaker, alternating crisp white and vivid crimson lines, ending on a crimson serif end card.
2. **100% Offline Studio:** Import any local video, trim, apply any saved template with live overlay preview, add procedural offline SFX (`WHOOSH`, `BASS_DROP`, `RISER`, `SUB_HIT`), and export locally in **4K UHD (2160p)** (with automatic safe 1080p fallback if a device's hardware encoder caps at 1080p).
3. **Online Gemini AI Autopilot:** Streams up to **2 GB / 2-hour podcasts** in 8 MB chunks via the Gemini File API (zero RAM crash), detects viral quotes, motivation, highlights, and stories with word-level timestamps & SFX cues, and batch-exports all clips in 4K via WorkManager into `Movies/KinetixAI/`.
4. **Self-Learning Template Lab:** Feed any single edited reference video to Gemini to extract its complete editing DNA into a reusable offline template saved in Room DB.

---

## Option A: Build an Installable `.apk` on GitHub Actions (No PC Required)
1. Create a new GitHub repository (public or private).
2. Unzip `KinetixAI-Android.zip` and upload all files (making sure `.github/workflows/build-apk.yml` is included).
3. Go to the **Actions** tab in GitHub -> select **Build Kinetix AI Android APK** -> click **Run workflow**.
4. After ~3 minutes, download **KinetixAI-debug-apk** from the Artifacts section, unzip it on your Android phone or tablet, and install `app-debug.apk`.

## Option B: Build Locally in Android Studio
1. Open the unzipped `KinetixAI-Android` folder in **Android Studio Ladybug (2024.2+)** with **JDK 17**.
2. Wait for Gradle sync to finish, then click **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**.

## Setting Up Your Gemini API Key (Zero Monthly Server Cost)
1. Get a Gemini API key from **Google AI Studio** (`aistudio.google.com`).
2. Open **Kinetix AI** -> **Settings** tab -> paste your API key -> choose `gemini-2.5-pro` (deepest 2-hour podcast analysis) or `gemini-2.5-flash` (faster / higher free-tier quota) -> tap **Save Configuration**.
