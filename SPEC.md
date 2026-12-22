# Homestill spec

Homestill is a small, fast Home Assistant client that does two things: control devices (and glance at the readings in
each room) and watch cameras. Native on both
phones: Android at the repo root (`app/`, Kotlin, Jetpack Compose + Material 3) and iPhone in `ios/` (SwiftUI). Both apps
follow this document; when a platform has to differ, it says so here. Sister apps whose layout and habits we copy:
Spinwell (`~/code/spinwell-main`, the closest: Compose + SwiftUI, SPEC-driven) and ABS+ (`~/code/absplus`).

No Home Assistant dashboards, history, graphs, automations, notifications, widgets, energy, map or settings editor.
Sensors appear only as one-line readings inside rooms. The Home screen's own layout (room order, tile order, moving
tiles between rooms, hiding) and a Favorites tab are customizable on the phone ("Customizing Home", "Favorites");
nothing is written to Home Assistant. The layout can be exported to a file and imported on another phone. Home can be searched ("Search").

## Platforms

- Android: package `com.borodutch.homestill`, minSdk 29, target/compile 36, AGP/Gradle/Kotlin versions as Spinwell.
  Dependencies: Compose BOM + ui + foundation + material3 + activity-compose (as Spinwell), `com.squareup.okhttp3:okhttp`
  (WebSocket; Android has no platform client; 5.3.x, since 5.5 needs compileSdk 37), `androidx.media3:media3-exoplayer` + `media3-exoplayer-hls` + `media3-ui`
  (camera video). Nothing else: `org.json` for JSON, no Retrofit/Coil/Room/serialization/ViewModel/DI. R8 on for release.
  Single activity, state in plain Kotlin objects observed by Compose (`mutableStateOf`/`mutableStateMapOf`).
  `android:usesCleartextTraffic="true"` (Home Assistant on the LAN is often plain http).
- iOS: bundle `com.borodutch.homestill`, team `ACWP4F58HZ`, iOS 26.1+, iPhone and iPad (device family 1,2; iPad in all
  four orientations, so it runs in any window size), Swift 5 mode, no packages. Built with the iOS 27.1+ SDK, so on iPhone
  Duo the app runs edge to edge on both displays. Layout follows the available width only (never the device idiom, size
  class or orientation): an iPad window, iPhone Duo folded or open, and split views all just change the width.
  `URLSessionWebSocketTask`, AVKit for video, Keychain for the refresh token. Project file like Spinwell
  (`PBXFileSystemSynchronizedRootGroup`, so new files need no pbxproj edits). Info.plist: `NSAllowsArbitraryLoads = true`
  and `NSLocalNetworkUsageDescription` ("Homestill connects to Home Assistant on your network."). No
  `NSAllowsLocalNetworking`: when present, iOS ignores `NSAllowsArbitraryLoads` and blocks plain http to dotted hostnames
  (checked: `http://<mac>.<tailnet>.ts.net:8124` failed with error -1022 until the key was removed).
- English only for now. Follows the system light/dark theme (Android: Material You dynamic color on 12+). Every screen,
  sign-in included, takes its text color from the theme, never a fixed black or white (camera views excepted: white on black).
- Releases (as Spinwell): a published Forgejo release `vX.Y.Z` runs `.forgejo/workflows/release.yml`: AAB to Google Play,
  iPhone build to App Review (`ios/release.sh`), signed APK as `homestill-X.Y.Z.apk` + `homestill.apk` on the Forgejo
  and GitHub releases. Version = `versionName`/`versionCode` in `app/build.gradle.kts` (iOS build number = versionCode);
  notes in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, store texts in `appstore/` and `fastlane/`.
  Every release goes to both stores: no GitHub-only or draft releases (publishing a draft doesn't start the workflow).

## Speed is the feature

- Cold start draws the last known home from disk at once (target < 300 ms to tiles), then goes live.
- A tap sends the service call immediately and flips the tile optimistically; the live state confirms it.
- One WebSocket for everything. No polling. Nothing runs in the background: the socket closes when the app leaves the
  foreground and reconnects when it returns.

## Sign-in (username + password, native form, no browser)

- Fields: server URL, username, password. URL normalization: trim, drop trailing `/`; no scheme → try `https://` then
  `http://` (first that answers `GET /auth/providers` wins).
- `GET <base>/auth/providers`: must list a provider of type `homeassistant`, else show "This server needs a sign-in
  method Homestill doesn't support yet." An answer that isn't JSON (a proxy's login page, e.g. Cloudflare Access) → "Something
  else answered instead of Home Assistant, like a login page. If your server asks for a client certificate, tap Use a
  client certificate."
- Client certificate (mTLS), for a proxy in front of Home Assistant that asks for one (Cloudflare Access with mTLS, nginx
  `ssl_verify_client`): under the password a "Use a client certificate" button; once chosen it reads "Client certificate:
  <name>" with "Remove" beside it. It is presented whenever a server asks for one, on every request, the WebSocket and
  snapshots; a change reconnects with fresh connections (no pooled socket or TLS session from before).
  - Android: `KeyChain.choosePrivateKeyAlias` (certificates installed in system settings, the ones the Home Assistant app
    uses); the alias is stored in the prefs. ExoPlayer presents it too (`HttpsURLConnection` default socket factory).
  - iOS: a `.p12`/`.pfx` file (file picker, then its password); the file and password are stored in the Keychain. AVPlayer
    never presents a client certificate, so with one, camera cards show snapshots instead of HLS.
  - Kept when a session ends (`invalid_grant`), removed on sign-out.
- A small "Send feedback" link under the Sign in button (see Feedback), for people stuck signing in.
- `CLIENT_ID = "https://git.borodutch.com/backmeupplz/homestill"` on both platforms; `redirect_uri` = the same string
  (same origin as the client id, so Home Assistant never fetches it). It names the app in the user's HA token list.
- Flow (JSON bodies):
  1. `POST /auth/login_flow` `{"client_id":CLIENT_ID,"handler":["homeassistant",null],"redirect_uri":CLIENT_ID}`
     → `{"type":"form","flow_id":…,"step_id":"init"}`.
  2. `POST /auth/login_flow/<flow_id>` `{"client_id":CLIENT_ID,"username":…,"password":…}` →
     - `{"type":"create_entry","result":"<code>"}` → step 3;
     - `{"type":"form","step_id":"init","errors":{"base":"invalid_auth"}}` → "Wrong username or password." (any other
       `errors.base` → show it raw);
     - `{"type":"form","step_id":"select_mfa_module"}` → post `{"client_id":…,"multi_factor_auth_module":<first option>}`
       (options are in `data_schema[0].options`) and continue;
     - `{"type":"form","step_id":"mfa"}` → show a "Code" field (password and username hidden), post
       `{"client_id":…,"code":…}`; `errors.base == "invalid_code"` → "Wrong code.";
     - `{"type":"abort"}` → show `reason`, restart from step 1;
     - anything else (e.g. `{"message":"Invalid flow specified"}` after HA restarted mid-flow) → show `message`, back
       to the username and password fields (restart from step 1).
  3. `POST /auth/token` (form-urlencoded) `grant_type=authorization_code&code=…&client_id=…` →
     `{"access_token","expires_in":1800,"refresh_token","token_type":"Bearer"}`.
- Store server base URL + refresh token only (iOS Keychain; Android app-private SharedPreferences). The access token and
  its expiry live in memory.
- Refresh: `POST /auth/token` form `grant_type=refresh_token&refresh_token=…&client_id=…`. Refresh whenever the access
  token is missing or expires within 60 s, before every (re)connect and before any HTTP call. HTTP 400 (`invalid_grant`)
  → signed out: back to sign-in with "Your session ended. Sign in again." Network errors are not sign-outs.
- Sign out (Settings): `POST /auth/token` form `token=<refresh_token>&action=revoke` (ignore failures), wipe storage
  and caches (the Home layout too), back to sign-in. A session that ended (`invalid_grant`) wipes the same except the
  Home layout, so signing in again brings the customized Home back.

## WebSocket API

- `ws(s)://<base>/api/websocket`. Server sends `auth_required` → send `{"type":"auth","access_token":…}` → `auth_ok`.
  `auth_invalid` → refresh the token and retry once; a second `auth_invalid` → signed out (as above).
- Every command has an increasing integer `id`; replies are `{"id","type":"result","success",…}`. After `auth_ok`, send
  these at once (pipelined):
  - `{"type":"subscribe_entities"}` → `result` then events with `event` of:
    - `{"a":{entity_id:{"s":state,"a":attrs,"c":ctx,"lc":lastChanged,"lu":lastUpdated?}}}` — added / full state
      (the first event holds every entity);
    - `{"c":{entity_id:{"+":{"s"?, "a"?:{changed attrs}, "lc"?, "lu"?, "c"?},"-":{"a":[removed attr keys]}}}}` —
      diffs: merge `+.a` into attributes, delete `-.a` keys, replace `s` if present;
    - `{"r":[entity_id…]}` — removed.
    One event may carry several of `a`/`c`/`r`.
  - `{"type":"config/entity_registry/list_for_display"}` → `{"entities":[{"ei":entity_id,"di"?:device_id,
    "ai"?:area_id,"ec"?:0|1,"hb"?:true,"en"?:name,…}],"entity_categories":{"0":"config","1":"diagnostic"}}`.
  - `{"type":"config/device_registry/list"}` → `[{"id","area_id","name_by_user","name",…}]`.
  - `{"type":"config/area_registry/list"}` → `[{"area_id","name","icon",…}]` (list order = display order).
  - `{"type":"auth/current_user"}` → `{"name",…}` (Settings).
- Controls: `{"type":"call_service","domain","service","service_data":{…},"target":{"entity_id":…}}`. A failed
  result reverts the optimistic tile and shows the error `message` in a short snackbar/toast.
- Cameras: `{"type":"camera/capabilities","entity_id"}` → `{"frontend_stream_types":["hls","web_rtc"]}`;
  `{"type":"camera/stream","entity_id"}` → `{"url":"/api/hls/<token>/master_playlist.m3u8"}` (the path carries its own
  token: play `<base>+url` with no auth header).
- Heartbeat: `{"type":"ping"}` every 20 s while connected; no `pong` within 10 s → reconnect.
- Reconnect with backoff 1, 2, 4 … 30 s; immediately on returning to the foreground and on a network change (Android
  default-network callback, iOS `NWPathMonitor`). Each reconnect re-subscribes and refetches the three registries.
  Camera cards follow the reconnect rule under "Cameras screen".
- Debug builds only: a launch flag (`-badtoken 1` on iOS, intent extra `badtoken` on Android) that replaces the
  in-memory access token with `"x"` (future expiry) before the first connect, to exercise auth_invalid → refresh → connected.
  Android debug builds also take an intent extra `noservice` that drops every `call_service` (for looking at a real home).

## What is shown

- Home shows two kinds of entities (the domains in the table under "Home screen"); `camera` goes to Cameras. Every
  other domain (person, zone, sun, update, event, calendar, text, date/time, tts, notify, …) is ignored. Skip registry
  entries with `hb` (hidden) or `ec` set (config/diagnostic).
  - Controls: `light switch input_boolean fan cover lock button input_button scene script siren remote valve
    climate water_heater humidifier media_player vacuum lawn_mower alarm_control_panel`.
  - Settings and readings: `number input_number select input_select sensor binary_sensor weather`. These are shown
    only when they have an area and their state is not `unavailable`/`unknown` (a home is full of area-less backup
    sensors and device knobs; an unavailable reading is noise). Sensors with `device_class` `timestamp` are skipped.
- Area of an entity: its own `ai`, else its device's `area_id`, else none. Home lists areas in area-registry order
  (only those with entities), then "Other" for controls without an area. Scenes and scripts go to a "Scenes" section
  at the top if they have no area. Each section has a key: `area:<area_id>`, or the reserved `scenes` and `other` (an
  area whose id is "other" stays `area:other`). The key, not the title, identifies a room everywhere (layout, list keys).
- Keep every attribute of a shown entity (no whitelist), in memory and in the snapshot cache: the controls below read
  many of them. iOS keeps them as a `[String: Any]`-like JSON value (persisted as JSON), Android as the `JSONObject`.
- Name: `attributes.friendly_name` (else the entity id). If it starts with the area name followed by a space (case
  insensitive) and something is left, drop that prefix ("Living Room Lights" in Living Room → "Lights"). Within a section
  sort by displayed name. Never derive anything from the entity id beyond its domain: ids and names can disagree. A tile
  keeps both names: the shown one (prefix dropped) and the full one, which it shows when moved to another room.
- Snapshot cache: after each full sync and on going to the background, write the shown model (areas, entities with
  state + the attributes we use) to one JSON file in app storage; at launch draw it at once, dimmed until connected.
  It holds the sections as Home Assistant arranges them (keys and full names included); the layout is applied on top
  when drawing. A cache file from before keys existed is ignored (drawn after the first sync instead).

## Home screen

- Top bar: title "Home", a magnifier ("Search", below), a pencil ("Edit home") → the editor (below), Feedback (below; at the leading end on iOS), a gear → Settings. A slim banner under it when not connected: "Connecting…" or
  "Can't reach Home Assistant" (tap retries now). While not connected tiles are dimmed and taps do nothing.
- Column count on iOS: `columns(width, min, floor)` (pure, unit-tested) = max(floor, ⌊(width + 12) / (min + 12)⌋), width
  being the content width inside the 16 pt margins (12 pt gaps). Tiles use min 170, floor 2: 288, 343, 408 → 2;
  594 (iPhone Duo open) → 3; 1000 (13" iPad portrait) → 5; 0 (before layout) → 2. Cameras use min 320, floor 1:
  370, 594 → 1; 802 → 2; 1000 → 3.
- Sections per area, each a grid of tiles (2 columns on a phone held upright, more on wider windows: Android "Tablets
  and foldables", iOS `columns(width, min: 170, floor: 2)`; rounded cards: icon, name, one-line state). Within a section,
  controls first, then settings and readings, each sorted by name. "On"-like tiles are tinted: lights by their
  `rgb_color` when on (fallback amber, also for near-white colors, which would vanish on a light background), other
  controls by the accent color when active (column "Active" below). The tile's background takes the tint at 22%; its
  icon takes the tint blended toward the text color just enough to stand out 3:1 from that background (a blue bulb in
  dark mode, a yellow one in light mode). Readings are never tinted and not tappable.
- `unavailable`/`unknown` state (except buttons/scenes/scripts, whose state is a timestamp or `unknown` by design): dimmed,
  state text "Unavailable", not tappable.
- Tap behavior:
  - `light switch input_boolean fan`: `<domain>.toggle`. Light state text = "On · 60%" (from `brightness`/255) or "Off".
  - `cover`: `cover.toggle`; state text from `s` (Open/Closed/Opening/Closing) + `current_position`% if present.
  - `lock`: state `locked` → confirm dialog "Unlock <name>?" (destructive style) → `lock.unlock`; `unlocked`/`open` →
    `lock.lock` without a confirm; `jammed` → shows "Jammed", tap = `lock.lock` with no confirm; `locking`/`unlocking`/`opening` → no-op.
  - `button`/`input_button`: `<domain>.press`; `scene`: `scene.turn_on`; `script`: `script.turn_on`. Flash the tile.
- Long-press (Android) / context-press or a small chevron (iOS: `.contextMenu` is fine, or a sheet on long press) opens
  a detail sheet for lights, fans and covers:
  - light: on/off switch; brightness slider (if `supported_color_modes` has anything other than `onoff`) →
    `light.turn_on {"brightness_pct"}`; warmth bar if modes include `color_temp` (range `min_color_temp_kelvin`
    …`max_color_temp_kelvin`, warm on the left, drawn as an amber → white → cool-blue gradient) →
    `{"color_temp_kelvin"}`; color wheel if modes include any of `hs rgb rgbw rgbww xy` (angle = hue, clockwise from
    red at 3 o'clock; distance from the center = saturation; white center; a thumb in the picked color at `hs_color`;
    tap or drag) → `{"hs_color":[h,s]}`. Sliders, bars and the wheel send on release and at most every 300 ms while dragging.
    Between the warmth bar and the wheel, if modes include `color_temp` or a color mode: the palette (below).
  - Palette: one list of preset entries for every light, stored on the phone next to the layout (kept on sign-out,
    not in the layout export). Entries: `cold` / `warm` = the light's coolest / warmest white (`max_color_temp_kelvin` /
    `min_color_temp_kelvin`, else 6500 / 2000), `<k>K` = a white (clamped into that range), `<h>,<s>` = a color.
    Whites send `{"color_temp_kelvin"}` (Home Assistant turns it into a color on lights without `color_temp`); colors
    send `{"hs_color":[h,s]}` and are left out on lights without a color mode. Default: `cold warm 0,100 30,100
    60,100 120,100 240,100 300,100` (coolest white, warmest white, red, orange, yellow, green, blue, purple); a missing
    or broken stored list = the default, repeated entries are dropped. Swatches are 36-pt circles with an outline in 44/48-pt targets, wrapping:
    colors at full brightness, whites on the warmth bar's gradient over 2000…6500 K; tap = send at once. "Edit" turns
    on editing ("Done" ends it): a tap removes a swatch (also the defaults), "+" appends the light's current color
    (`color_mode` `color_temp` → `<color_temp_kelvin>K`, a color mode → `hs_color` rounded; disabled when there is none
    or it is already in the list), "Reset" restores the default. Edits act on the whole list, also on a light that
    hides some of it. Vectors (`swatch` / `paletteData`): modes `[color_temp, hs]` 2200…6535 K: `cold` → 6535,
    `warm` → 2200, `9000K` → 6535, `4000K` → 4000, `0,100` → hs [0,100], `junk` → none; `[color_temp]` 2700…6500:
    `0,100` → none, `cold` → 6500; stored `["cold","0,100","cold"]` → `cold 0,100`; `[rgb]` (no range): `cold` → 6500, `warm` → 2000; `[brightness]`: none. Current
    color: `color_temp` 4000 (hs [27,20]) → `4000K`; `hs` [12.3, 99.6] → `12,100`; `rgbww` [200,50] → `200,50`; off → none.
  - fan: on/off + speed slider if `supported_features & 1` → `fan.set_percentage {"percentage"}`.
  - cover: Open / Stop / Close buttons (`cover.open_cover`/`stop_cover`/`close_cover`) + position slider if
    `supported_features & 4` → `cover.set_cover_position {"position"}`.
### More devices

The sheet is built from a few control kinds, the same on both platforms: switch, slider (sends like the light
sliders), stepper (− value +, sends 600 ms after the last press), picker (menu of strings; shows the current one),
action buttons (a row of tonal buttons), code field. `f` = `supported_features`; a row whose feature bit is missing,
or whose list attribute is empty, is left out. Every call targets the tile's entity. Long-press (iOS: the same
gesture as lights) opens the sheet for every domain that has one, also where a tap acts. The sheet's title is the
name as shown on the tile (the full name for favorites and moved tiles), its subtitle the state text, as for lights.
On iPad the sheet is a form sheet, except for lights with a color wheel and alarm panels, which get a page-size sheet
(a form sheet cuts the wheel and the number pad off). Service names and feature bits were read from Home Assistant 2026.11.

| Domain | State text | Active | Tap | Sheet |
|---|---|---|---|---|
| `siren` | On / Off | on | opens the sheet (no accidental alarms) | switch → `turn_on` / `turn_off` |
| `remote` | On / Off | on | `remote.toggle` (optimistic) | none |
| `valve` | Open / Closed / Opening / Closing + `current_position`% | open, opening | `valve.toggle` (optimistic open/closed) | Open / Stop / Close (f&1 `open_valve`, f&8 `stop_valve`, f&2 `close_valve`); position slider if f&4 → `set_valve_position {"position"}` |
| `climate` | hvac mode label + ` · ` + `current_temperature` + unit ("Heat · 21.5 °C"; "Off · 19 °C") | state ≠ off | opens the sheet | header line: `hvac_action` label if present; target stepper if f&1 and mode isn't `heat_cool` → `set_temperature {"temperature"}`; low and high steppers if f&2 and mode is `heat_cool` → `set_temperature {"target_temp_low","target_temp_high"}` (both sent); mode picker (`hvac_modes`) → `set_hvac_mode {"hvac_mode"}`; preset picker if f&16 (`preset_modes`) → `set_preset_mode {"preset_mode"}`; fan picker if f&8 (`fan_modes`) → `set_fan_mode {"fan_mode"}`. Stepper bounds `min_temp`…`max_temp`, step `target_temp_step`, else 0.5 for °C and 1 for °F |
| `water_heater` | `operation_mode` label + ` · ` + `temperature` + unit | state ≠ off | opens the sheet | switch if f&8 → `turn_on` / `turn_off`; target stepper if f&1 → `set_temperature {"temperature"}` (bounds/step as climate); operation picker if f&2 (`operation_list`) → `set_operation_mode {"operation_mode"}`; away switch if f&4 → `set_away_mode {"away_mode": bool}` |
| `humidifier` | On · `humidity`% / Off | on | `humidifier.toggle` (optimistic) | switch; target slider `min_humidity`…`max_humidity` (step `target_humidity_step`, else 1) → `set_humidity {"humidity"}`; mode picker if f&1 (`available_modes`) → `set_mode {"mode"}` |
| `media_player` | `media_title` when playing/paused, else the state label (Off, Idle, On, Standby, Buffering) | playing | playing/paused → `media_play_pause`; off with f&128 → `turn_on`; else opens the sheet | title + `media_artist` lines; Previous / Play-pause / Next (f&16, f&1 or f&16384, f&32); volume slider 0–100 if f&4 → `volume_set {"volume_level": v/100}`; mute switch if f&8 → `volume_mute {"is_volume_muted"}`; power switch if f&128 or f&256 → `turn_on` / `turn_off`; source picker if f&2048 (`source_list`) → `select_source {"source"}` |
| `vacuum` | state label (Docked, Cleaning, Returning, Paused, Idle, Error) | cleaning | cleaning → `pause` if f&4, else `return_to_base`; otherwise `start` if f&8192 | Start (f&8192) / Pause (f&4) / Return home (f&16) / Locate (f&512) → `start` / `pause` / `return_to_base` / `locate`; fan speed picker if f&32 (`fan_speed_list`) → `set_fan_speed {"fan_speed"}` |
| `lawn_mower` | Docked / Mowing / Paused / Returning / Error | mowing | mowing → `pause` if f&2; otherwise `start_mowing` if f&1 | Start (f&1) / Pause (f&2) / Dock (f&4) → `start_mowing` / `pause` / `dock` |
| `alarm_control_panel` | Disarmed / Armed home / Armed away / Armed night / Armed vacation / Armed custom / Arming / Pending / Triggered / Disarming | any armed state, triggered (red) | opens the sheet (never acts) | code field when `code_format` is set (number pad for `"number"`); action buttons Arm home (f&1), Arm away (f&2), Arm night (f&4), Arm vacation (f&32), and Disarm when not disarmed → `alarm_arm_home` / `alarm_arm_away` / `alarm_arm_night` / `alarm_arm_vacation` / `alarm_disarm`, with `{"code"}` when a code was typed. Disarm needs the code when `code_format` is set; with no code, Disarm asks "Disarm <name>?" first (like unlock). Arming needs the code only when `code_arm_required`. The code is never stored |
| `number`, `input_number` | value + ` ` + `unit_of_measurement` | never | opens the sheet | slider `min`…`max`, step `step` → `set_value {"value"}` |
| `select`, `input_select` | current option | never | opens a menu of `options` (no sheet) | → `select_option {"option"}` |
| `sensor` | numbers rounded to the registry's display precision (`dp` in `list_for_display`), else as sent, + ` ` + `unit_of_measurement`; other states as sent | never | none | none |
| `binary_sensor` | by `device_class`: door, window, opening, garage_door → Open / Closed; motion, occupancy, presence → Detected / Clear; moisture → Wet / Dry; smoke, gas, carbon_monoxide, problem, safety, tamper → Detected / OK; lock → Unlocked / Locked; battery → Low / OK; connectivity → Connected / Disconnected; else On / Off | never | none | none |
| `weather` | condition label ("partlycloudy" → "Partly cloudy", "clear-night" → "Clear night", else capitalized) + ` · ` + `temperature` + `temperature_unit` | never | none | none |

State labels are the state with `_` (and, for weather, `-`) → space, first letter capitalized, unless given above.
Numbers show without a trailing `.0` ("42", "0.42"); temperatures carry `temperature_unit` after a space when present.
Mode pickers (hvac, operation) show labels; the other pickers (preset, fan, source, fan speed, select options) show
the raw strings. A vacuum or mower tap whose action's feature bit is missing opens the sheet. A stepper whose target
or bounds are missing is left out. With a `code_format`, Disarm (and arming when `code_arm_required`) stays disabled
until a code is typed; the typed code is cleared after each send; a wrong code shows the server's error over the sheet.
Picking a select option or a mode updates the tile at once (optimistic). If one area holds several hidden `onvif`
cameras, the lowest entity id moves. Icons: one plain glyph per
domain (binary sensors and sensors may pick by `device_class` where a glyph exists; no icon library).

- Optimistic update: flip `s` locally at once; if the server's state hasn't confirmed within 5 s (or the call fails),
  put back the last server state.

### Search

- Android: the magnifier turns the top bar into a text field (focused, keyboard up) with a back arrow that ends the
  search. iOS: the system search field (`.searchable`). Home filters live as you type.
- `search(rooms, query)` (pure, unit-tested) on `arrange`'s rooms: the query trimmed; blank = what Home draws. Otherwise
  every tile, hidden ones and hidden rooms included (so a hidden device is still reachable), whose displayed name, full
  name or room title contains the query, case-insensitive (no locale rules); grouped by room in Home's order, rooms
  without a match dropped. Nothing matched: "No matches" (iOS: the system's no-results view). Matching tiles behave as on Home (tap, long-press, sheet).
- Cameras are not searched (the Cameras tab is their list), and only the Home tab has search.

## Customizing Home

The phone keeps one Home layout on top of the sections Home Assistant gives (above). It only stores the user's changes,
so devices and rooms added later still appear by default, and an entity that is briefly missing (an unavailable reading
is not shown, the snapshot is drawn before a sync) keeps its place and its hidden flag when it comes back.

- Layout (stored as this JSON, both platforms; Android: its own SharedPreferences file `layout`, key `layout`; iOS:
  UserDefaults key `layout`, the JSON as a string), every field optional:
  `{"order":[room keys],"hiddenRooms":[room keys],"tiles":{"<room key>":[entity ids]},"moved":{"<entity id>":"<room key>"},"hidden":[entity ids],"favorites":[entity ids],"cameras":[entity ids]}`
  (`favorites`: see "Favorites"; `cameras`: the Cameras tab's order, see "Cameras screen").
  `moved` holds only tiles dragged out of their own room. A broken or missing layout = the default Home.
- `arrange(sections, layout)` (pure, unit-tested; the editor and Home both draw from it) → rooms, each with key, title,
  `hidden` flag and tiles, each tile with `hidden` and `moved` flags:
  1. A tile's room is `moved[id]` when that key is one of the current sections, else its own section.
  2. Room order: keys from `order` that are current sections, in that order; then the other sections in their default
     order.
  3. Tiles in a room: ids from `tiles[key]` that land in this room, in that order; then the rest that land here, in
     default order (sections first, then position within them). A moved tile shows its full name.
  4. `hidden` (tiles) and `hiddenRooms` set the flags. A hidden room stays hidden when it gains a device.
- Home draws rooms that are not hidden, with their tiles that are not hidden; a room left with no tiles is not drawn.
  Connected with nothing to draw (no devices, or every one hidden) and no search: "No devices to show".
- The editor ("Edit home", a full screen from the pencil) lists every room and tile, hidden ones included, dimmed with
  "Hidden": a header row per room (title, eye toggle, move up / move down buttons) and under it a row per tile (domain
  icon, name, star ("Add to favorites" / "Remove from favorites"; Android adds the name: "Add Lamp to favorites"; filled
  when a favorite), eye toggle, drag handle). An empty room still shows its header, so tiles can be moved into it. Drag a tile
  by its handle within its room or into another room (it lands under the header it is dropped below; nothing can go above
  the first header). Tapping a tile row opens a menu: Move up, Move down, Move to room… (every room), so everything
  works without dragging (screen readers, tests). The top bar has a back arrow / "Done" and a menu ("More options" on
  Android, "More" on iOS) with, in this order:
  - "Hide all devices" (confirm "Hide all devices?" / "Hide all"): `hidden` = the stored `hidden` ids, then every current
    tile id not already in it, in default order (sections first, then position within them). Rooms are not touched, so
    turning one tile's eye back on shows it in its room.
  - "Show all devices" (confirm "Show all devices?" / "Show all"): delete `hidden` and `hiddenRooms`; order, moves,
    favorites and cameras stay.
  - "Export layout": the system share sheet with a file `homestill-layout.json` holding the stored layout JSON with all
    seven fields present (empty when unset), so a file from either app imports on the other.
  - "Import layout": the system file picker (any file type: providers label `.json` differently), then confirm "Replace
    Home layout?" / "Replace" ("Your Home layout, favorites and camera order are replaced by the file's."). `importLayout(text)` (pure,
    unit-tested): the file must be a JSON object; each known field, when present, must have its type (`order`,
    `hiddenRooms`, `hidden`, `favorites`, `cameras`: arrays of strings; `tiles`: an object of arrays of strings; `moved`: an object
    of strings); unknown keys are ignored. Anything else shows "Not a Homestill layout" (snackbar/toast) and changes nothing.
    The stored layout becomes the file's known fields; a file whose ids aren't on this server is harmless (ids that are
    not current are kept and ignored, as always).
  - "Reset Home layout" (confirm "Reset?", then delete the layout except `favorites` and `cameras`: resetting Home keeps the other tabs).
  Changes apply at once and are saved at once; there is no Cancel.
  The editor redraws from `arrange` on every change and on every Home Assistant update while it is open.
- Saving edits the stored layout, never rebuilds it from what is shown:
  - Moving a tile to room R: `moved[id] = R`, or remove `moved[id]` when R is its own section; `tiles[R]` = R's tile ids in
    their new order, followed by the ids already in the old `tiles[R]` that are not current (kept, so they come back in
    place). The room it left needs no change (rule 1/3 drop it there).
  - Moving a room: `order` = all current room keys in the new order, followed by old `order` keys that are not current.
  - Eye toggles add to / remove from `hidden` or `hiddenRooms`; the star adds to the end of / removes from `favorites`.
- The layout belongs to the phone: the app never sends it anywhere; only "Export layout" hands it to the share sheet
  when the user asks. Sign out deletes it; a session that ended keeps it.
- Cameras keep Home Assistant's areas for pan/tilt (the layout never changes `ptzTargets`), and the Cameras tab
  only has its own order ("Edit cameras").
- Test vectors (both platforms test exactly these). Sections, in default order: `scenes` "Scenes" [scene.s];
  `area:a` "A" [light.a1 "One", light.a2 "Two", light.a4 "Four", sensor.a3 "Three"] (controls first);
  `area:b` "B" [light.b1 "B Lamp" shown as "Lamp"]; `other` "Other" [switch.o].
  | Layout | Result |
  | --- | --- |
  | none | Scenes, A [a1 a2 a4 a3], B [b1], Other [o] |
  | `order:["area:b"]` | B, Scenes, A, Other |
  | `tiles:{"area:a":["light.a2","light.a1"]}` | A [a2 a1 a4 a3] |
  | `tiles:{"area:a":["sensor.zz","light.a1"]}` (zz not current) | A [a1 a2 a4 a3]; saving a move in A keeps `sensor.zz` at the end of `tiles["area:a"]` |
  | `moved:{"light.b1":"area:a"}, tiles:{"area:a":["light.a1","light.b1"]}` | A [a1 b1 (moved, shown "B Lamp") a2 a4 a3]; B has no tiles: not on Home, empty header in the editor |
  | `moved:{"light.a1":"area:gone"}` | A [a1 a2 a4 a3] (a1 not flagged moved) |
  | `hidden:["light.a2"], hiddenRooms:["other"]` | Home: A [a1 a4 a3], no Other; editor: a2 and Other flagged hidden |
  | `order:["zz","area:a"]` | A, Scenes, B, Other; then moving B to the top saves `order` = [area:b, area:a, scenes, other, zz] |
  | `favorites:["light.b1","sensor.zz","scene.s"]` | Favorites: b1 (shown "B Lamp"), s; moving s to the top saves `favorites` = [scene.s, light.b1, sensor.zz]; Reset Home layout keeps exactly this `favorites` |
  | `hidden:["light.a2"], favorites:["light.a2"]` | Favorites: a2 (hidden on Home, still a favorite); the star on a1 saves `favorites` = [light.a2, light.a1], again = [light.a2] |
  | `hidden:["sensor.zz","light.a2"], order:["area:b"]` | Hide all devices saves `hidden` = [sensor.zz, light.a2, scene.s, light.a1, light.a4, sensor.a3, light.b1, switch.o], `order` unchanged; Home draws nothing; then the eye on a1 → Home: A [a1] |
  | `hidden:["light.a2"], hiddenRooms:["other"], order:["area:b"], favorites:["scene.s"]` | Show all devices saves exactly `order:["area:b"], favorites:["scene.s"]` |

  Import (`importLayout`): `{"hidden":["light.a2"],"x":1}` → `hidden:["light.a2"]` (unknown key dropped); `{}` → the
  empty layout; `[]`, `"layout"`, `not json`, `{"hidden":"light.a2"}`, `{"tiles":{"area:a":"light.a1"}}`,
  `{"moved":{"light.a1":1}}` → rejected. Export of the empty layout →
  `{"order":[],"hiddenRooms":[],"tiles":{},"moved":{},"hidden":[],"favorites":[],"cameras":[]}` (key order free), which imports back
  to the empty layout.

  Search, on `arrange` of the layout in the first column (none unless given):
  | Query | Result |
  | --- | --- |
  | `""`, `"  "` | as Home: Scenes, A [a1 a2 a4 a3], B [b1], Other [o] |
  | `"TWO"` | A [a2] |
  | `"b lamp"` | B [b1] (full name) |
  | `"other"` | Other [o] (room title) |
  | `" two "` with `hidden:["light.a2"], hiddenRooms:["area:a"]` | A [a2] (hidden tile in a hidden room) |
  | `"zzz"` | nothing |

## Favorites

- Bottom tab "Favorites", between Home and Cameras, always shown (it is where people look for favorites). Its top bar:
  title "Favorites", a pencil ("Edit favorites", only when there is a favorite), Feedback (see Feedback), a gear → Settings.
- Starring happens in "Edit home" (the star on a tile row), for every kind of tile, readings included. Cameras can't be
  favorites (the Cameras tab is already their list). Nothing starred yet: "No favorites yet" and under it "Tap the star
  next to a device in Edit home."
- `favorites(sections, layout)` (pure, unit-tested) → the tiles whose ids are in `favorites`, in that order, that are
  current in any section; each shows its full name (out of its room, as a moved tile). Hidden on Home doesn't matter.
  An id that is not current stays stored (it comes back in place when the device does).
- The tab draws them as one grid without headers (columns as on Home); tiles behave exactly as on Home (tap, long-press, sheet,
  "Unlock …?" confirm). Dimmed and not tappable while not connected, as Home.
- "Edit favorites" (a full screen from the pencil): a row per favorite (domain icon, full name, move up / move down,
  filled star to remove it), "Done" / back arrow; with none left it says "No favorites yet". iOS rows also drag. Moving saves `favorites` = the current favorites
  in the new order, followed by the stored ids that are not current (as `order`). Changes save at once.

## Cameras screen

- Bottom tabs "Home", "Favorites" and "Cameras" (the Cameras tab only when there is at least one camera; if the last
  camera goes while it is open, Home shows and stays when cameras return). The app opens on the *Start tab* (see Settings), and so
  does signing in again; mid-session it stays on the tab it was on.
- A vertical list of 16:9 cards, one per camera, name under each (a grid on wider windows: Android cards at least
  300 dp wide; iOS `columns(width, min: 320, floor: 1)`, so one column on iPhone and two or more on iPad). Cards on
  screen play live, muted, at once:
  - if `camera/capabilities` lists `hls`: `camera/stream` → play the HLS URL (iOS `AVPlayer`; Android ExoPlayer
    `HlsMediaSource`, low-latency live config, target offset ~2 s). Home Assistant serves low-latency HLS (H.264,
    1 s parts), so first frame should be ~1–2 s. While waiting, show the snapshot poster (below) or a dark placeholder
    with a spinner. On a playback error request a new stream URL once, then show "Stream unavailable". If
    `camera/stream` itself fails (the demo's cameras list `hls` but answer `start_stream_failed`), fall back to the
    snapshot refresh below.
  - otherwise (or on iOS with a client certificate): refresh the snapshot every 1 s.
  - Socket drop and reconnect: a stream that is playing keeps playing through a drop (HLS is plain HTTP), and so does
    the snapshot refresh of a card without a stream. When the socket is Live again, every card that isn't playing a
    stream (snapshots only, still loading, stalled, or "Stream unavailable") asks for a stream again, with its one
    retry restored. Coming back to the foreground does the same; in the background nothing plays.
  - Snapshot: `<base>` + `attributes.entity_picture` (it carries a `token=` query; no auth header). It may answer 500
    (some cameras can't make stills): then there's no poster.
- Order: by name until the user changes it. `orderCameras(cameras, layout)` (pure, unit-tested; iOS `Ha.ordered`) → the ids in the
  layout's `cameras` that are current, in that order, then the rest by name (a new camera lands at the end). A pencil in
  the top bar ("Edit cameras", only with two or more cameras) opens the same full screen as "Edit favorites", without the star: move
  up / move down, iOS rows also drag. Moving saves `cameras` = every current camera in the new order, followed by the stored ids that are not
  current. Vector: cameras a, b, c with `cameras:["c","zz"]` → c, a, b; moving b to the top saves [b, c, a, zz].
- Cards scrolled off screen stop their player. `unavailable` camera: dimmed card "Unavailable", no player.
- Tap a card → full-screen live view of that camera (black background, aspect-fit, pinch to zoom, rotates to landscape on a phone (Android: not on a tablet or an unfolded foldable,
  or in split screen, which keep their orientation),
  close button / back). Same player logic. (iOS allows landscape app-wide, so Home and Cameras rotate too.)
- Pan / tilt (full-screen view only): a camera can move when its registry platform (`pl` in `list_for_display`) is
  `onvif`, or when it is the only shown camera in its area and that area holds a hidden (`hb`) `onvif` camera. The
  second case is how a real home does it: Home Assistant's ONVIF stream can fail (a Tapo C210 whose password has
  special characters is refused by its RTSP server) while another integration streams the same camera fine, so the
  ONVIF camera is kept hidden and only moves it. A movable camera shows four arrow buttons (a translucent pad in the
  bottom corner, 44 pt/dp targets). Each tap sends one nudge to the `onvif` entity:
  `onvif.ptz {"pan":"LEFT"|"RIGHT"}` or `{"tilt":"UP"|"DOWN"}` with `"move_mode":"ContinuousMove","speed":0.5,
  "continuous_duration":1`. Tap only, no hold: the picture lags ~2 s, so holding overshoots. RelativeMove is not used:
  the C210 rejects it. No zoom buttons (pinch is the zoom).

## Tablets and foldables (Android)

Layout follows the window, not the device: a split screen, a freeform window, a folded or unfolded foldable and a
rotation each get the layout for the size they have, with no orientation lock anywhere (the full-screen camera's
landscape turn is phone-only, above).
- A window 600 dp or wider (tablets, an unfolded foldable, a phone on its side) shows a navigation rail at the start
  with the same tabs, centered vertically, instead of the bottom bar, and "Feedback" at its foot (instead of the top bar's).
- Home and Favorites tiles: `GridCells.Adaptive` with a 140 dp minimum (2 columns on a phone held upright at the default
  display size, 320 dp included), 170 dp on 600 dp and wider windows (bigger tiles on wall-mounted tablets). Tiles use the full width.
- Cameras: `GridCells.Adaptive(300 dp)` (one column on a phone and a 7" tablet held upright, 2 on most phones on their side; 2 on a 10" one held upright, 3 on its side).
- Settings, Edit home and Edit favorites are a centered column of at most 640 dp, sign-in at most 480 dp; the detail
  sheet is Material's (at most 640 dp, centered).
- Nothing resets on a fold, unfold, rotation or resize: the activity handles those configuration changes itself
  (manifest `configChanges`, including density, color mode and a keyboard attached or removed), and the open tab, search, Settings/editor and full-screen camera are also saveable state.
- Play listing: `phoneScreenshots`, plus landscape `sevenInchScreenshots` and `tenInchScreenshots` from tablet emulators.

## Settings

- Server URL, signed-in user name (`auth/current_user`), app version, "Send feedback…" (see Feedback), "Privacy policy" (opens
  https://homestill.app/privacy/ in the browser; Google Play wants the policy linked inside the app), "Sign out".
- "Start tab": Home (default), Favorites or Cameras, the tab a fresh launch opens on (Cameras opens Home while there is no camera).
  Stored on the phone (key `startTab`: `home`, `favorites`, `cameras`; not in the exported layout); sign out resets it, a
  session that ended keeps it.
- Nothing else.

## Feedback

- One tap from every main screen: a speech-bubble button ("Send feedback") in the top bar of Home, Favorites and Cameras
  (iOS: at its leading end; Android: before the gear, or "Feedback" at the rail's foot on windows 600 dp and wider). Also a
  "Send feedback" link under Sign in and a "Send feedback…" row in Settings (iOS closes the sheet first, so the toast shows once).
- It opens the mail app (`mailto:`, all but RFC 3986 unreserved characters percent-encoded, CRLF line breaks; Android
  `ACTION_SENDTO` with the subject and body as extras too) to `support@borodutch.com`, subject
  `Homestill feedback (<iPhone|iPad|Android> <version>)`, and a body of two empty lines, `--` and the details, empty ones
  left out:
  ```
  App: Homestill iPhone 1.0.8 (9)
  System: iOS 26.1
  Device: iPhone17,1
  Language: en-US
  ```
  `Device` is the hardware model (iOS `utsname.machine`; Android `MANUFACTURER MODEL`), never the device's name. Nothing
  else: never the server, the user, a token or anything from the home. `feedback(...)` (pure, unit-tested) builds it.
- No mail app (nothing handles `ACTION_SENDTO`, or iOS fails to open the link): the address, subject and details go on the
  clipboard and a long toast (iOS 5 s, Android `LENGTH_LONG`) says "No mail app opened, so the address and details are copied: paste them into an email."

## Tests and checks

- Unit tests (pure logic, no network): applying `subscribe_entities` events (a/c/r merging), building the Home model
  (domain filter, hidden/category skip, area resolution entity→device→Other, readings only with an area and a state,
  controls before readings, prefix stripping, sort), state texts for the table above, tap decisions (lock, vacuum,
  media player, alarm never acting), the pan/tilt camera rule (own `onvif`; hidden `onvif` in the area of the only
  shown camera; two shown cameras in that area → none), token-needs-refresh decision, `arrange` and the layout
  edits, hide/show all, import/export, `search`, `favorites` and their edits (the test vectors under "Customizing Home"),
  the light palette (its vectors above), the feedback email. Android JUnit
  (`testDebugUnitTest`), iOS XCTest target `HomestillTests`.
- Control testing happens only against the throwaway demo server (`tools/demo-ha.sh`: Docker Home Assistant with the
  `demo` integration on :8124, user `demo` / `demo-pass`; emulator uses `http://10.0.2.2:8124`). Its rooms hold one of
  most domains above, and a stub `onvif` integration adds `camera.gate_camera` (Garden) whose `onvif.ptz` service
  stores the last call's data in the camera's `last_ptz` attribute. Client certificates: put nginx in front of the demo
  (`ssl_verify_client optional`, redirect to a login page unless `$ssl_client_verify = SUCCESS`, WebSocket upgrade
  headers), trust its test CA in the simulator (`simctl keychain add-root-cert`) or a debug-only network security config,
  and install the client `.p12` (Android settings; iOS Debug launch flag `-cert <path> -certpass P`). The developer's real home server
  holds real door locks and lights people are using: sign in, look, and watch the
  cameras, but never call a service on it from tests.
