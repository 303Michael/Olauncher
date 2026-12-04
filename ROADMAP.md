# Michael Launcher roadmap

Fork of Olauncher (GPL-3.0). Work happens on the `my-launcher` branch.

## Done
- Own app ID (`com.michael.launcher`), installs next to Olauncher
- A-Z drawer with letter section headers
- Right-edge A-Z scrubber: letter bubble, haptic tick, adjustable range (long-press the strip)
- Tap-to-open app list icon on the home screen

## Next
- Pinned shortcuts (Chrome web apps, Drive/Docs): accepted and pinned already; confirm they list, open and survive reboot/updates
- Backup and restore (JSON export/import of favorites, shortcuts, hidden apps, settings)

## Later / ideas
- Stock-style home: a dock at the bottom plus multiple home screens you swipe left/right between.
  This is a large change: Olauncher's home is a text list with no icons and no pages, and its left/right
  swipes already launch apps, which conflicts with page swiping. It may need a new home-screen layer
  (pager, icon grid, dock) or a different base project. Decide after the daily-drive week.
- Optional haptic override: tick that works even when the phone's system touch feedback is off
- Notification dots, widgets, icon packs, gestures, folders (see plan doc)
