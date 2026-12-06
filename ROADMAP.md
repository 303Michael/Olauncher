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

## Done recently
- Grid home: placement, drag, resize, dock dragging, page add/delete/reorder, pinned shortcuts straight to home
- Font settings, optional app search box, tap-width preview, Olauncher promo/classic home/widget home removed, grid limits 9 cols / 12 rows / 9 dock

## Earlier plan
- New grid home (pages, dock, widgets): see the plan; app list stays swipe-up plus a persistent edge strip

## Planned (agreed)
- Classic text apps as a placeable widget: the classic home is gone (code is in git history, tag `checkpoint-classic-home`). Plan: a built-in widget type in the grid that can be moved and resized, showing N text rows of chosen apps plus optional clock/date, with its own settings (which apps, count, font, size, alignment). Not a real Android AppWidget, so no RemoteViews limits.
- Settings regroup: Home / App list and appearance / Gestures and backup
- Dead-code sweep after the classic home removal (unused prefs, view-model bits, constants, strings)
- Double tap to lock on the grid home (the setting exists, but the grid home does not act on it yet)

## Possible features
- Daily wallpaper (removed with the Olauncher cleanup; could come back as its own feature)
- Status bar auto-hide: with the status bar setting on, fade it out a set number of seconds after returning to the home screen (experiment; unsure how well it behaves)
- Custom font file (.ttf/.otf) import
- Folders, gestures, movable app-list icon, edge strip that opens the list on touch (Niagara-like)

## Later / ideas
- Stock-style home: a dock at the bottom plus multiple home screens you swipe left/right between.
  This is a large change: Olauncher's home is a text list with no icons and no pages, and its left/right
  swipes already launch apps, which conflicts with page swiping. It may need a new home-screen layer
  (pager, icon grid, dock) or a different base project. Decide after the daily-drive week.
- Make the open-app-list button a regular home-screen icon (movable/removable) instead of a built-in fixture
- Notification dots, widgets, icon packs, gestures, folders (see plan doc)
