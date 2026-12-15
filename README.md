# Glowsmith

Edge lighting that tells you who. Each app you choose gets its own colour and its own
third of the screen edge (top, middle or bottom; left, right or both).

## Build

Push this folder to a GitHub repo (e.g. `DaysofHorror/glowsmith`). The workflow in
`.github/workflows/build.yml` builds `Glowsmith.apk`. Download it from the run's
**Artifacts** section (kept for 3 days to save Actions storage).

Or open the folder in Android Studio and press Run.

## First run on the phone

1. Install the APK.
2. If Notification access is greyed out ("restricted setting"): App info → ⋮ → **Allow restricted settings**.
3. Allow **Notification access**, **Draw over other apps**, and **Keep running**.
4. Samsung: Settings → Battery → Background usage limits → **Never sleeping apps** → add Glowsmith.
5. Switch on the apps you want, tap one to pick its colour and edge section.

## Version 1 scope

- Glows while the screen is on (lock-screen / screen-off glow is next).
- Skips ongoing notifications (music, navigation), silent updates and anything Do Not Disturb hides.
- Signed with the bundled `app/glowsmith.keystore` so updates install over the top.
