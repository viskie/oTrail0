# TP — Word documents and source code (module `mod13`)

TP opens and saves Word documents, notes and scripts through FILES 1.3.0 or later. Activate FILES for phone storage, Debian, app data and configured SSH/SFTP folders. Normal Save writes back to the opened file. Save As chooses a new destination. TP offers its private notes folder when FILES is unavailable. Existing Android document grants remain usable through Recents.

Requires host **0.4.42 (65)**. Minimum Android 11 (SDK 30).

## Two editors, one chrome

The module keeps the host's module palette (`MODULE_BACKGROUND`,
`MODULE_SURFACE`, lime `MODULE_ACCENT`, cyan `MODULE_ACCENT_ALT`) and the same
compact chip controls as the other downloaded modules.

- **DOCX mode** shows a paragraph editor with Word-style formatting.
- **CODE mode** shows a monospace editor with a line-number gutter, syntax
  colours and a word-wrap switch.

Both modes share the header (back, file name, unsaved dot, format badge, SAVE,
menu), undo/redo, find & replace, save / save-as and the recent-files list.

## DOCX support

Opening a document reads `word/document.xml` and projects:

- paragraphs, including paragraphs inside tables and content controls;
- runs with **bold**, **italic**, **underline** and explicit run colour;
- heading styles (Heading 1–3, Title, Subtitle, outline levels);
- bullet numbering (`w:numPr`) and documents whose bullet glyph is plain text;
- left / centre / right / justified paragraph alignment;
- tabs and line breaks inside a paragraph.

The rest of the OOXML ZIP is retained byte-for-byte (styles, theme, images,
relationships, document properties). On save the module rewrites the body from
the live editor and writes a valid `w:numbering.xml` when bullets exist,
adding the matching content type and relationship only when they are missing.
A new document is a complete minimal `.docx` package (content types,
relationships, core/app properties, Normal/Heading/List styles and A4 section)
so Word and LibreOffice can open it.

### Fidelity limits (explicit)

- **Tables are flattened** to their paragraphs on save. Table borders, merged
  cells and column widths are not preserved.
- **Inline images, text boxes, drawing objects and footnote bodies are not
  projected into the editor.** They remain in the saved package only if they
  live in other parts; body-level drawings are dropped when the body is
  rewritten.
- Headers, footers, comments and tracked changes are not editable. Runs inside
  deleted text are ignored on load.
- Font family and font size are not exposed as controls. Run colour is
  preserved; heading size is regenerated from the heading level.
- Legacy binary `.doc`, encrypted/password-protected files, macros (`.docm`)
  and strict OOXML variants are not opened as Word documents. `.doc` is rejected
  with a message; other files can be opened as plain text.
- Ordered (numbered) lists are not created; bullets are supported. An existing
  numbered list becomes a bullet list when the body is rewritten.
- The editor is paragraph oriented: very large documents (over 8 MB) are
  rejected rather than partially loaded.

## Source-code support

Plain UTF-8 text up to **2 MB**. The highlighter recognises:

Java, Kotlin, Python, JavaScript, TypeScript, JSON, XML/HTML/CSS, C/C++,
Shell, SQL and Markdown. Detection uses the file extension and a shebang
fallback; the language can be overridden from the toolbar or menu.

Colours: keywords lime, strings yellow, comments dim blue-grey, numbers cyan,
function calls coral, types purple, XML tags orange and attributes cyan.
Highlighting is skipped above 300,000 characters so typing stays responsive;
the text is still fully editable and saved unchanged.

Controls:

- `UNDO` / `REDO` with a 60-state in-memory history;
- `INDENT` / `OUTDENT` for selected lines (four spaces; hardware Tab and
  Shift+Tab are handled too);
- `COMMENT` toggles `//`, `#` or `--` line comments;
- `FIND` opens find / replace with match counts, next, previous, replace and
  replace-all;
- `WRAP` toggles soft wrapping and updates the gutter;
- `LANGUAGE` switches syntax rules without touching the text;
- save/save-as uses the provider's URI; text is written as UTF-8.

Markdown and XML are highlighted heuristically (a scanner, not a parser).
JavaScript regular-expression literals and template interpolation are not
parsed; nested block comments are not handled.

## Files, permissions and safety

- Uses the Storage Access Framework only: `ACTION_OPEN_DOCUMENT` to open and
  `ACTION_CREATE_DOCUMENT` for save-as. No all-files permission, no broad
  storage mount and no background service.
- Read/write/persistable URI grants are requested. A provider that grants only
  read access still opens the file; saving then reports the provider error
  instead of pretending to succeed.
- Binary files are detected by NUL bytes and rejected with a message.
- Limits: 8 MB DOCX, 2 MB text, 2,048 ZIP parts and 48 MB uncompressed DOCX
  total, to avoid memory pressure and ZIP bombs.
- DOCX XML parsing disables DOCTYPE and external entities where the platform
  parser supports it.
- Unsaved changes are not written automatically. Back, Close and opening
  another file ask before discarding; the unsaved marker (`●` and `UNSAVED`)
  is always visible.

## Build and publish

The normal publisher path compiles the module against API v1 and signs the
catalog. It needs the Android build environment and the publisher key:

```sh
ANDROID_HOME=/path/to/sdk JAVA_HOME=/path/to/jdk17 \
  python3 scripts/build-module.py docs 1.0.0
```

`build-module.py` adds `DOCS-1.0.0.oTrail0` to `modules/releases/`, appends the
signed `catalog.json` entry and refreshes `SHA256SUMS`. Published versions are
immutable; use a new version for later changes. No library jars are linked: the
module uses only Android framework classes and its own OOXML/highlighter code.

## Known limitations / verification

- No Android device or emulator was attached while this version was written, so
  the DOCX round trip, the system file picker, runtime save permissions and the
  on-screen keyboard behaviours are **not device-verified** here.
- The OOXML writer is intentionally body-focused. Validate important documents
  by reopening them in Word/LibreOffice after editing, especially documents
  with tables, images or numbering.
- Undo history is memory-only and is cleared when the module process ends;
  it is not a substitute for saving.
- The module has no cloud sync, collaborative editing, PDF export, OCR or
  DOCX diffing.

## Landscape workspace

CFG on the home screen and the editor menu control typeface, font size, line spacing, terminal font, visibility and width. The left pane takes 28% by default and has a **SHELL | TREE** row. Switching views only changes which child is visible: the shell keeps running and the tree keeps its folder, expansion and selection.

**SHELL** shows the shared TP Debian prompt. **RESET SHELL** restarts TP's own broker: the old TP shell and its jobs are ended, stale input and callbacks are discarded, and a fresh local Debian prompt starts after the viewport is refitted. Reset does not reload the editor, drop unsaved edits, or touch mod3 sessions, FILES connections or the shared rootfs. Status shows Resetting, Ready or Failed. There is no automatic SSH reconnect or command replay. A prepared GOD Debian root filesystem is required for the prompt; TREE works without it.

**TREE** shows a project folder chosen with **OPEN FOLDER…** through the FILES project picker (local Debian, Phone, App Data, saved SFTP locations and Google Drive accounts). Folders open in place; tapping a file opens it in the editor after the usual unsaved-change check. The chosen root is stored as a versioned reference and restored when TP reopens. Listings load only on expansion, off the UI thread, with a 500-entry bound, and directory symlinks are not followed. Canceling the picker or failing to open a file leaves the current buffer intact. Local and SFTP files save back in place. Google Drive text and DOCX files open read-only; use Save As to write a copy to a writable location. Google Docs, Sheets, Slides and shortcuts show a clear unsupported message. Error states include Retry, and a removed FILES account or untrusted SSH key asks you to choose the folder again. TREE needs FILES 1.4.4 or later; an older FILES shows an upgrade message.

TP reconnects to its own PTY while the Android module process lives. Force-stop or reboot ends that session.

Landscape keyboard and terminal mount options are documented in [Device Shell](../../docs/device-shell.md).
