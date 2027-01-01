# SafeBrowse App — Persistent Project Memory

Use this file as working context for future project chats. It summarizes the chat reference available in the ChatGPT project mirror and is not a complete transcript. That reference says the history archive is partial because `sources/` was empty and larger chat reads timed out. Do not infer missing decisions from absent history.

For current implementation details, consult [README.md](README.md); this note preserves user decisions, history, and open checks from the available chat reference.

## Project
- Chat: Browser Protection Extension
- Project: SafeBrowser App
- Repository: https://github.com/sultanuddin222/SafeBrowse-Android
- Android screen/browser protection app.
- Nubia A56 was mentioned as the target phone. No physical device test was confirmed in the available chat history.
- User reported detection was working.

## User decisions recorded in chat
- Bottom tabs: Home, Nafil Tracker, Settings. Keep the bottom menu visible above Android navigation.
- Home should show protection open/on or closed/off and a prominent toggle.
- Settings discussed: notification-only or 5-second popup alerts, detection sensitivity, custom warning text, prayer-time city/country, and Usage Access permission.
- Status notification should say only “Protection is ON” or “Protection is OFF” and reflect actual service state. Remove buttons, warnings, usage hours, SafeBrowse hours, and midnight countdown.

## Nafil tracker rules
- Hajat is compulsory.
- Tauba and Shukar are alternatives; at most one can be chosen per day.
- Tahajjud is separate.
- Current corrected windows (superseding earlier timing notes):
  - Hajat: Fajr until Isha on the same day.
  - Tauba/Shukar: Isha until midnight on the same day.
  - Tahajjud: Isha on the same day until before Fajr the next day.
- Use actual Fajr/Isha for the selected city.
- Reminders depend on completion and the active window. Hajat reminder ends at Isha and must not appear before the next Fajr.
- Monthly calendar history: each date shows progress out of 3; tapping a date shows completion details, warnings, and SafeBrowse activity; users can navigate to previous months.
- Background reminders reportedly check about every 15 minutes, continue while the app is closed, and restore after reboot. Android battery controls may delay checks. Open the app after updating to refresh prayer times.

## Release history from the available chat reference
- **v0.9.0:** three tabs, Home protection status/toggle, Hajat/Shukar dropdown and Tahajjud checkbox, daily history/activity stats, alert/sensitivity/warning/city-country/Usage Access settings. At that point timings were described as Hajat/Shukar Fajr-to-Fajr and Tahajjud Isha-to-next-Fajr; these are historical and not current. Tracker data reportedly preserved; old Tawbah records retained locally but hidden/not counted. APKs reportedly built and signed (~75 MB); Obtainium update reportedly did not require uninstall. No Nubia A56 test claimed. [Build 50239762467](https://github.com/sultanuddin222/SafeBrowse-Android/actions/runs/50239762467)
- **v0.9.4 (versionCode 21):** bottom navigation adjusted; Hajat checkbox, shared Tauba/Shukar dropdown, separate Tahajjud checkbox; monthly calendar history with /3 progress and detail view. Signed APK reportedly passed CI, signature, architecture, and size checks; signing key preserved. No physical Nubia A56 test. [APK](https://github.com/sultanuddin222/SafeBrowse-Android/releases/download/v0.9.4/SafeBrowse-v0.9.4.apk) · [Build 50242694795](https://github.com/sultanuddin222/SafeBrowse-Android/actions/runs/50242694795)
- **v0.9.5 (versionCode 22):** ON/OFF status notification, conditional prayer reminders, background checks and restart restore reportedly implemented. Hajat window in that version note was Fajr-to-next-Fajr, superseded by current rule above. APK reportedly passed compilation/signing/architecture verification; Obtainium update without uninstall. Not physically tested on Nubia A56. [APK](https://github.com/sultanuddin222/SafeBrowse-Android/releases/download/v0.9.5/SafeBrowse-v0.9.5.apk) · [Build 50245700741](https://github.com/sultanuddin222/SafeBrowse-Android/actions/runs/50245700741)
- **v0.9.6 (versionCode 23):** corrected windows reportedly pushed to SafeBrowse main; Hajat reminder ends at Isha and must not show before next Fajr. Build 50512506976 was still running in that reference; APK publication was unconfirmed there. [Build 50512506976](https://github.com/sultanuddin222/SafeBrowse-Android/actions/runs/50512506976)
- **v0.9.8 (versionCode 25):** layout redesign of all three pages and the warning popup. Home has one large round ON/OFF control; Nafil Tracker has a progress card, one row per prayer, and a lighter calendar; Settings is regrouped, and the popup-permission notice appears only when the popup is chosen but not allowed. Opening the app no longer jumps to the Android overlay settings. Detection, prayer windows, reminders and stored data are unchanged. Screens were checked as rendered images, not on a physical Nubia A56.

## Follow-up checks from the chat reference
1. Verify build 50512506976 and whether v0.9.6 APK was published.
2. Keep the corrected timing rules above as current; older rules are historical.
3. Check window boundaries, completion-based reminder suppression, and behavior on Nubia A56 when possible.
