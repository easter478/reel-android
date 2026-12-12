# Reel (Android) — theme

Source of truth for how Reel looks. In code: `app/src/main/java/com/reel/player/ui/Theme.kt` (`Tokens`, `Cinema`, `Space`, `Radius`, `Type`, `Motion`). Components read these and never hard-code colours or sizes.

## Design philosophy

**Cinema minimalism: clarity, deference, depth** (picked with ui-ux-pro-max: "Minimalism & Swiss" + "cinema dark + play red").

- **Deference** — the video is the hero. Player controls fade in on tap and hide after 3.5 s while playing. The video area is always black.
- **Clarity** — one quiet layout per screen, large title, short plain labels ("Keep playing in the background", not "Background audio service"). Clock digits are tabular so the time never jitters.
- **Depth** — the floating tab bar is real frosted glass (Haze) over a soft wash; cards and groups are low-alpha tints with a hairline rim, so they blend into the background instead of sitting on it.
- **One accent** — rose `#E11D48` for play, progress, selection and primary buttons. Nothing else is coloured.

## Themes

Two only: **Light** and **Dark**, plus **Match system** (default). On Android 12+ the choice is handed to the system (`setApplicationNightMode`) so the launch screen matches it.

| Token | Light | Dark |
|---|---|---|
| text | `#1C1C1E` | `#F5F5F7` |
| muted (also field placeholders) | text @ 68% | text @ 64% |
| faint | text @ 40% | text @ 40% |
| accent (fills) | `#E11D48` | `#E11D48` |
| accentText | `#BE123C` | `#FB7185` |
| accentSoft | accent @ 12% | accent @ 20% |
| glassTint (cards, groups) | white @ 58% | white @ 6% |
| chromeTint (tab bar, over a 30 dp Haze blur) | white @ 55% | `#1C1C1E` @ 35% |
| sheet (app sheets, dialogs, menus — solid so the page never ghosts through) | `#F7F7FA` | `#1A1A1D` |
| sheetTint (player panels over video) | `#F7F7FA` @ 96% | `#161618` @ 95% |
| row (fields, chips, segmented track) | text @ 6% | white @ 8% |
| segmentOn (selected segment) | white | white @ 16% |
| hairline | text @ 10% | white @ 12% |
| wash | `#F2F2F7` → `#E5E5EA` | `#1C1C1E` → `#0B0B0D` |
| glows | rose @ 10%, indigo @ 8% | rose @ 16%, indigo @ 12% |
| good / warn / bad | `#16A34A` / `#D97706` / `#DC2626` | `#22C55E` / `#F59E0B` / `#F87171` |

**On-video chrome (`Cinema`)** is the one deliberate exception: it is white-on-scrim in both themes, because it sits on top of the picture. Scrims are black gradients (62% top, 72% bottom); buttons are black @ 38% pills with a white @ 14% rim; text has a soft shadow. Other `Cinema` tokens: letterbox black, seek thumb white, chapter tick black @ 55%, thumbnail badge black @ 55%, panel scrim black @ 35%, error scrim black @ 70%, music art tile white @ 8% on an `audioBase` `#0B0B0D` wash with a faint accent glow. Player **panels** (audio, subtitles, speed, info…) follow the theme with `sheetTint`, which is near-solid because Haze cannot blur a video surface.

## Type, spacing, shape, motion

- System sans (Roboto). Hero 32/700, title 20/600, heading 17/600, body 15, small 13, caption 12/500, label 12/600 caps, clock 13/500 tabular.
- Spacing: 4, 8, 12, 16, 20, 24, 32.
- Radius: 8 / 14 / 20 / 28, pills 99. Video thumbnails 14 (card radius).
- Touch targets ≥ 44 dp (icon buttons 44, transport 48–72). Thin-looking chips (36 dp) and seek bars keep a 44–48 dp hit area (`minimumInteractiveComponentSize`).
- Motion: press 160 ms (scale .9), fades 250 ms, screen slides 280 ms. No bouncing.

## Do / don't

- Do: cards, settings groups, search and text fields, chips and menus blend into the wash (low-alpha tint + hairline). Never solid grey or black boxes.
- Do: text at 4.5:1 or better on its surface (accentText is the accent for text on the background; accent itself only as a fill with white text).
- Do: every icon-only button has a content description; labels stay visible above fields (never placeholder-only).
- Do: theme changes reach every screen, sheet, dialog, dropdown, empty state, the share-login prompt and the player panels.
- Don't: hard-code colours in screens or components (wash art and every `Cinema` value live in `Theme.kt`).
- Don't: add more themes or accent pickers — the user asked for few, good themes.
- Don't: outline new or changed UI in red, or add highlight switches.
- Don't: use emoji as icons (Material Symbols Rounded only).
