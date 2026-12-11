# Michael Launcher roadmap

Fork of Olauncher (GPL-3.0). Work happens on the `my-launcher` branch.

## Done
- Backup/restore to Downloads, drawer icons/text/both, icon packs, widget-hosting spike
- Own app ID (`com.michael.launcher`), installs next to Olauncher
- A-Z drawer with letter section headers
- Right-edge A-Z scrubber: letter bubble, haptic tick, adjustable range (long-press the strip)
- Swipe up, rest the thumb, and the same finger scrubs; letters at thumb height or at the strip, shown or hidden
- Long-press the scrubber to move it and set a divider: drags on its side scrub, the other side scrolls; adjustable swipe-up distance
- Tap-to-open app list icon on the home screen (bottom right, under the scrubber column)
- Hidden apps reachable from the end of the app list (also still under the launcher name in Settings); layout backup/restore
- Scrubber haptics (needs the phone's system Touch feedback intensity above zero)

## Checkpoint
- Git tag `checkpoint-classic-home` = the classic text home with the A-Z drawer, icons/text option, backup/restore, icon packs and the widget spike. Return to it any time (`git checkout checkpoint-classic-home`).

## Done recently
- Grid home: placement, drag, resize, dock dragging, page add/delete/reorder, pinned shortcuts straight to home
- Font settings, optional app search box, tap-width preview, Olauncher promo/classic home/widget home removed, grid limits 9 cols / 12 rows / 9 dock
- Import your own .ttf, .otf or .ttc fonts, used across the launcher, with a screen to delete them
- Double tap to lock removed entirely (accessibility service, device admin, setting, strings)
- Dead-code sweep: promo/review/share nag dialogs, daily wallpaper worker, screen time, classic home slots, unused strings in all languages
- Settings regrouped into Home / App list / Appearance / Gestures & backup
- Material 3 settings screen; bottom sheets for every menu, picker and prompt; pull a sheet down by its heading to close it
- Hold menus on the app list and on home/dock icons: the app's own shortcuts, rename, widgets, app info, remove, uninstall
- Widget picker with live previews, grouped by app, with a Work tab; Nova-style hold menu on widgets (resize, app info); undo after removing a widget
- Floating remove target; resize and placement cards at the bottom
- Accent color picker, including colors from the wallpaper; home and app list text colors separate from the light/dark menu theme
- Wallpaper row (opens the phone's wallpaper apps); new shortcuts ask: home, app list or both
- Widgets snap to full, half or quarter cells and can overlap, with Bring to front / Send to back
- Favorites (as many as you like, managed from the app list) and up to 10 suggested apps head the app list; suggestions come from a launch log kept on the phone, and apps can be excluded from them (apps already on the home screen are left out by themselves)

## Earlier plan
- New grid home (pages, dock, widgets): see the plan; app list stays swipe-up plus a persistent A–Z scrubber

## Planned (agreed)
- Direct visual editor for the home grid: set icon rows, columns, and top, bottom and side padding (each separate) while seeing the result
- Classic text apps as a placeable widget: the classic home is gone (code is in git history, tag `checkpoint-classic-home`). Plan: a built-in widget type in the grid that can be moved and resized, showing N text rows of chosen apps plus optional clock/date, with its own settings (which apps, count, font, size, alignment). Not a real Android AppWidget, so no RemoteViews limits.

## Before finishing the new app list access (swipe up and scrubber)
- When it is close to final, and if the timing makes sense, do a full review of the code and the UX/UI with a more capable model

## Tried and dropped (so we remember we tried them)
- A-Z scrubber on the home screen (the edge strip that opened the list at a letter, on lift or on touch): dropped Dec 2026. The scrubber in the app list is the only one; swipe up from home is the way in.
- Letters "around the thumb" on a swipe up, and the setting to hide them: dropped Dec 2026. A swipe up that keeps scrubbing now always uses the scrubber where it sits.
- The "Swipe up opens app list" switch went with them: with the home strip gone it would have left no way to open the list.
- Scrubber look "Wheel" (letters on a wheel beside the finger): dropped Dec 2026. A saved Wheel falls back to the plain letters.
- Home-screen dividers for the scrub side: replaced earlier by the pill-shaped scrub area.

## Nova-style features (agreed to add; suggested order top to bottom)
- Folders on the grid home
- Padding, like Nova: per widget (in its hold menu); home grid margins are covered by the visual editor above
- Swipe gestures on icons (e.g. swipe up for a second action)
- Custom icon per item (from an icon pack or an image)
- Notification badges on icons (needs notification access, a privacy cost)
- Not planned: a different grid size per page

## Other-launcher ideas (agreed to add; Niagara, Lawnchair, Pro Launcher)
- Extended search: the search box also finds contacts, app shortcuts and web results (contacts need a permission)

## Under discussion (not to be built yet)
- Scrubber, still to try: tie the app-name tap width to the scrub area, so the two don't overlap.

## Possible features
- Widget stack: one widget space holding several widgets that you swipe through (its swipe must not fight the home page swipe)
- Daily wallpaper (removed with the Olauncher cleanup; could come back as its own feature; INTERNET permission was dropped, add it back then)
- Status bar auto-hide: with the status bar setting on, fade it out a set number of seconds after returning to the home screen (experiment; unsure how well it behaves)
- Folders, gestures, movable app-list icon, edge strip that opens the list on touch (Niagara-like)

## Later / ideas
- Stock-style home: a dock at the bottom plus multiple home screens you swipe left/right between.
  This is a large change: Olauncher's home is a text list with no icons and no pages, and its left/right
  swipes already launch apps, which conflicts with page swiping. It may need a new home-screen layer
  (pager, icon grid, dock) or a different base project. Decide after the daily-drive week.
- Make the open-app-list button a regular home-screen icon (movable/removable) instead of a built-in fixture
- Notification dots, widgets, icon packs, gestures, folders (see plan doc)
