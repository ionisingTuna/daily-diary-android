# Daily Diary Android

Daily Diary is an independent, offline journal for Android, inspired by the writing and browsing experience in Day One. It uses its own interface, icon, and storage format. No Day One account or services are used.

## What you can do

- Create, edit, backdate, favorite, and delete diary entries. Entries can be text, a photo, or both.
- Keep separate journals, rename them, and move entries between them. Add tags and search titles, writing, and tags together.
- Browse a reverse-chronological timeline or jump to a date in the calendar. **On This Day** finds entries from the same month and day in past years.
- Start from a rotating writing prompt, see your word count as you write, and use the app in the system’s light or dark theme.
- Export every journal, entry, and photo as a ZIP through Android’s file picker. The ZIP contains UTF-8 `diary.json` and the referenced `photos/*.jpg` files.

## Build and run

Requires JDK 17, Android SDK Platform 35, and a device or emulator running Android 8.0 (API 26) or newer. Open the repository in Android Studio, let Gradle sync, and Run the `app` configuration. Or run:

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat` instead of `./gradlew`. If Gradle cannot locate the SDK, set `ANDROID_HOME` or point `sdk.dir` in an untracked `local.properties` to the SDK installation.

## Data and scope

The app does not request internet or broad photo-storage access. Diary entries and photos are stored in private on-device SQLite storage; there is no app-level encryption, lock, account, or sync. Photos are copied via Android’s picker, resized to at most 1,280 px on their long edge, and re-encoded as JPEG without original metadata. One photo is supported per entry.

The app disables Android auto-backup and excludes app data from transfer through the backup rules. Uninstalling the app deletes its local diary. Exported ZIPs are unencrypted and can contain private material; keep them somewhere you trust. On a new, empty diary, choose **Restore diary ZIP** to restore an export made by this app. Invalid backups leave the diary unchanged. Restore does not merge into a diary with entries or custom journals. Day One import and sync are not included.

## Device smoke check

1. Create a journal and save an entry with a past date, a tag, and a photo. Force-stop and reopen. Confirm the entry, date, and attachment are still there.
2. Find it by title, text, and tag. Select its day in Calendar, toggle Favorites, and switch between journal filters.
3. Edit the entry, rotate the device, and save it. Check that Back prompts before discarding an unsaved edit.
4. Export the diary. Open the ZIP and confirm `diary.json` contains both journal names and the entry, and the matching `photos/` file opens.
5. Delete the entry and export again. Confirm it and its photo are absent from the new ZIP.
