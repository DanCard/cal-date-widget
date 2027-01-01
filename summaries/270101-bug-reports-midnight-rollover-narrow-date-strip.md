# User Bug Reports, Midnight Rollover, Battery Shortcut & Narrow Date Strip

**Date:** 2026-12-31 – 2027-01-01  
**Releases:** `26123101`, `27010101`

---

## Summary of Work

Processed two user bug reports and one follow-up feature request, fixed a bug-report email truncation issue discovered while reviewing them, and shipped versions `26123101` and `27010101` to Google Play (Open Beta + Production).

---

## 1. Custom Date Formats Broken in Non-English Locales

### Problem
A German-locale user reported that custom date formats could not be defined.

### Root Cause
`ConfigActivity.kt` hardcoded English `"Custom"` comparisons (`selected == "Custom"` and `formats.indexOf("Custom")`), while all 19 non-English `strings.xml` files translate the final entry of `R.array.date_formats` (e.g., `Eigene` in `values-de/strings.xml`). Selecting the localized custom option kept `et_custom_format` hidden and saved the localized label as the `SimpleDateFormat` pattern (rendering `"Invalid Format"`).

### Fix
- `app/src/main/java/ai/dcar/caldatewidget/ConfigActivity.kt`:
  - Replaced `"Custom"` string checks with position-based detection (`isCustomFormatPosition`, using `formats.lastIndex`, consistent across all 20 locales).
  - Updated `updateUIFromSettings` to match presets only within `0 until customIndex` and recover cleanly into an empty custom editor if a legacy localized label was previously saved.
  - Guarded `onItemSelected` against no-op updates, cleared `et_custom_format` when switching back to a preset, and ensured `afterTextChanged` starts an undo change session.
- `app/src/test/java/ai/dcar/caldatewidget/ConfigActivityTest.kt`: Added 3 Robolectric tests under `@Config(qualifiers = "de")`.

*Outcome:* User confirmed after `26123101` went live that custom formats now work as expected.

---

## 2. Bug Report Diagnostics Truncation in Mail Clients

### Problem
A bug report sent via BlueMail was truncated right before `&` (`=== SYSTEM `), dropping all device diagnostics, widget configs, crash info, and logcat.

### Root Cause
Some Android mail clients internally convert `ACTION_SENDTO` + `EXTRA_TEXT` into a `mailto:` query string without escaping `&`, so `=== SYSTEM & DIAGNOSTICS ===` truncated the body at `&`. In addition, Send/Copy buttons remained enabled while `loadDiagnosticsAsync()` was still running on a background thread.

### Fix
- `app/src/main/java/ai/dcar/caldatewidget/BugReportActivity.kt`:
  - Renamed the header constant to `=== SYSTEM DIAGNOSTICS ===` (no `&`).
  - Disabled `btn_submit_report` and `btn_copy_report` until `loadDiagnosticsAsync()` finishes.
- `app/src/test/java/ai/dcar/caldatewidget/BugReportActivityTest.kt`: Added test verifying button enablement and ampersand-free diagnostics/crash/log sections.

---

## 3. Widgets Not Updating to Current Date Overnight

### Problem
A user reported that the widget was not updating to the current date on its own and required manually tapping the setup button to refresh.

### Root Cause
- Manifest-registered `ACTION_DATE_CHANGED` is blocked for background apps on Android 8+.
- `android:updatePeriodMillis="1800000"` uses non-wakeup `ELAPSED_REALTIME` alarms that Doze, App Standby buckets, and OEM battery managers routinely defer or suppress overnight.
- There was no dedicated midnight rollover scheduler, no periodic date-change watchdog, and no `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` recovery.

### Fix
Added three complementary, zero-special-permission rollover layers covering Date, Daily, and Weekly widgets:
- `MidnightRefreshScheduler.kt`, `MidnightRefreshReceiver.kt`, `MidnightRefreshWorker.kt`:
  1. Doze-capable `AlarmManager.setAndAllowWhileIdle(RTC_WAKEUP, ...)` targeting the explicit `MidnightRefreshReceiver` at local `00:00:05` (DST-safe via `Calendar.add(DAY_OF_YEAR, 1)`).
  2. Persistent `WorkManager` one-time midnight job (`widget-midnight-refresh`, zero battery/network constraints, chained with `APPEND_OR_REPLACE` when re-armed from inside the worker).
  3. Hourly `WorkManager` date-change watchdog (`widget-date-watchdog`, 1-hour initial delay) that tracks `last_refresh_date` and skips redundant redraws when today was already refreshed.
- `app/src/main/AndroidManifest.xml`: Added `RECEIVE_BOOT_COMPLETED` and registered `MidnightRefreshReceiver` for `ACTION_MIDNIGHT_REFRESH`, `BOOT_COMPLETED`, and `MY_PACKAGE_REPLACED`.
- Wired scheduling/cancellation into `CalApp`, `DateWidgetProvider`, `DailyWidgetProvider`, `WeeklyWidgetProvider`, `ConfigActivity.onResume()`, `BaseWidgetConfigActivity`, `WidgetUpdateHelper`, and `WidgetUpdateWorker`.
- `app/src/test/java/ai/dcar/caldatewidget/MidnightRefreshSchedulerTest.kt`: Added 7 tests covering normal + DST midnight calculations, alarm/WorkManager arming and cancellation, same-day deduplication vs next-day/forced refreshes, and midnight/boot broadcast handling.

---

## 4. Play-Safe Battery Optimization Shortcut in Settings

### Goal
Give users on aggressive OEM ROMs an easy path to set Battery to Unrestricted without declaring the restricted `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` permission.

### Fix
- `BatteryOptimizationHelper.kt` & `view_battery_optimization.xml`:
  - Checks `PowerManager.isIgnoringBatteryOptimizations(packageName)` (no permission required), hides automatically when already Unrestricted, refreshes visibility in `onResume()`, and opens `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` for this package (with fallback to `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`).
  - Included in `activity_config.xml`, `activity_daily_config.xml`, and `activity_weekly_config.xml`.
  - Localized across `values/strings.xml` and all 19 localized `values-*/strings.xml` files.
- `app/src/test/java/ai/dcar/caldatewidget/BatteryOptimizationHelperTest.kt`: Added 4 Robolectric tests.

---

## 5. Follow-Up Feature Request: Narrow-Strip Font Autosizing

### Request
A user asked if the Date widget's font size could automatically adjust to fit a very narrow horizontal strip on the home screen.

### Fix
- `widget_date.xml` & `widget_date_single_digit.xml`: Lowered `autoSizeMinTextSize` from `12sp` to `4sp` and changed gravity from `center_horizontal|top` to `center`.
- `DateWidgetProvider.kt` & `ConfigActivity.kt`: Added `desiredMaxLines(dateText)` and applied `setMaxLines` dynamically so single-line horizontal strips stay on 1 line and autoscale cleanly to the strip height/width without wrapping.
- `date_widget_info.xml`: Lowered `minResizeHeight` from `40dp` to `20dp`.
- `DateWidgetLayoutLogicTest.kt` & `DateWidgetProviderRefreshTest.kt`: Added tests for `desiredMaxLines` and thin-strip autosizing.

---

## Releases & Verification

- `./gradlew testDebugUnitTest assembleDebug` passed after every change (all unit tests green, 0 failures).
- Released `26123101` (sections 1–4) and `27010101` (section 5) to Google Play Open Testing and Production via Fastlane.
