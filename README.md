# Tempo

A calendar for Android on top of your Google calendars, with a Mac app. Tempo reads and writes them through Android's
CalendarContract, so Google Calendar keeps syncing them. This is a personal project, shared as it is.

## What it does

- **Month, Schedule and Reminders** tabs. Month swipes page by page; Schedule shows cards with drawings chosen from words in
  English, Italian and German; Reminders lists only reminders and to-dos.
- **Reminders** are entries in a calendar named "Reminders" (create it once on calendar.google.com). They can be marked done,
  rescheduled and given subgoals. Unfinished one-time reminders move to today around midnight; you can turn that off in the menu.
- **Reminders that wait for something** instead of a time: arriving at or leaving a place, a Bluetooth device connecting, meeting
  a person, being at a shop, or being at your computer. They are stored as a line in the entry's description (`Trigger.kt`).
- **Hide** one occurrence, a series, or events with the same or similar titles. Hiding changes only what Tempo shows.
- **No made-up end times:** an event may have only a start.

## Other apps it works with

Tempo hands reminders to Tide, which notifies you; it does not ring by itself. Places come from Loci and some to-dos from
Thoughts. Without those apps, the parts that need them stay empty.

## Shops

`app/src/main/assets/shops.tsv` lists the shops of Switzerland, so the phone finds the nearest ones without telling any service
where it is. Data © OpenStreetMap contributors, available under the
[Open Database License](https://opendatacommons.org/licenses/odbl/). Refresh it with `tools/fetch_shops.py`.

## Build

- Android: `./gradlew :app:assembleRelease` (signed with the local debug key). Tests: `./gradlew :app:testDebugUnitTest`.
- Instrumentation tests change calendar entries, so run them only on an emulator.
- Mac: `mac/build.sh install` puts Tempo in `~/Applications`. It asks Tempo on the phone over a paired ADB connection; set
  `TEMPO_PHONE` to the phone's address, for example `phone.example:5555`.
