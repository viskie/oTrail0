# Edit the UI and build

Edit `app/src/main/java/in/otrail/UiConfig.java`.

- Colors: ARGB `0xAARRGGBB`. `BUTTON` is the background and `BUTTON_TEXT` is the label. Primary text uses `ACCENT_TEXT`, `HEADING`, `SECONDARY`; surfaces use `BACKGROUND` and `SURFACE`.
- Fonts: `BODY_FONT`, `BUTTON_FONT`, `STATUS_FONT`, `MAP_LABEL_FONT` use Android family names, such as `sans-serif`, `sans-serif-condensed`, `sans-serif-medium`, `serif`, or `monospace`.
- Sizes: edit the named `*_SIZE_SP` fields. `TEXT_SCALE` scales general labels; navigation title/instruction/summary and the status have their own sizes. `MAP_LABEL_SIZE_SP` controls app-drawn historic-place labels. `OFFLINE_MAP_TEXT_SCALE` controls offline basemap captions (default 1). The offline tile cache gets a separate identity when this scale changes.
- Dialogs: `DIALOG_*` settings independently control app-owned dialog title/body/button typography and colors, surface/accent and panel shape. `AppDialogs.Style.builder()` can override these defaults for one dialog, e.g. `new AppDialogs(context, AppDialogs.Style.builder().bodyColor(ACCENT_TEXT).build())`. `AppDialogs.progress(...)` applies the defaults to modal progress dialogs. Android-owned permission, file-picker, settings and installer screens keep system styling.
- Collapsible menu: `MENU_TEXT_COLOR`, `MENU_TEXT_SIZE_SP`, `MENU_TEXT_FONT`, and `MENU_TEXT_FONT_STYLE` control entry labels; each `MENU_ICON_*_COLOR` independently tints its entry icon. Recorded-stop rows longer than `RECORDED_STOP_EMPHASIS_AFTER_HOURS` use `RECORDED_STOP_EMPHASIS_SIZE_SP`.
- Map theme: tap the triangular map-theme icon in the top map controls to toggle the persisted light/dark base-map palette. `MAP_DARK_*` values define offline background, roads and map labels; `MAP_DARK_RASTER_MIN_LUMA`/`MAP_DARK_RASTER_MAX_LUMA` define the online raster darkening range. This affects base tiles only; trails, markers, navigation, bubbles, app controls and dialogs are drawn separately and retain their colors. Raster dark mode transforms tile colors, so satellite imagery becomes monochrome.
- Trail/map colors: `TRAIL_COLORS` contains all 31 pass colors, `CONTINUITY` controls inferred connections, `NAV_ROUTE_COLOR` controls the route, `NAV_DRIVEN_ROUTE_COLOR` controls its driven segment, and `TOLL_MARKER_COLOR` controls toll markers. Toll locations come from OpenStreetMap within `TOLL_ROUTE_OFFSET_METERS` of the route. Matching plaza names are enriched from NHAI Rajmarg Yatra's published car/jeep/van single-journey tariff when available; rates are shown with their effective/revision dates. Sampling limits and spacing use `TOLL_ROUTE_MAX_SAMPLES` and `TOLL_ROUTE_SAMPLE_SPACING_METERS`, and `TOLL_NHAI_MAX_RATE_LOOKUPS` caps rate requests per route. Offline navigation does not perform network toll lookup.
- Copy: `ENGLISH` holds main screen, navigation, settings, road/landmark and dialog labels, including formatted fragments. Keep formatting placeholders such as `%.2f` intact. It does not rename stored database values, source data or routing-engine instructions.
- Languages: `UI_LANGUAGE=""` follows the phone; set `"en"` or `"hi"` to pin it. Add translations to `TRANSLATIONS`, for example `Map.of("hi", Map.of("locate", "मेरी जगह"))`. Missing keys use English. No translations are fabricated or included by default.

Native startup/dialog colors and fonts are generated from the same file during every build; do not edit generated resources. `styles.xml` references those values.

Provider-rendered OSM/Esri raster tiles contain their own road/city typography. Their font, language and color cannot be changed by these UI tokens. Offline Mapsforge uses its zoom-dependent map theme, with density normalized for the fixed tile bridge; app-drawn place labels use the separate UI tokens above.

Build on this workstation:

```bash
cd /src/oTraiL
. /src/android-build-env/environment.sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

Install over the existing app, preserving its data:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Do not uninstall or clear storage. Signing keys must match the installed app.

Offline city/town names (e.g. Bilaspur): `CITY_LABEL_FONT`, `CITY_LABEL_STYLE`, `CITY_LABEL_COLOR`, `CITY_LABEL_OUTLINE_COLOR`, `CITY_LABEL_SIZE_SCALE`, `CITY_LABEL_OUTLINE_WIDTH`. Font family values: `default`, `sans_serif`, `serif`, `monospace`. Style values: `normal`, `bold`, `italic`, `bold_italic`. Size scale preserves the underlying zoom visibility rules. Changes automatically use a new tile cache identity. These controls apply to India offline; online raster labels remain provider-controlled.

Dark text: `INK` controls native selectors, switches, inputs, dialog/list text, stop popups and attribution. Main text helpers now honor their explicitly supplied color (`INK`, `MUTED`, etc.). `ACCENT_TEXT` still controls body accents; `HEADING` controls status/headings. Offline road text uses `MAP_ROAD_LABEL_COLOR`, other POI captions use `MAP_OTHER_LABEL_COLOR` (both default to `INK`); their font uses `MAP_TEXT_FONT` and outlines use `MAP_TEXT_OUTLINE_COLOR`. Cities use the independent `CITY_LABEL_*` settings. Provider raster tiles remain unchanged.

Vibrant finish (0.3.4): `VIBRANT_FINISH` enables layered buttons, gradients and colored panel edges. The manually selected `BUTTON` remains the starting color; `BUTTON_GRADIENT_ACCENT` and `BUTTON_GRADIENT_MIX` control its gradient. `BUTTON_EDGE_ACCENT` controls the lower accent edge, and `BUTTON_FONT_STYLE` controls label weight. `PANEL_TINT_MIX` controls panel color strength; `PANEL_ACCENTS` cycles settings card colors. Setting `VIBRANT_FINISH=false` returns flat surfaces/buttons. Base colors, fonts, sizes, map/trail colors and localization choices remain unchanged.

Psychedelic style (0.3.5): `PSYCHEDELIC_GRADIENTS`, `CANVAS_SPECTRUM`, `CANVAS_COLOR_STRENGTH` and `BUTTON_SPECTRUM` control the multi-stop gradients. `BODY_FONT_STYLE`, `BUTTON_FONT_STYLE`, `STATUS_FONT_STYLE`, `HEADING_FONT` and `HEADING_FONT_STYLE` control italics and the playful headings/buttons. City typography now uses four zoom bands, capped by `CITY_LABEL_MIN_SIZE`/`CITY_LABEL_MAX_SIZE`, multiplied by `CITY_LABEL_SIZE_SCALE`. The tile cache identity changes automatically.

Spacing: `BUTTON_INNER_PADDING_DP=4`, `BUTTON_GAP_DP=4`, `CONTROL_ROW_PADDING_DP=2`; sidebar controls use `SIDEBAR_WIDTH_DP=248`, `SIDEBAR_INSET_DP=6`, `PANEL_GAP_DP=4` and `PANEL_INNER_PADDING_DP=6`. Buttons stay 44dp high with centered labels. Button text is now 12sp; the small body/caption/secondary text sizes were increased by one.

Destination text uses `NAV_TITLE_SIZE_SP` (18sp), centered with a two-line limit; turn instructions use `NAV_INSTRUCTION_SIZE_SP` (14sp). Landscape stats stay below the scrolling right-hand controls. `SETTINGS_COLUMNS_LANDSCAPE` controls the three-column settings button rows.

Long stops use `LONG_STOP_MINUTES` (60 minutes), `LONG_STOP_COLOR`, `LONG_STOP_LABEL_SIZE_SP`, `LONG_STOP_LABEL_MIN_ZOOM`, and `LONG_STOP_LABEL_LIMIT`. Big offline city labels use `BIG_CITY_LABEL_COLOR` and `BIG_CITY_LABEL_STYLE`. Long-stop labels become bold italic when their projected screen rectangles overlap a city/town label from the installed offline map. This is an approximate collision check, since the map renderer can displace its labels. Stop-list entries and popups show existing derived inter-stop distance and average speed, including older records.

Map dropdown font: `MAP_SELECTOR_SIZE_SP` (body size +2sp). Total footer: `TOTAL_STATS_TEXT_COLOR` (neon green), `TOTAL_STATS_BACKGROUND` (dark for contrast), `TOTAL_STATS_FONT_STYLE` (bold italic).

Navigation panel: `NAV_PANEL_BACKGROUND` (black), `NAV_TEXT_SPECTRUM` (purple, magenta, violet, cyan, turquoise). Automatic long-stop labels are limited to one and hidden when they collide with another stop label; dots remain tappable.

Navigation heading, instruction and summary now use solid `NAV_TEXT_COLOR` (turquoise), without a text shader. `NAV_TEXT_SPECTRUM` remains available for the panel border/older color references.

Status/Stopped panel uses `STATUS_BACKGROUND` (black), `STATUS_TEXT_COLOR` (cyan), and `STATUS_SPEED_COLOR` (white). The speed span keeps its separate color in every movement state, including unavailable speed.

The floating Locate action shows the application icon inside a hexagon. Edit `LOCATE_SIZE_DP`, `LOCATE_BACKGROUND`, `LOCATE_LOGO_COLOR`, `LOCATE_BORDER_COLOR`, and `LOCATE_RIPPLE_COLOR`; the action and accessibility description remain Locate.

Live status speed uses metres per hour (`0f_m_hr`, m/s ×3600). A known stop always shows zero, even with weak/stale GPS. Uncertain movement remains unknown (`speed_unknown_m_hr`); distances and historical average-speed metrics retain their existing units.

Current live drive uses `LIVE_TRAIL_COLOR` (neon pink); history retains its pass palette and inferred gaps retain green. While stopped, the most recent incoming drive remains highlighted. This changes rendering only. `NAV_TITLE_BOLD` controls the destination's extra bold weight. `LOCATE_VISUAL_SCALE=.60f` reduces the logo and regular hexagon by 40%, while preserving its original touch target; `LOCATE_BEVEL_LIGHT`/`LOCATE_BEVEL_SHADOW` control its 3D edge.

Offline routing defaults: `app/src/main/java/in/otrail/RoutingConfig.java` controls the
BRouter provider URL, India coverage bounds and primary Settings captions. Settings
has a single “Download missing India routing data” action, preserving existing tiles
and downloads; retry the action after a failure. Sizes are reported by Android as
jobs start; the ready count represents validated installed tiles. Advanced expands
individual updates/imports and Valhalla URL/checksum controls. Valhalla still requires
a separately prepared compatible graph: BRouter files cannot be used by Valhalla.

Navigation camera: `NAV_FOLLOW_ZOOM` defaults to 16 and `NAV_FOLLOW_MIN_ZOOM` to 14;
`WTF_DEFAULT_ZOOM` is the initial WTF camera zoom (saved user zoom takes precedence).
Zoom is a map level, not a percentage: each +1 halves ground distance per pixel.
`RASTER_TILE_SCALE` enlarges whole OSM/Esri tiles because their text is baked into images.
Offline vector text is independently controlled by `OFFLINE_MAP_TEXT_SCALE`, city
factor bands/min/max, and `ROAD_LABEL_MIN_SIZE/MAX_SIZE/SIZE_SCALE`; theme cache keys
include these settings. Road width and navigation line colours remain separate.

Route options appear before calculating a new destination. Up to eight intermediate
cities are resolved and explicitly selected in travel order; coordinates also work
without online search. Active-route cache retains remaining via points and road
preference across restart and recalculation. Soft preferences never prohibit necessary
connectors. Online OSRM ranks the alternatives the server actually returns using
available refs/classes; alternatives and complete NH/SH references aren't guaranteed.
BRouter uses encoded highway hierarchy as an approximation for NH/SH; Valhalla uses
its general highway preference and cannot distinguish exact NH versus SH designations.
No engine promises a strict EX/NH/SH-only route. Dialog text is black on the light
surface using `DIALOG_*_COLOR`, independent of cyan map panels.

Resonations adds record/stop and audio-settings icons to its existing controls row.
Recording requires microphone permission and a visible user start, runs in a microphone
foreground service, and saves uncompressed PCM16 WAV at 48/44.1 kHz mono/stereo.
WAV headers are checkpointed every two seconds; capture stops at the RIFF size limit.
Files are app-private and appended to the looping playlist after capture. The audio
settings dialog can also choose a persistent recording folder; completed WAV copies
are written there with the same filename, and "Save existing recordings now" exports
older app-private WAVs. The app-private copy remains for playlist playback. Input/output
choices are remembered; unavailable input devices fail clearly. Multiple playback
outputs use per-player device preferences and inspect actual routed devices, removing
duplicate streams if Android sends them to one output. Dual Bluetooth or Bluetooth +
aux remains dependent on OS/device support, with system Bluetooth settings provided.
App-level multi-device playback is best effort, not guaranteed sample-synchronised.

### Purple button styling

The base app, TP, Debian Shell and Browser use the button settings in `UiConfig.java`. Set `BUTTON_FACE`, `BUTTON_ACTIVE_FILL`, `BUTTON_BORDER` and `BUTTON_LABEL` for the normal and active palette. `BUTTON_FONT`, `BUTTON_FONT_STYLE` and `BUTTON_SIZE_SP` control labels. Horizontal padding and minimum height use dp. `BUTTON_GLOW_PX` controls the halo outside the rim in physical pixels (default 2), independent of screen density. Rebuild the host APK to apply changes.

The compact preset uses 10 sp bold sans-serif labels, a content-sized face, 12 dp horizontal and 6 dp vertical insets and a 14 dp corner radius capped at half the face height. Text buttons include the font metrics in their measured height. The map toolbar and hamburger retain their dedicated icon drawables.
