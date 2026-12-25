---
type: feature
title: Themes, layout and window
description: How colours come from a switchable theme (D48, Default dark plus four Catppuccin flavours) through Tokens and AppTheme, how the compact layout adapts to small windows (D44), and how the main window is sized, scaled on HiDPI Linux (D38), coloured on Windows and diagnosed with the window geometry log.
tags: [ui, theme, catppuccin, layout, window, hidpi]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-612c2f905100778d84874dbb
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/DisplayScale.kt
  - id: openwiki-source-856eafbdcec5ececff07f5a1
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/theme/AppTheme.kt
  - id: openwiki-source-ef7d8ff2f9379870673cfbbe
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/theme/Theme.kt
  - id: openwiki-source-d4c4fdea8ae61c45715d7112
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/theme/Tokens.kt
  - id: openwiki-source-3ec9f1f702c207102aa1f43d
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/ThemeChoice.kt
  - id: openwiki-source-0a93fe897ac097e87b4cbeb6
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/WindowPlacement.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Themes, layout and window

## Themes (D48)

Design: `docs/superpowers/specs/2026-12-22-themes-design.md`. The app has five themes, picked app-wide in the **Settings** gear menu of the connection bar (`ui/connection/SettingsMenu.kt`):

| `Theme` | id (stored) | Light |
| --- | --- | --- |
| Default dark (the mockup's colours) | `default-dark` | no |
| Catppuccin Latte | `catppuccin-latte` | yes |
| Catppuccin Frappé | `catppuccin-frappe` | no |
| Catppuccin Macchiato | `catppuccin-macchiato` | no |
| Catppuccin Mocha | `catppuccin-mocha` | no |

The Catppuccin palettes (1.8.0) are in `ui/theme/Catppuccin.kt`. Following the system setting, accent choices and custom themes are not included.

**How colours reach the UI.** A `ThemeColors` holds every colour a theme sets: surfaces, lines and menu, text levels, accent and on-accent, ok/warn/err, the activity dot, pinned banner, search match, diff backgrounds, link and the four JSON highlight colours. `Tokens` exposes each as a getter over `Tokens.theme`, which is Compose snapshot state. A decision-log exception to "no global mutable singletons" allows this, because code outside composables (the JSON row highlighter, the Windows title bar) reads colours too. A colour read on use recomposes when the theme changes; a colour copied into a `val` or an unkeyed `remember` does not, so code must read on use or key the `remember` on the theme. `AppTheme` maps the theme onto a Material 3 light or dark colour scheme and typography, remembered per theme, and `Main` wraps the whole window in it.

**Choosing and keeping.** `SavedSettings.chooseTheme(theme)` (`ui/ThemeChoice.kt`) sets `Tokens.theme` and calls `setTheme(id)`, which writes the settings file at once if it is writable and otherwise keeps the theme for the session (see [Profiles and settings](../configuration/profiles.md); the `theme` field is optional, no schema bump). At startup `Main` applies `Theme.byId(saved theme)`; a missing id, or one from a newer version, gives Default dark. Ids are stored, so they must never change. On Windows the title bar is recoloured on every theme change (see [Windows](../operations/windows.md)).

## Compact layout (D44)

Design: `docs/superpowers/specs/2026-12-15-compact-layout-design.md`. The target is 1366×768 (about 1366×700 dp of content), the minimum window 960×600 dp. The rule is that a value is shown whole or not at all, and hidden things are named. `AppWindowContent` provides the content's width and height as composition locals (`LocalAppContentWidth`, `LocalAppContentHeight`) for these decisions:

- **Tree:** columns give way by pane width with a "Hidden: …" line, count columns grow to the totals, and the tree can fold to a rail (since D47 the widths are computed from the Topic column; see [Topic index and tree](../runtime/topic-index-and-tree.md)).
- **Inspect below 760 dp:** secondary actions move into More ▾, history narrows to two-line entries and folds (folded by default below 560 dp), metadata starts as one line on short windows, and the gutter fits its digits.
- **Status strip:** counters drop by rank behind "+N more"; rate, ingress loss and any warning always stay, and the release update hint is shown whole (see [About dialog and release update hint](about-and-update-hint.md)). A notice keeps up to 280 dp before counters stop giving way, with the full text on hover.
- **Dialogs** are clamped to the usable screen area (`dialogSize`); the profile dialog is taller than a 1366×768 work area.

The payload wrap minimum also depends on the window width (140 columns above 1,080 dp, 40 below; see [JSON folding and wrap to width](../payload/json-folding-and-wrap.md)).

## The main window

`Main` creates the Compose window (`ui/WindowPlacement.kt`):

- **Size.** `initialWindowSize` takes the saved size, or 1600×900 dp, raises it to the 960×600 dp minimum and shrinks it to the primary screen's usable area (`GraphicsEnvironment.maximumWindowBounds`); the screen wins over the minimum. The window opens centred. `applyMinimumSize` stops resizing below the minimum, again capped by the screen. AWT user-space units match dp on Windows and macOS scaling.
- **Saved on close.** The window size and tree split are written through `SavedSettings.saveOnClose` when the window closes.
- **Icon.** `/icons/mqtt-discover.png` from the jar; a missing icon keeps the platform default.
- **HiDPI on Linux (D38).** `DisplayScale.apply()` runs before the first AWT call. GNOME's XWayland native scaling gives X clients physical pixels and announces the scale only through `Xft.dpi`, which OpenJDK's X11 toolkit doesn't read. On Linux, when neither `GDK_SCALE` nor `sun.java2d.uiScale` is set, it runs `xrdb -query` (2 s timeout) and sets `sun.java2d.uiScale` to the whole factor `Xft.dpi / 96` when that is at least 2.
- **Windows title bar.** `WindowsTitleBar.apply` asks DWM for dark or light mode and caption, text and border colours from the current theme; elsewhere the window manager owns the title bar.

### Window geometry log

`WindowGeometryLog.attach(window)` is a diagnostic for an open report (2026-12-25): on Windows, a window dragged from the laptop to an external monitor grew behind the taskbar. It logs geometry only (window bounds and maximized state, content size and insets, the screen's id, bounds, usable area and scale, and on Windows the native rectangle and DPI). It writes a line when the window opens or reaches another screen, when size, maximized state or content size change, and once when the window runs past the usable area of the one screen it is on. Details are in [Diagnostics and logging](../operations/diagnostics-and-logging.md).

## Tests

`ThemeTest`, `ThemeChoiceTest` and `ThemeSwitchUiTest` (themes, ids, persistence, recolouring on switch), `InspectLayoutTest` and `TreeColumnsTest` (compact layout), `DisplayScaleTest`, `WindowGeometryLogTest`, and the window-size helpers' tests.

## Related pages

- [Profiles and settings](../configuration/profiles.md)
- [Windows](../operations/windows.md)
- [First start and guided tour](first-start-and-tour.md)
- [Topic index and tree](../runtime/topic-index-and-tree.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
