# oTraiL Refinement and Feature Suggestions

Study-based suggestions only. No code changes were made.

## 1. Module platform and catalog UX
- Version browsing is noisy: group/filter/search versions; show "latest installed" and "update available" badges.
- Rollback only remembers one previous version (`previous.<id>`). Keep a small installed-version history for rollback to any retained package.
- Delete vs purge: `deleteVersion` removes package but leaves data. Offer "delete data too" with confirmation.
- Offline catalog staleness: show last-refreshed time, background scheduled refresh, and a diff toast when newer versions appear.
- Module activation safety: add a "safe mode" that disables auto-open and exposes `crashLog()` prominently.
- Cross-module composition: formalize shared-service contracts (Debian shell reusing GOD image, shared predictors, Files pickers).
- API evolution: plan `API_VERSION=2` with default methods for backward compatibility.
- Scrollable updates/version lists: make expanded module version lists and update dialogs scrollable so long release notes and many versions are fully visible.

## 2. GOD source studio and compiler
- Incremental builds: cache per-file class outputs keyed by source hash; only recompile changed files and re-D8.
- Better project import: SAF document-tree import and recent projects list; validate `settings.gradle` earlier.
- Editor ergonomics: symbol outline, go-to-definition, persistent scroll/cursor positions.
- Project-wide search: configurable cap, streaming results, replace-in-files with preview.
- Git workflow: branch list/switch, diff view, commit templates, uncommitted change count.
- Build feedback: persist compiler logs; "open failing file at line" actions.
- Preflight for unsupported resource/build changes before attempting a build.

## 3. Debian shell and keyboards
- Toggle reliability: single "apply layout state" routine with state machine and visible "keyboard hidden" affordance.
- Autocomplete: per-context dictionaries (commands, paths, branches), fuzzy matching, frequency decay.
- Adaptive special-char row: per-layout learning with reset option.
- Clipboard row: selection handles, copy last command, paste-and-run.
- Terminal UX: scrollback search, font size, theme sync, renameable tabs, persistent sessions, scrollback export, snippets/aliases.
- Input integration: SAF file picker for `cd`/`scp`, improved hardware-keyboard mapping.
- Accessibility: larger tap targets, TalkBack labels, reduce-motion option.

## 4. Tracking, maps, and data
- Adaptive GPS sampling: speed/battery-aware intervals and batched fixes.
- Trip segmentation: auto-split on long gaps, trip naming via reverse geocoding.
- Offline routing: integrate BRouter/GraphHopper on-device; cache graphs.
- Map renderer: evaluate MapLibre/Mapsforge vector rendering; keep osmdroid fallback.
- Data quality: mark GPS jumps/outliers; show accuracy bands.
- Performance: paginate fix loading and simplify display geometry for large datasets.
- Backup: encrypted backups, multiple targets, restore dry-run verification, incremental backups.

## 5. Module-specific feature ideas
- Files: SFTP/WebDAV, zip/unzip, duplicate detection, checksum verify, batch rename, trash, favorites/recent, storage analyzer, share-to-module bridge.
- Camera: CameraX, burst/low-light, auto-attach to nearest stop/fix, geotag from trail, compression presets.
- Docs: PDF export, Markdown round-trip, table improvements, version diff.
- Opay: recurring payments, categories/budgets, opt-in SMS auto-reconciliation, charts, more statement formats.
- POP3: IMAP/SMTP sending, attachments, search, offline cache.
- Reports/Logger: exportable PDF/CSV reports, logcat capture, crash bundle export.
- SMS/Phone: templating and scheduled messages where permitted; privacy-controlled metadata views.

## 6. UX, accessibility, and theming
- Theme consistency: centralize palette tokens, support Material You dynamic color, ensure modules read shared tokens.
- Accessibility: 48dp touch targets, TalkBack labels, high-contrast/large-text, reduce motion.
- Navigation: consistent back handling, global home affordance, rotation safety.
- Empty states: standardized "no data yet" messaging and next actions.

## 8. Phone module and default-dialer integration
- Dialer keypad layout: normalize key sizing/alignment (avoid skewed rows); consider row-based LinearLayout with equal weights and consistent gravity.
- Ongoing-call controls: add speaker/mute/hold/end-call and audio input/output device selection in the empty space below the keypad; show only when a call is active.
- Becoming the default dialer is a host-app concern, not a module-only change: add an `InCallService`, dialer intent filters, Telecom role request, and in-call UI in the main app manifest/process.
- Incoming call routing: InCallService.onCallAdded must create/raise the in-call screen and bind controls to Call objects (disconnect, audio route, mute).
- SMS default app: requires SMS_DELIVER/WAP_PUSH_DELIVER receivers, SEND/SENDTO handling, and RoleManager SMS role; module-only SMS cannot replace the system messenger.
- Keep the PHONE module as a launcher/UI layer while host services own telephony state; define a host API for active-call state so modules do not bind Telecom directly.

## 7. Quality, testing, and delivery
- CI: GitHub Actions for unit tests, lint, assemble, module javac/d8 builds.
- Instrumentation: expand backup tests and module load/activate smoke tests.
- Observability: local-only crash bundles with opt-in sharing; diagnostics export.
- Release hygiene: automate catalog signing and SHA256 generation; preflight for missing prior versions.
- Documentation: per-module release notes and compatibility matrix.
