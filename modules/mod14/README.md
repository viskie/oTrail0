# KB — oTraiL keyboard (module ID `mod14`)

KB extracts the Debian Shell keypad into a reusable keyboard module. It implements the host
`ModuleV1` API and the optional `KeyboardV1` keyboard contract.

## Install and enable

1. Install and activate **KB 1.0.0** from Extension modules.
2. Open KB and tap **Open keyboard settings**.
3. Enable **oTraiL KB**, then choose it as the current keyboard.

Android does not allow an ordinary app to switch the system keyboard silently. This one-time
user step is deliberate. Once enabled, oTraiL KB is used by every oTraiL screen, downloaded
module, dialog and other Android app text field. **Choose keyboard** opens the system picker.

## Layout

- The first row is `ESC`, `TAB`, `^C`, `^D`, `^L` and the four cursor arrows.
- Letters, digits, `CAPS`, `CTRL`, symbols and common shell punctuation match the Debian
  Shell keypad. Keys fire on touch-down, Backspace repeats, and haptics are on by default.
- `SPACE`, `⌫` and `ENTER` use normal Android key events when KB is used as the system IME.
- The same view replaces the Debian Shell keypad after KB is active. If KB is not active,
  Debian Shell keeps its built-in fallback keypad.

## Module settings

The module screen includes a live text field for testing the keypad, plus buttons to open
Android keyboard settings and the keyboard picker. The module uses host `UiConfig` colours,
the module accent and the compact 31 dp key rows.

## Compatibility

KB 1.0.0 requires host oTraiL 0.4.51 (74) or newer, module API 1, and Android API 30 or newer.
