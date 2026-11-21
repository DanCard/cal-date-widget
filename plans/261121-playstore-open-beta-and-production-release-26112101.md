# Plan: Google Play Store Release 26112101 (Open Beta & Production Promotion)

Release version `26112101` to Google Play Store:
1. Update `versionCode` and `versionName` to `26112101` in `app/build.gradle`.
2. Add Fastlane changelog `fastlane/metadata/android/en-US/changelogs/26112101.txt`.
3. Run test validation (`./scripts/unit-tests.sh`).
4. Build signed release bundle and upload to **Open Beta** via Fastlane (`fastlane beta`).
5. Promote `26112101` from Open Beta to **Production** via Fastlane (`fastlane promote_to_production`).
6. Verify release status against the Play API (track version codes).

## Included Changes
- `e37bd51` Make daily auto-advance opt-in and explain it in settings.

## Files Modified / Added
- `app/build.gradle`: `versionCode 26112101`, `versionName "26112101"`.
- `fastlane/metadata/android/en-US/changelogs/26112101.txt`: Release notes.
- `plans/261121-playstore-open-beta-and-production-release-26112101.md`: This plan.
