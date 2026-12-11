# Debian Shell manager (module ID `mod3`)

Debian Shell is the map launcher and shell-manager UI. It does **not** carry the Debian root filesystem any more.

## Shared image

The verified Debian Trixie ARM64 root filesystem is packaged with **GOD 4.3.0 (`mod1`)**. Install and activate GOD for Debian Bash. Android Device Shell can run independently. Debian Shell starts GOD's `shellSetup` task once, and both GOD's simple Shell tab and this module launch the same private image at:

`files/modules/data/mod1/debian/rootfs`

If GOD is missing, Debian Shell explains what to install instead of downloading a second image.

## Shell manager

- The map icon appears only while this module is active.
- Long-press the map icon for the compact in-app shell; long-press again or press Back to release it.
- Open the module for the full manager.
- `+ TAB` offers Debian Bash and Android Device Shell. Every tab keeps its own process, output, scroll position and command history.
- Tap a tab to switch. Long-press a tab to close it.
- `HIST` lists the current tab’s command history; selecting an entry inserts it at the shell cursor without submitting it, so it can be edited first. Every command typed in any tab is recorded, and the history survives tab closes, HALT, REPAIR and app restarts.
- A **suggestion strip above the ESC row** filters the current partial word as you type. Suggestions come from words and commands previously typed in the shell, learned next-word pairs, a built-in English/shell word list and an optional `dictionary.txt` in the module data directory. Tap a suggestion to complete the word (or insert the next word after a space) without submitting the line. Nothing leaves the phone.
- Keys fire on finger-down rather than on release, Backspace auto-repeats while held, and keypad haptics are on by default; all can be turned off under **TEXT**. The keypad rows are 11% taller than 2.1.5, and the terminal re-fits the remaining space above the keypad whenever the rows are shown, hidden or the view resizes.
- The clipboard row collapses to the height of its text when shown, saving vertical space for the terminal.
- Tabs, PTYs and scrollback survive rotation, returning to the map/extensions and normal backgrounding. Reopening the manager restores the same sessions. If Android kills the module process, the last tab snapshot is restored on next open and each tab starts a fresh shell.

Long-press a terminal line to select the word under your finger; the selection bar appears when you lift your finger, so scrolling never opens it. After the bar is up, drag on the shell to extend the selection across lines, then tap **COPY** in the bar (or **ALL** to select the whole transcript and **DONE** to clear). A tap without a drag dismisses the bar, and tapping a normal key or switching tabs clears the selection. This replaces the previous behaviour where long-pressing a canvas-rendered terminal selected nothing.

The full manager bundles xterm.js 5.5.0 and FitAddon 0.10.0. Each tab has a terminal grid, a separate alternate screen and up to 3,000 lines of scrollback. Changing the viewport updates the Debian PTY dimensions. Swiping vertically in a full-screen TUI (Codex, Freebuff and similar) sends wheel events; TUIs without mouse reporting fall back to PageUp/PageDown.

Tap **TEXT** (after REPAIR/HALT) to choose oTrail Dark, AMOLED or High contrast, open the colour slots, switch between System Mono and JetBrains Mono, set the font size from 10 to 24, turn keypad haptics on or off, or collapse the clipboard and keyboard rows.

### Colours

**Colours** lists every slot with its current hex value: background, primary text, secondary (dim) text, cursor, selection and the sixteen ANSI colours. Each slot opens a compact full-spectrum picker: drag inside the saturation/value square and along the hue strip, then tap **Apply**. Changes apply immediately to every open tab and are remembered. Preset themes keep a 4.5 minimum contrast ratio; once you pick your own colours they are used exactly. **Reset all** (or the TEXT entry of the same name) returns to the preset palette.

The shell keypad uses 11 sp labels; the bottom navigation row wraps to its text height.

## Input and clipboard

The built-in keypad sends shell escapes for arrows, Backspace and Delete, so cursor editing works as it does in a terminal. Enter (and Ctrl+Enter, on the keypad or a hardware keyboard) sends CR, which submits the prompt even inside TUI input boxes instead of inserting a newline. Hardware keyboards map printable keys, Backspace, Delete, arrows, Home/End, Tab, Escape and Enter to the same shell input.

Tapping the terminal grid focuses it for hardware keys without opening the Android soft keyboard; all touch typing goes through the shell keypad.

Readline's erase replies are applied immediately to the terminal buffer. Backspace therefore removes the character on screen at once instead of waiting for Enter to redraw the prompt.

- `COPY` copies the terminal selection to the Android clipboard, from the same path the selection bar uses. With nothing selected it asks you to long-press and select first instead of copying the whole transcript.
- `PASTE` injects clipboard text into the active shell.
- `SEL ALL` selects the terminal for a manual copy.
- Shortcuts: `Ctrl+Shift+C` copy, `Ctrl+Shift+V` paste, `Ctrl+Shift+A` select all.

Shell, session and terminal failures are reported to the **LOGGER** module (`mod6`) through the host event log, so launch, resize, state-save and copy errors appear there with the `Debian Shell / error` tag.

## Compatibility

Debian Shell 2.1.17 requires host oTraiL 0.4.38 (61) or newer and GOD 4.3.0. It uses the host's packaged PRoot binaries. Shells share the app UID; the fake Debian root is not Android root.
