# Michael Launcher roadmap

Fork of Olauncher (GPL-3.0). Work happens on the `my-launcher` branch.

## Done
- Backup/restore to Downloads, drawer icons/text/both, icon packs, widget-hosting spike
- Own app ID (`com.michael.launcher`), installs next to Olauncher
- A-Z drawer with letter section headers
- Right-edge A-Z scrubber: letter bubble, haptic tick, adjustable range (long-press the strip)
- Tap-to-open app list icon on the home screen (bottom right, under the scrubber column)
- Scrubber haptics (needs the phone's system Touch feedback intensity above zero)

## Checkpoint
- Git tag `checkpoint-classic-home` = the classic text home with the A-Z drawer, icons/text option, backup/restore, icon packs and the widget spike. Return to it any time (`git checkout checkpoint-classic-home`).

## Next
- New grid home (pages, dock, widgets): see the plan; app list stays swipe-up plus a persistent edge strip

## Planned (agreed)
- Grid home step 2 remainder: dock dragging, add/delete/reorder pages, pinned shortcuts as home icons
- Font settings: typeface, size and weight for home icon labels, the app list, and navigation text (letter strip, dots), ideally one place in Settings
- Classic text apps as a placeable widget: today it is 8 text rows (homeApp1-8, stored as appName1..8 prefs) plus clock and date, built into HomeFragment. Plan: a built-in widget type in the grid (like an app or widget item) that can be moved and resized, with its own settings (which apps, count, font, size, alignment, optional clock/date). Not a real Android AppWidget, so no RemoteViews limits. Then the built-in classic fixtures can go.
- Strip out unused Olauncher features and tidy the Settings screen (inventory first: list every setting and feature, mark keep/remove)

## Later / ideas
- Stock-style home: a dock at the bottom plus multiple home screens you swipe left/right between.
  This is a large change: Olauncher's home is a text list with no icons and no pages, and its left/right
  swipes already launch apps, which conflicts with page swiping. It may need a new home-screen layer
  (pager, icon grid, dock) or a different base project. Decide after the daily-drive week.
- Make the open-app-list button a regular home-screen icon (movable/removable) instead of a built-in fixture
- Pinned shortcuts (Chrome web apps, Drive/Docs) placed on the home screen as icons. Today they only appear in the A-Z list and can be added to the text home list
- Notification dots, widgets, icon packs, gestures, folders (see plan doc)
