# Themes and the settings menu — design

Status: Decided 2026-12-22 (D48); the user approved this design and the mockup. The user asked for themes, starting with the current look and Catppuccin, and chose a settings icon with a menu as the place to switch. Mockup: `mockup/layout-mockup.html`, gear icon next to ⓘ (`?theme=latte` etc. opens it in a theme).

## Intent

The app has one fixed dark look. The user wants to choose its colours, and adding another theme later should be cheap. Reading of the why (not stated by the user): comfort and taste, including a light option.

## Goals

- A gear button, "Settings", left of ⓘ in the connection bar, also on first start when no profile exists. Its menu has one group, **Theme**: Default dark, Catppuccin Latte, Frappé, Macchiato, Mocha, with a tick on the current one.
- Picking a theme recolours all open windows and dialogs at once. The menu stays open so themes can be compared; Esc or a click outside closes it.
- One theme for the whole app, kept across restarts. Default dark is the default and stays exactly as it is today.
- A theme is one complete set of colours plus a name; a new one needs no change to any screen.

## Non-goals

- Following the system's light/dark setting, accent choices, user-made themes.
- A settings page. The menu is the first home for app-wide settings; the master plan's backlog item stays open.

## Approaches considered

1. **`Tokens` reads its colours from the current theme, held in Compose snapshot state (chosen).** The roughly 485 uses stay as they are, including those outside composables (JSON highlighter, connection state colours, draw code, Windows title bar), and whatever read a colour is redrawn on a change. Trade-off: the theme is process-wide state, so tests that change it must reset it.
2. A `CompositionLocal` theme. The usual Compose way, but it can't be read outside composables, so many functions would need a colours parameter. Its benefit, different themes in one window, isn't wanted.
3. Apply the theme at the next start. Simplest, but no immediate comparison.

## Design

- **Colours.** The 21 existing colours, plus the strays that are hard-coded today: text on accent, secondary text on accent, and the stronger border. Default dark keeps every current value.
- **Catppuccin mapping** (palette 1.8.0): base = background, mantle = panels, surface 0/1/2 = hover/lines/strong border, text, subtext 0 = muted, overlay 1 = faint, blue = accent and links, green/yellow/red = success/warning/error, base = text on accent. JSON: keys blue, strings green, numbers peach, literals mauve. Selection, banner, diff and search-match backgrounds are palette colours mixed into base; the search match is 25 % yellow (Default dark: 35 %), the strongest tint that keeps text at 4.5:1 in Frappé. The mockup's values are the reference.
- **Latte exceptions.** Warning text is `#8F5400`, not from the palette: the official yellow has a contrast of only 2.3:1 on Latte's background, this has 5.4:1. The activity dot keeps the official yellow. Muted and faint use the next darker official shades (subtext 1, overlay 2). JSON and success colours stay official although green (3.0:1) and peach (2.6:1) are light for text.
- **Cached colours.** Highlighted payload and diff rows are remembered as coloured text; they must be rebuilt when the theme changes. The Material colour scheme and typography must follow the theme, with a light scheme for Latte.
- **Title bar.** On Windows, caption, text and border colours follow the theme and the dark-mode flag is off for Latte. On Linux the desktop draws the title bar.
- **Keeping.** Optional `theme` id in the profiles document, written when a theme is picked. No schema bump, as for `treeLayouts` (D47). A missing or unknown id means Default dark. If the document isn't writable, the choice lasts for the session.

## Constraints

- Payload rows stay painted by `PaintedRowText`; the change must not add per-row text layouts.
- The compact connection bar must still fit at 960 dp with the extra button (D44).

## Left to the builder

- Names and file layout of the theme type and the gear drawing.
- Tests: Default dark values unchanged; every theme's normal text and warning text reach 4.5:1 on background and panel; picking a theme in the menu recolours, ticks and saves; unknown id falls back; an already shown payload row changes colour; bar layout at 960 dp.
- The Windows title bar needs a check on the user's Windows machine.
