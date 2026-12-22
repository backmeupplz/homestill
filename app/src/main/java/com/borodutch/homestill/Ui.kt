@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.borodutch.homestill

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.security.KeyChain
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun HomestillTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    // The Surface sets the text color for screens without a Scaffold (sign-in); bare Text would be black in dark mode
    MaterialTheme(colorScheme = scheme) { Surface(color = scheme.background, content = content) }
}

@Composable
fun Root() {
    if (Ha.base == null) { SignIn(); return }
    // saveable: also kept if the activity is ever recreated (fold, resize and rotation don't recreate it, see the manifest)
    var settings by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(Ha.startTab) } // home, favorites, cameras
    var query by rememberSaveable { mutableStateOf<String?>(null) } // Home's search; null = not searching
    var focusSearch by remember { mutableStateOf(false) } // set by the magnifier: the field takes focus once
    var full by rememberSaveable { mutableStateOf<String?>(null) }
    val wide = wide()
    val ctx = LocalContext.current
    val tabs = listOfNotNull(Triple("home", Ic.Home, "Home"), Triple("favorites", Ic.Star, "Favorites"), Triple("cameras", Ic.Camera, "Cameras").takeIf { Ha.cams.isNotEmpty() })
    val shown = if (tab == "cameras" && Ha.cams.isEmpty()) "home" else tab
    val favs = favorites(Ha.sections, Ha.layout)
    val q = query.takeIf { shown == "home" }
    val live = Ha.status == Status.Live // offline, an empty list may only mean "not synced yet": no empty text then
    LaunchedEffect(Ha.cams.isEmpty()) { if (Ha.cams.isEmpty() && tab == "cameras") { tab = "home"; editing = false } } // no jump back when they return
    when {
        full != null -> { BackHandler { full = null }; FullCamera(full!!) { full = null } }
        settings -> { BackHandler { settings = false }; Settings { settings = false } }
        editing -> { BackHandler { editing = false }; when (shown) {
            "favorites" -> EditFavorites { editing = false }
            "cameras" -> EditCameras { editing = false }
            else -> EditHome { editing = false }
        } }
        // wide windows: a rail at the start instead of the bottom bar, around the same Scaffold, so the tabs keep their state
        else -> Row(Modifier.fillMaxSize()) {
            if (wide) NavigationRail(windowInsets = Bars.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
                Spacer(Modifier.weight(1f))
                for ((k, i, l) in tabs) NavigationRailItem(shown == k, { tab = k }, { Icon(i, null) }, label = { Text(l) })
                Spacer(Modifier.weight(1f))
                // wide windows: Feedback at the rail's foot instead of the top bar
                NavigationRailItem(false, { sendFeedback(ctx) }, { Icon(Ic.Feedback, null) }, Modifier.padding(bottom = 12.dp), label = { Text("Feedback") })
            }
            Scaffold(
                // the rail already pads the start side
                Modifier.weight(1f).then(if (wide) Modifier.consumeWindowInsets(Bars.only(WindowInsetsSides.Start)) else Modifier),
                contentWindowInsets = Bars,
                topBar = {
                    val top = Bars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
                    Column {
                        if (q != null) {
                            BackHandler { query = null }
                            TopAppBar(title = { SearchField(q, focusSearch, { focusSearch = false }) { query = it } }, navigationIcon = { IconButton({ query = null }) { Icon(Ic.Back, "Close search") } }, windowInsets = top)
                        } else TopAppBar(title = { Text(shown.replaceFirstChar { it.uppercase() }) }, windowInsets = top, actions = {
                            if (shown == "home") {
                                IconButton({ query = ""; focusSearch = true }) { Icon(Ic.Search, "Search") }
                                IconButton({ editing = true }) { Icon(Ic.Edit, "Edit home") }
                            }
                            if (shown == "favorites" && favs.isNotEmpty()) IconButton({ editing = true }) { Icon(Ic.Edit, "Edit favorites") }
                            if (shown == "cameras" && Ha.cams.size > 1) IconButton({ editing = true }) { Icon(Ic.Edit, "Edit cameras") }
                            if (!wide) IconButton({ sendFeedback(ctx) }) { Icon(Ic.Feedback, "Send feedback") }
                            IconButton({ settings = true }) { Icon(Ic.Settings, "Settings") }
                        })
                        Banner()
                    }
                },
                bottomBar = {
                    if (!wide) NavigationBar { for ((k, i, l) in tabs) NavigationBarItem(shown == k, { tab = k }, { Icon(i, null) }, label = { Text(l) }) }
                },
            ) { pad ->
                // the Scaffold's insets leave out the keyboard: while searching, the last results scroll above it
                Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding()) {
                    when (shown) {
                        "cameras" -> CamerasScreen { full = it }
                        "favorites" -> TileGrid(listOf(Room("favorites", "", false, favs.map { Spot(it, false, false) })),
                            "No favorites yet\nTap the star next to a device in Edit home.".takeIf { live || Ha.layout?.strings("favorites").isNullOrEmpty() })
                        else -> {
                            val grid = rememberLazyGridState()
                            // the grid keeps its place by the first visible tile's key: new results start at the top instead
                            LaunchedEffect(q) { if (!q.isNullOrBlank()) grid.scrollToItem(0) }
                            TileGrid(search(arrange(Ha.sections, Ha.layout), q.orEmpty()), if (!q.isNullOrBlank()) "No matches" else "No devices to show".takeIf { live }, grid)
                        }
                    }
                }
            }
        }
    }
}

/** System bars and the camera cutout: what the rail, the top bar and the content keep clear of. */
val Bars @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** A window of 600 dp or wider (tablets, an unfolded foldable, a phone on its side, a wide split screen): the rail instead of the bottom bar. */
@Composable
fun wide() = LocalConfiguration.current.screenWidthDp >= 600

/** Fills the space, but as a column of at most [max] in its middle: lists and settings on a tablet. Narrower windows are unchanged. */
fun Modifier.readable(max: Dp = 640.dp) = fillMaxSize().wrapContentWidth().widthIn(max = max).fillMaxWidth()

/** [readable] for a list: it stays full width so dragging in the side margins scrolls it too, with its rows in the middle [max]. */
@Composable
fun ReadableList(pad: PaddingValues, state: LazyListState, max: Dp = 640.dp, content: LazyListScope.() -> Unit) =
    BoxWithConstraints(Modifier.padding(pad)) {
        LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(horizontal = ((maxWidth - max) / 2).coerceAtLeast(0.dp)), content = content)
    }

/** The top bar's search field: focused with the keyboard up when [focus] (it just opened); the keyboard's search key hides the keyboard. */
@Composable
fun SearchField(q: String, focus: Boolean, onFocused: () -> Unit, onChange: (String) -> Unit) {
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val clear = Color.Transparent
    TextField(q, onChange, Modifier.fillMaxWidth().focusRequester(field), placeholder = { Text("Search") }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        colors = TextFieldDefaults.colors(focusedContainerColor = clear, unfocusedContainerColor = clear, focusedIndicatorColor = clear, unfocusedIndicatorColor = clear))
    LaunchedEffect(focus) { if (focus) { field.requestFocus(); onFocused() } }
}

@Composable
fun Banner() {
    if (Ha.status == Status.Live) return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth().clickable { Ha.connectNow() }) {
        Text(if (Ha.status == Status.Connecting) "Connecting…" else "Can't reach Home Assistant", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun SignIn() {
    val scope = rememberCoroutineScope()
    var server by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(Ha.notice) }
    fun go() {
        if (busy) return
        busy = true; error = null
        scope.launch { try { Ha.login(server, user, pass, code) } catch (e: Msg) { error = e.message }; busy = false }
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(28.dp)
            .wrapContentWidth().widthIn(max = 480.dp), // a form, not a banner, on a tablet
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Ic.Home, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text("Homestill", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp, bottom = 28.dp))
        val go = KeyboardActions(onGo = { go() })
        if (Ha.mfa) {
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Code") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go), keyboardActions = go)
        } else {
            OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), label = { Text("Server URL") }, singleLine = true,
                placeholder = { Text("http://homeassistant.local:8123") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next))
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go), keyboardActions = go)
            val act = LocalActivity.current
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ act?.let { a -> KeyChain.choosePrivateKeyAlias(a, { alias -> if (alias != null) a.runOnUiThread { Ha.useCert(alias) } }, null, null, null, Ha.cert) } },
                    Modifier.weight(1f)) { Text(Ha.cert?.let { "Client certificate: $it" } ?: "Use a client certificate", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (Ha.cert != null) TextButton({ Ha.useCert(null) }) { Text("Remove") }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
        Spacer(Modifier.height(24.dp))
        Button(::go, Modifier.fillMaxWidth().height(52.dp), enabled = !busy) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = LocalContentColor.current) else Text("Sign in")
        }
        val ctx = LocalContext.current
        TextButton({ sendFeedback(ctx) }, Modifier.padding(top = 12.dp)) { Text("Send feedback", style = MaterialTheme.typography.bodySmall) }
    }
}

/** *Send feedback…* (SPEC "Feedback"): the mail app with the email filled in. With none, the address and details go on the
 *  clipboard instead (nothing in them is private) and a toast says so. */
fun sendFeedback(ctx: Context) {
    val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    // the model, never the name the person gave the device
    val mail = feedback("Android", info.versionName.orEmpty(), info.longVersionCode.toString(), "Android ${Build.VERSION.RELEASE}",
        "${Build.MANUFACTURER} ${Build.MODEL}", java.util.Locale.getDefault().toLanguageTag())
    val send = Intent(Intent.ACTION_SENDTO, android.net.Uri.parse(mail.url)).putExtra(Intent.EXTRA_SUBJECT, mail.subject).putExtra(Intent.EXTRA_TEXT, mail.body)
    try {
        ctx.startActivity(send)
    } catch (_: RuntimeException) { // no mail app, or a broken one (SecurityException)
        ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Homestill feedback", mail.text))
        Toast.makeText(ctx, "No mail app opened, so the address and details are copied: paste them into an email.", Toast.LENGTH_LONG).show()
    }
}

/** Home and Favorites: rooms of tiles (a room without a title gets no header), with the detail sheet and the unlock confirm.
 *  [empty] is shown when there is no tile; null shows nothing. */
@Composable
fun TileGrid(rooms: List<Room>, empty: String?, grid: LazyGridState = rememberLazyGridState()) {
    var sheet by remember { mutableStateOf<Tile?>(null) }
    var confirm by remember { mutableStateOf<Tile?>(null) }
    val live = Ha.status == Status.Live
    if (empty != null && rooms.all { it.tiles.isEmpty() }) Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    // 2 columns on every phone held upright; wider windows fit more (larger tiles there: tablets are read from across the room)
    LazyVerticalGrid(GridCells.Adaptive(if (wide()) 170.dp else 140.dp), Modifier.fillMaxSize().alpha(if (live) 1f else 0.6f), grid, contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (r in rooms) {
            if (r.title.isNotEmpty()) item(key = "h:" + r.key, span = { GridItemSpan(maxLineSpan) }) {
                Text(r.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, top = 10.dp))
            }
            items(r.tiles, key = { r.key + "|" + it.t.id }) { (t) -> EntityTile(t, live, { sheet = t }, { confirm = t }) }
        }
    }
    // fully open at once: the color wheel would sit below a half-open sheet
    sheet?.let { t -> ModalBottomSheet({ sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { Detail(t) } }
    confirm?.let { t ->
        AlertDialog({ confirm = null }, title = { Text("Unlock ${t.name}?") },
            confirmButton = { TextButton({ Ha.call("lock", "unlock", t.id, flip = "unlocking"); confirm = null }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Unlock") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}

private val Amber = Color(0xFFFFB300)

/** The light's own color; near-white (or none) → amber, so the tint stays visible on a light theme. */
fun lightColor(a: JSONObject): Color = a.optJSONArray("rgb_color")?.takeIf { it.length() == 3 && (0..2).any { i -> it.optInt(i) < 200 } }
    ?.let { Color(it.optInt(0), it.optInt(1), it.optInt(2)) } ?: Amber

/** [c] blended toward [ink] (the text color) just enough to stand out 3:1 from [bg], the WCAG minimum for icons. */
fun legible(c: Color, bg: Color, ink: Color): Color {
    val b = bg.luminance()
    fun ok(x: Color) = x.luminance().let { (maxOf(it, b) + 0.05f) / (minOf(it, b) + 0.05f) } >= 3f
    return (0..10).map { lerp(c, ink, it / 10f) }.firstOrNull(::ok) ?: ink
}

@Composable
fun EntityTile(t: Tile, live: Boolean, onSheet: () -> Unit, onConfirm: () -> Unit) {
    val e = Ha.ents[t.id] ?: return
    val d = domain(t.id)
    val s = Ha.pending[t.id]?.s ?: e.s
    val off = unavailable(d, s)
    val on = !off && active(d, s)
    val accent = when {
        d == "light" -> lightColor(e.a)
        s == "triggered" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    val tap = tapAction(d, s, e.a.optInt("supported_features"))
    var menu by remember { mutableStateOf(false) }
    val flash = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val bg = if (on) accent.copy(alpha = 0.22f).compositeOver(base) else base
    Box {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(bg)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f * flash.value))
                .alpha(if (off) 0.45f else 1f)
                .combinedClickable(enabled = live && !off && (d == "lock" || tap != null || d in SHEETS), onLongClick = if (d in SHEETS) onSheet else null) {
                    when {
                        d == "lock" -> lockTap(s)?.let { (svc, ask) -> if (ask) onConfirm() else Ha.call("lock", svc, t.id, flip = optimistic(d, s)) }
                        tap == SHEET -> onSheet()
                        tap == MENU -> menu = true
                        tap != null -> Ha.call(d, tap, t.id, flip = optimistic(d, s))
                    }
                    if (d in ACTION_DOMAINS) scope.launch { flash.snapTo(1f); flash.animateTo(0f, tween(700)) }
                }
                .padding(14.dp),
        ) {
            Icon(icon(d, s, e.a), null, tint = if (on) legible(accent, bg, MaterialTheme.colorScheme.onSurface) else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Text(t.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stateText(d, s, e.a, t.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        if (tap == MENU) DropdownMenu(menu, { menu = false }) {
            for (o in e.a.strings("options")) DropdownMenuItem({ Text(o) }, { menu = false; Ha.call(d, "select_option", t.id, JSONObject().put("option", o), flip = o) })
        }
    }
}

fun icon(d: String, s: String, a: JSONObject) = when (d) {
    "light" -> Ic.Bulb
    "fan" -> Ic.Fan
    "cover" -> Ic.Window
    "lock" -> if (s == "locked" || s == "locking") Ic.Lock else Ic.LockOpen
    "button", "input_button" -> Ic.Button
    "scene" -> Ic.Scene
    "script" -> Ic.Script
    "climate", "water_heater" -> Ic.Thermo
    "valve", "humidifier" -> Ic.Drop
    "media_player" -> Ic.Music
    "vacuum" -> Ic.Vacuum
    "lawn_mower" -> Ic.Grass
    "alarm_control_panel" -> Ic.Shield
    "siren" -> Ic.Bell
    "camera" -> Ic.Camera
    "number", "input_number" -> Ic.Tune
    "select", "input_select" -> Ic.List
    "weather" -> Ic.Cloud
    "sensor", "binary_sensor" -> when (a.str("device_class")) {
        "temperature" -> Ic.Thermo
        "humidity", "moisture" -> Ic.Drop
        "door", "window", "opening", "garage_door" -> Ic.Window
        "lock" -> if (s == "on") Ic.LockOpen else Ic.Lock
        else -> if (d == "sensor") Ic.Chart else Ic.Button
    }
    else -> Ic.Power
}

/** The detail sheet ([SHEETS]): a header (name, state, on/off switch where there is one) and rows built from a few control kinds. */
@Composable
fun Detail(t: Tile) {
    val e = Ha.ents[t.id] ?: return
    val d = domain(t.id)
    val s = Ha.pending[t.id]?.s ?: e.s
    val a = e.a
    val f = a.optInt("supported_features")
    fun has(bit: Int) = f and bit != 0
    fun call(svc: String, data: JSONObject = JSONObject(), flip: String? = null) = Ha.call(d, svc, t.id, data, flip)
    val text = stateText(d, s, a, t.dp)
    val onOff = d in setOf("light", "fan", "siren", "humidifier")
    val power = when (d) {
        "water_heater" -> if (has(8)) s != "off" else null
        "media_player" -> if (has(128) || has(256)) s != "off" else null
        else -> if (onOff) s == "on" else null
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.name, style = MaterialTheme.typography.titleLarge)
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val extra = when (d) {
                    "climate" -> listOfNotNull(a.str("hvac_action")?.let(::label))
                    "media_player" -> listOfNotNull(a.str("media_title")?.takeIf { it != text }, a.str("media_artist"))
                    else -> emptyList()
                }
                for (x in extra) Text(x, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            power?.let { p -> Switch(p, { call(if (it) "turn_on" else "turn_off", flip = if (onOff) (if (it) "on" else "off") else null) }) }
        }
        when (d) {
            "light" -> {
                val modes = e.a.strings("supported_color_modes")
                if (modes.any { it != "onoff" }) Ctl("Brightness", ((e.a.num("brightness") ?: 0.0) * 100 / 255).toFloat(), 1f..100f) {
                    Ha.call("light", "turn_on", t.id, JSONObject().put("brightness_pct", Math.round(it)))
                }
                if ("color_temp" in modes) {
                    val lo = e.a.num("min_color_temp_kelvin")?.toFloat() ?: 2000f
                    val hi = e.a.num("max_color_temp_kelvin")?.toFloat() ?: 6500f
                    Ctl("Warmth", e.a.num("color_temp_kelvin")?.toFloat() ?: hi, lo..hi, Warm) {
                        Ha.call("light", "turn_on", t.id, JSONObject().put("color_temp_kelvin", Math.round(it)))
                    }
                }
                if ("color_temp" in modes || modes.any { it in HS_MODES }) Palette(e.a) { Ha.call("light", "turn_on", t.id, it) }
                if (modes.any { it in HS_MODES }) {
                    val hs = e.a.optJSONArray("hs_color")
                    Text("Color", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
                    Wheel(hs?.optDouble(0)?.toFloat()?.takeUnless { it.isNaN() } ?: 0f, hs?.optDouble(1)?.toFloat()?.takeUnless { it.isNaN() } ?: 0f) { h, sat ->
                        Ha.call("light", "turn_on", t.id, JSONObject().put("hs_color", JSONArray().put(Math.round(h)).put(Math.round(sat))))
                    }
                }
            }
            "fan" -> if (f and 1 != 0) Ctl("Speed", e.a.num("percentage")?.toFloat() ?: 0f, 0f..100f) {
                Ha.call("fan", "set_percentage", t.id, JSONObject().put("percentage", Math.round(it)))
            }
            "cover" -> {
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((label, svc) in listOf("Open" to "open_cover", "Stop" to "stop_cover", "Close" to "close_cover"))
                        FilledTonalButton({ Ha.call("cover", svc, t.id) }, Modifier.weight(1f)) { Text(label) }
                }
                if (f and 4 != 0) Ctl("Position", e.a.num("current_position")?.toFloat() ?: 0f, 0f..100f) {
                    Ha.call("cover", "set_cover_position", t.id, JSONObject().put("position", Math.round(it)))
                }
            }
            "valve" -> {
                Buttons(listOf("Open" to "open_valve", "Stop" to "stop_valve", "Close" to "close_valve").filterIndexed { i, _ -> has(intArrayOf(1, 8, 2)[i]) }) { call(it) }
                if (has(4)) Ctl("Position", a.num("current_position")?.toFloat() ?: 0f, 0f..100f) { call("set_valve_position", JSONObject().put("position", Math.round(it))) }
            }
            "climate" -> {
                val unit = a.str("temperature_unit")
                val step = a.num("target_temp_step") ?: if (unit == "°F") 1.0 else 0.5
                @Composable fun temp(label: String, k: String, send: (Double) -> Unit) = Stepper(label, a.num(k), a.num("min_temp"), a.num("max_temp"), step, unit, send)
                if (has(1) && s != "heat_cool") temp("Target", "temperature") { call("set_temperature", JSONObject().put("temperature", it)) }
                if (has(2) && s == "heat_cool") {
                    // both ends go in every call: remember what each stepper last sent until the server moves
                    val sent = remember { mutableMapOf<String, Double>() }
                    val lo = a.num("target_temp_low"); val hi = a.num("target_temp_high")
                    LaunchedEffect(lo, hi) { sent.clear() }
                    fun range(k: String, v: Double) {
                        sent[k] = v
                        call("set_temperature", JSONObject().put("target_temp_low", sent["target_temp_low"] ?: lo).put("target_temp_high", sent["target_temp_high"] ?: hi))
                    }
                    temp("Low", "target_temp_low") { range("target_temp_low", it) }
                    temp("High", "target_temp_high") { range("target_temp_high", it) }
                }
                Picker("Mode", s, a.strings("hvac_modes"), ::label) { call("set_hvac_mode", JSONObject().put("hvac_mode", it), flip = it) }
                if (has(16)) Picker("Preset", a.str("preset_mode"), a.strings("preset_modes")) { call("set_preset_mode", JSONObject().put("preset_mode", it)) }
                if (has(8)) Picker("Fan", a.str("fan_mode"), a.strings("fan_modes")) { call("set_fan_mode", JSONObject().put("fan_mode", it)) }
            }
            "water_heater" -> {
                val unit = a.str("temperature_unit")
                if (has(1)) Stepper("Target", a.num("temperature"), a.num("min_temp"), a.num("max_temp"), a.num("target_temp_step") ?: if (unit == "°F") 1.0 else 0.5, unit) {
                    call("set_temperature", JSONObject().put("temperature", it))
                }
                if (has(2)) Picker("Operation", a.str("operation_mode"), a.strings("operation_list"), ::label) { call("set_operation_mode", JSONObject().put("operation_mode", it)) }
                if (has(4)) SwitchRow("Away", a.str("away_mode") == "on") { call("set_away_mode", JSONObject().put("away_mode", it)) }
            }
            "humidifier" -> {
                val lo = a.num("min_humidity") ?: 0.0; val hi = a.num("max_humidity") ?: 100.0
                Ctl("Target humidity", (a.num("humidity") ?: lo).toFloat(), lo.toFloat()..hi.toFloat()) {
                    call("set_humidity", JSONObject().put("humidity", snap(it.toDouble(), a.num("target_humidity_step") ?: 1.0, lo)))
                }
                if (has(1)) Picker("Mode", a.str("mode"), a.strings("available_modes")) { call("set_mode", JSONObject().put("mode", it)) }
            }
            "media_player" -> {
                Buttons(listOfNotNull(("Previous" to "media_previous_track").takeIf { has(16) },
                    ((if (s == "playing") "Pause" else "Play") to "media_play_pause").takeIf { has(1) || has(16384) },
                    ("Next" to "media_next_track").takeIf { has(32) })) { call(it) }
                if (has(4)) Ctl("Volume", ((a.num("volume_level") ?: 0.0) * 100).toFloat(), 0f..100f) { call("volume_set", JSONObject().put("volume_level", Math.round(it) / 100.0)) }
                if (has(8)) SwitchRow("Mute", a.optBoolean("is_volume_muted")) { call("volume_mute", JSONObject().put("is_volume_muted", it)) }
                if (has(2048)) Picker("Source", a.str("source"), a.strings("source_list")) { call("select_source", JSONObject().put("source", it)) }
            }
            "vacuum" -> {
                Buttons(listOf("Start" to "start", "Pause" to "pause", "Return home" to "return_to_base", "Locate" to "locate").filterIndexed { i, _ -> has(intArrayOf(8192, 4, 16, 512)[i]) }) { call(it) }
                if (has(32)) Picker("Fan speed", a.str("fan_speed"), a.strings("fan_speed_list")) { call("set_fan_speed", JSONObject().put("fan_speed", it)) }
            }
            "lawn_mower" -> Buttons(listOf("Start" to "start_mowing", "Pause" to "pause", "Dock" to "dock").filterIndexed { i, _ -> has(intArrayOf(1, 2, 4)[i]) }) { call(it) }
            "alarm_control_panel" -> Alarm(t.name, s, a, f, ::call)
            "number", "input_number" -> {
                val lo = a.num("min") ?: 0.0; val hi = a.num("max") ?: 100.0
                Ctl("Value", (s.toDoubleOrNull() ?: lo).toFloat(), lo.toFloat()..hi.toFloat()) { call("set_value", JSONObject().put("value", snap(it.toDouble(), a.num("step") ?: 1.0, lo))) }
            }
        }
    }
}

/** Code field (never stored) + arm/disarm buttons. Disarm needs the code when there is a code format, else a confirm. */
@Composable
fun Alarm(name: String, s: String, a: JSONObject, f: Int, call: (String, JSONObject, String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf(false) }
    val format = a.str("code_format")
    fun data() = JSONObject().apply { if (code.isNotEmpty()) put("code", code) }
    if (format != null) OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth().padding(top = 16.dp), label = { Text("Code") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = if (format == "number") KeyboardType.NumberPassword else KeyboardType.Password))
    val armOk = format == null || code.isNotEmpty() || !a.optBoolean("code_arm_required")
    Buttons(listOf("Arm home" to "alarm_arm_home", "Arm away" to "alarm_arm_away", "Arm night" to "alarm_arm_night", "Arm vacation" to "alarm_arm_vacation")
        .filterIndexed { i, _ -> f and intArrayOf(1, 2, 4, 32)[i] != 0 }, armOk) { call(it, data(), null); code = "" }
    if (s != "disarmed") Buttons(listOf("Disarm" to "alarm_disarm"), format == null || code.isNotEmpty()) { if (format == null) ask = true else { call(it, data(), null); code = "" } }
    if (ask) AlertDialog({ ask = false }, title = { Text("Disarm $name?") },
        confirmButton = { TextButton({ ask = false; call("alarm_disarm", JSONObject(), null) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Disarm") } },
        dismissButton = { TextButton({ ask = false }) { Text("Cancel") } })
}

/** A row of tonal buttons: label → service. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Buttons(items: List<Pair<String, String>>, enabled: Boolean = true, onClick: (String) -> Unit) {
    if (items.isEmpty()) return
    FlowRow(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, svc) in items) FilledTonalButton({ onClick(svc) }, enabled = enabled) { Text(label) }
    }
}

@Composable
fun SwitchRow(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Switch(on, set)
    }
}

/** − value +: sends 600 ms after the last press, then follows the server again. */
@Composable
fun Stepper(label: String, server: Double?, min: Double?, max: Double?, step: Double, unit: String?, send: (Double) -> Unit) {
    if (server == null || min == null || max == null || min >= max) return // SPEC: no target or bounds → no stepper
    var v by remember { mutableStateOf<Double?>(null) }
    var presses by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(send) // the low/high pair reads the other end at send time
    LaunchedEffect(server) { v = null }
    LaunchedEffect(presses) { if (presses > 0) { delay(600); pending = false; v?.let(latest) } }
    DisposableEffect(Unit) { onDispose { if (pending) v?.let(latest) } } // the sheet closed within 600 ms
    fun bump(dir: Int) {
        v = snap((v ?: server) + dir * step, step, min).coerceIn(min, max)
        pending = true; presses++
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        FilledTonalIconButton({ bump(-1) }) { Text("−", style = MaterialTheme.typography.titleLarge) }
        Text((v ?: server)?.let { fmt(it) + (unit?.let { u -> " $u" } ?: "") } ?: "—", Modifier.widthIn(min = 84.dp), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium)
        FilledTonalIconButton({ bump(1) }) { Text("+", style = MaterialTheme.typography.titleLarge) }
    }
}

/** A menu of strings that shows the current one. */
@Composable
fun Picker(label: String, current: String?, options: List<String>, show: (String) -> String = { it }, pick: (String) -> Unit) {
    if (options.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton({ open = true }) { Text(current?.let(show) ?: "—") }
            DropdownMenu(open, { open = false }) { for (o in options) DropdownMenuItem({ Text(show(o)) }, { open = false; pick(o) }) }
        }
    }
}

/** A slider that sends on release and at most every 300 ms while dragging, then follows the server again. */
@Composable
fun Ctl(label: String, server: Float, range: ClosedFloatingPointRange<Float>, brush: Brush? = null, send: (Float) -> Unit) {
    var v by remember { mutableStateOf<Float?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var last by remember { mutableLongStateOf(0L) }
    LaunchedEffect(server) { if (!dragging) v = null }
    Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 20.dp))
    Slider(v ?: server.coerceIn(range), {
        v = it; dragging = true
        val now = SystemClock.uptimeMillis()
        if (now - last >= 300) { last = now; send(it) }
    }, valueRange = range, onValueChangeFinished = { dragging = false; v?.let(send) },
        track = { if (brush == null) SliderDefaults.Track(it) else Box(Modifier.fillMaxWidth().height(16.dp).clip(CircleShape).background(brush)) })
}

/** Warm (low kelvin) on the left, cool on the right. */
private val WarmColors = listOf(Color(0xFFFFA24A), Color(0xFFFFF3E0), Color(0xFFCFDFFF))
private val Warm = Brush.horizontalGradient(WarmColors)

/** A palette swatch's color: hue/saturation at full value, or a white placed on the warmth gradient (2000 K … 6500 K). */
private fun swatch(d: JSONObject): Color = d.optJSONArray("hs_color")?.let { Color.hsv(it.getInt(0).mod(360).toFloat(), it.getInt(1).coerceIn(0, 100) / 100f, 1f) }
    ?: ((d.getInt("color_temp_kelvin") - 2000) / 4500f).coerceIn(0f, 1f).let { if (it < .5f) lerp(WarmColors[0], WarmColors[1], it * 2) else lerp(WarmColors[1], WarmColors[2], it * 2 - 1) }

private fun swatchName(p: String) = when {
    p == "cold" -> "Coolest white"
    p == "warm" -> "Warmest white"
    p.endsWith("K") -> "White ${p.dropLast(1)} K"
    else -> p.split(',').let { "Hue ${it[0]}°, saturation ${it.getOrElse(1) { "" }}%" }
}

/** Preset colors for a light (SPEC "Palette"): tap sends; Edit removes swatches, adds the light's current color, or resets. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Palette(a: JSONObject, send: (JSONObject) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val p = Ha.palette
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Palette", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        if (editing) TextButton({ Ha.savePalette(DEFAULT_PALETTE) }) { Text("Reset") }
        TextButton({ editing = !editing }) { Text(if (editing) "Done" else "Edit") }
    }
    FlowRow {
        for (entry in p) paletteData(entry, a)?.let { data ->
            val name = swatchName(entry)
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = if (editing) "Remove" else null) {
                if (editing) Ha.savePalette(p - entry) else send(data)
            }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(swatch(data)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                if (editing) Icon(Ic.Close, null, Modifier.size(20.dp), tint = Color.Black.copy(alpha = 0.6f))
            }
        }
        if (editing) {
            val cur = paletteEntry(a)
            IconButton({ cur?.let { Ha.savePalette(p + it) } }, Modifier.size(48.dp), enabled = cur != null && cur !in p) { Icon(Ic.Add, "Add the current color") }
        }
    }
}
private val Hues = Brush.sweepGradient((0..6).map { Color.hsv(it * 60f, 1f, 1f) })

/** Hue/saturation wheel: angle = hue (clockwise from red at 3 o'clock), distance from the center = saturation. Sends like [Ctl]. */
@Composable
fun Wheel(hue: Float, sat: Float, send: (Float, Float) -> Unit) {
    var v by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var last by remember { mutableLongStateOf(0L) }
    LaunchedEffect(hue, sat) { if (!dragging) v = null }
    fun pick(p: Offset, size: IntSize, now: Boolean) {
        val r = size.width / 2f
        val (dx, dy) = p - Offset(r, r)
        val hs = (Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() + 360f) % 360f to (hypot(dx, dy) / r * 100f).coerceAtMost(100f)
        v = hs
        val t = SystemClock.uptimeMillis()
        if (now || t - last >= 300) { last = t; send(hs.first, hs.second) }
    }
    val (h, s) = v ?: (hue to sat.coerceIn(0f, 100f))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(240.dp)
            .pointerInput(Unit) { detectTapGestures { pick(it, size, true) } }
            .pointerInput(Unit) {
                detectDragGestures(onDragStart = { dragging = true; pick(it, size, false) },
                    onDragEnd = { dragging = false; v?.let { send(it.first, it.second) } },
                    onDragCancel = { dragging = false }) { c, _ -> c.consume(); pick(c.position, size, false) }
            }) {
            drawCircle(Hues)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f))))
            val a = Math.toRadians(h.toDouble())
            val at = center + Offset(cos(a).toFloat(), sin(a).toFloat()) * (size.minDimension / 2 * s / 100f)
            drawCircle(Color.hsv(h, s / 100f, 1f), 14.dp.toPx(), at)
            drawCircle(Color.White, 14.dp.toPx(), at, style = Stroke(3.dp.toPx()))
            drawCircle(Color.Black.copy(alpha = 0.25f), 15.5.dp.toPx(), at, style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
fun Settings(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
    Scaffold(contentWindowInsets = Bars, topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onBack) { Icon(Ic.Back, "Back") } }, windowInsets = Bars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)) }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).readable()) { // a short split screen can cut it
            for ((k, v) in listOf("Server" to Ha.base.orEmpty(), "Signed in as" to Ha.user, "Version" to version.orEmpty()))
                ListItem(headlineContent = { Text(v) }, overlineContent = { Text(k) })
            Box(Modifier.padding(horizontal = 16.dp)) {
                Picker("Start tab", Ha.startTab, listOf("home", "favorites", "cameras"), { it.replaceFirstChar { c -> c.uppercase() } }) { Ha.saveStartTab(it) }
            }
            val uri = LocalUriHandler.current
            TextButton({ sendFeedback(ctx) }, Modifier.padding(horizontal = 8.dp)) { Text("Send feedback…") }
            TextButton({ uri.openUri("https://homestill.app/privacy/") }, Modifier.padding(horizontal = 8.dp)) { Text("Privacy policy") }
            TextButton({ Ha.signOut() }, Modifier.padding(horizontal = 8.dp), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Sign out") }
        }
    }
}

/** "Edit home": every room and tile from [arrange], hidden ones dimmed; every change is saved at once (no Cancel). */
@Composable
fun EditHome(onBack: () -> Unit) {
    var dragging by remember { mutableStateOf<String?>(null) } // entity id
    var draft by remember { mutableStateOf<JSONObject?>(null) } // while dragging: the layout with the drag so far; saved on drop
    var dragTop by remember { mutableFloatStateOf(0f) } // the dragged row's top in the viewport, following the finger
    var grabTop by remember { mutableFloatStateOf(0f) } // dragTop at the grab: auto-scroll only toward where the finger went
    var more by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<String?>(null) } // the menu action waiting for its confirm: hide, show, reset, import
    var imported by remember { mutableStateOf<JSONObject?>(null) }
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val l = runCatching { context.contentResolver.openInputStream(uri)!!.use { it.reader().readText() } }.getOrNull()?.let(::importLayout)
        if (l == null) Toast.makeText(context, "Not a Homestill layout", Toast.LENGTH_SHORT).show() else { imported = l; ask = "import" }
    }
    val rooms = arrange(Ha.sections, if (dragging != null) draft else Ha.layout)
    val list = rememberLazyListState()
    val edge = with(LocalDensity.current) { 56.dp.toPx() }

    fun rowOf(id: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "t:$id" }

    /** Saves a reorder; the view stays where it is (the list would otherwise follow its first row, e.g. above a room moved to the top). */
    fun save(l: JSONObject?) {
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        Ha.saveLayout(l)
    }

    /** Moves the dragged row by [dy]; when its middle passes a neighbor's middle, the draft moves it there. */
    fun dragBy(dy: Float) {
        val id = dragging ?: return
        dragTop += dy
        val me = rowOf(id) ?: return
        val mid = dragTop + me.size / 2
        val target = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key != me.key && mid >= it.offset && mid < it.offset + it.size } ?: return
        val down = target.index > me.index
        if (down != mid > target.offset + target.size / 2) return // past the middle only, so a tall header doesn't bounce it back
        val rs = arrange(Ha.sections, draft)
        val key = target.key as String
        val (room, index) = if (key.startsWith("h:")) {
            val i = rs.indexOfFirst { "h:" + it.key == key }.takeIf { it >= 0 } ?: return
            if (down) rs[i].key to 0 else if (i > 0) rs[i - 1].key to Int.MAX_VALUE else return // nothing above the first header
        } else {
            val other = key.removePrefix("t:")
            val r = rs.firstOrNull { r -> r.tiles.any { it.t.id == other } } ?: return
            r.key to r.tiles.map { it.t.id }.filter { it != id }.indexOf(other) + if (down) 1 else 0
        }
        // keep the scroll position put when the first visible row is involved (it is the list's anchor)
        if (list.firstVisibleItemIndex in setOf(me.index, target.index)) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        draft = moveTile(draft, Ha.sections, id, room, index)
    }

    fun drop() {
        val id = dragging ?: return
        val d = draft
        dragging = null; draft = null
        if (d === Ha.layout) return // never moved
        val r = arrange(Ha.sections, d).firstOrNull { r -> r.tiles.any { it.t.id == id } } ?: return
        Ha.saveLayout(moveTile(Ha.layout, Ha.sections, id, r.key, r.tiles.indexOfFirst { it.t.id == id }))
    }

    // auto-scroll while the dragged row is near the top or bottom edge
    LaunchedEffect(dragging) {
        while (dragging != null) {
            withFrameNanos { }
            val me = dragging?.let(::rowOf) ?: continue
            val info = list.layoutInfo
            val v = when {
                dragTop < grabTop && dragTop < info.viewportStartOffset + edge -> (dragTop - info.viewportStartOffset - edge) / 6
                dragTop > grabTop && dragTop + me.size > info.viewportEndOffset - edge -> (dragTop + me.size - info.viewportEndOffset + edge) / 6
                else -> 0f
            }
            if (v != 0f && list.scrollBy(v) != 0f) dragBy(0f)
        }
    }

    Scaffold(contentWindowInsets = Bars, topBar = {
        TopAppBar(title = { Text("Edit home") }, navigationIcon = { IconButton(onBack) { Icon(Ic.Back, "Done") } }, windowInsets = Bars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top), actions = {
            Box {
                IconButton({ more = true }) { Icon(Ic.More, "More options") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem({ Text("Hide all devices") }, { more = false; ask = "hide" })
                    DropdownMenuItem({ Text("Show all devices") }, { more = false; ask = "show" })
                    DropdownMenuItem({ Text("Export layout") }, { more = false; shareLayout(context) })
                    DropdownMenuItem({ Text("Import layout") }, { more = false; pick.launch(arrayOf("*/*")) }) // providers label .json differently
                    DropdownMenuItem({ Text("Reset Home layout") }, { more = false; ask = "reset" })
                }
            }
        })
    }) { pad ->
        ReadableList(pad, list) {
            for ((ri, r) in rooms.withIndex()) {
                item(key = "h:" + r.key) {
                    Row(Modifier.animateItem().fillMaxWidth().padding(start = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).alpha(if (r.hidden) 0.45f else 1f)) {
                            Text(r.title, style = MaterialTheme.typography.titleMedium)
                            if (r.hidden) Text("Hidden", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ Ha.saveLayout(toggle(Ha.layout, "hiddenRooms", r.key)) }) {
                            Icon(if (r.hidden) Ic.EyeOff else Ic.Eye, if (r.hidden) "Show ${r.title}" else "Hide ${r.title}")
                        }
                        IconButton({ save(moveRoom(Ha.layout, Ha.sections, r.key, ri - 1)) }, enabled = ri > 0) { Icon(Ic.ArrowUp, "Move ${r.title} up") }
                        IconButton({ save(moveRoom(Ha.layout, Ha.sections, r.key, ri + 1)) }, enabled = ri < rooms.size - 1) { Icon(Ic.ArrowDown, "Move ${r.title} down") }
                    }
                }
                itemsIndexed(r.tiles, key = { _, s -> "t:" + s.t.id }) { i, s ->
                    val id = s.t.id
                    val drag = dragging == id
                    var menu by remember { mutableIntStateOf(0) } // 1 = actions, 2 = rooms
                    fun move(room: String, index: Int) { menu = 0; save(moveTile(Ha.layout, Ha.sections, id, room, index)) }
                    Box(if (drag) Modifier.zIndex(1f).graphicsLayer { translationY = dragTop - (rowOf(id)?.offset ?: 0) } else Modifier.animateItem()) {
                        Row(Modifier.fillMaxWidth().background(if (drag) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                            .clickable(enabled = dragging == null) { menu = 1 }.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            val e = Ha.ents[id]
                            Row(Modifier.weight(1f).alpha(if (s.hidden) 0.45f else 1f), verticalAlignment = Alignment.CenterVertically) {
                                Icon(icon(domain(id), e?.s.orEmpty(), e?.a ?: JSONObject()), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.padding(start = 16.dp)) {
                                    Text(s.t.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (s.hidden) Text("Hidden", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            val fav = id in Ha.layout?.strings("favorites").orEmpty()
                            IconButton({ Ha.saveLayout(toggle(Ha.layout, "favorites", id)) }) {
                                Icon(if (fav) Ic.Star else Ic.StarBorder, if (fav) "Remove ${s.t.name} from favorites" else "Add ${s.t.name} to favorites",
                                    tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton({ Ha.saveLayout(toggle(Ha.layout, "hidden", id)) }) {
                                Icon(if (s.hidden) Ic.EyeOff else Ic.Eye, if (s.hidden) "Show ${s.t.name}" else "Hide ${s.t.name}")
                            }
                            Icon(Ic.DragHandle, "Drag ${s.t.name}", Modifier.size(48.dp).pointerInput(id) {
                                detectDragGestures(
                                    onDragStart = { _ -> rowOf(id)?.let { row -> dragTop = row.offset.toFloat(); grabTop = dragTop; draft = Ha.layout; dragging = id } },
                                    onDragEnd = ::drop, onDragCancel = ::drop,
                                    onDrag = { c, d -> c.consume(); dragBy(d.y) })
                            }.padding(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DropdownMenu(menu != 0, { menu = 0 }) {
                            if (menu == 1) {
                                DropdownMenuItem({ Text("Move up") }, { move(r.key, i - 1) }, enabled = i > 0)
                                DropdownMenuItem({ Text("Move down") }, { move(r.key, i + 1) }, enabled = i < r.tiles.size - 1)
                                DropdownMenuItem({ Text("Move to room…") }, { menu = 2 })
                            } else for (to in rooms) DropdownMenuItem({ Text(to.title) }, { move(to.key, Int.MAX_VALUE) }, enabled = to.key != r.key)
                        }
                    }
                }
            }
        }
    }
    ask?.let { a ->
        val (title, text, button) = when (a) {
            "hide" -> Triple("Hide all devices?", "Turn a device's eye back on to show it on Home.", "Hide all")
            "show" -> Triple("Show all devices?", "Every hidden device and room shows on Home again.", "Show all")
            "import" -> Triple("Replace Home layout?", "Your Home layout, favorites and camera order are replaced by the file's.", "Replace")
            else -> Triple("Reset?", "Home goes back to how Home Assistant arranges it.", "Reset")
        }
        AlertDialog({ ask = null }, title = { Text(title) }, text = { Text(text) },
            confirmButton = {
                TextButton({
                    ask = null
                    save(when (a) { "hide" -> hideAll(Ha.layout, Ha.sections); "show" -> showAll(Ha.layout); "import" -> imported; else -> resetLayout(Ha.layout) })
                }) { Text(button) }
            },
            dismissButton = { TextButton({ ask = null }) { Text("Cancel") } })
    }
}

/** "Export layout": the share sheet with homestill-layout.json (served from the cache by the FileProvider). */
fun shareLayout(context: Context) {
    val f = File(context.cacheDir, "shared").apply { mkdirs() }.resolve("homestill-layout.json")
    f.writeText(exportLayout(Ha.layout))
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(f.name, uri) }
    context.startActivity(Intent.createChooser(send, "Export layout"))
}

/** "Edit favorites": a row per favorite to reorder or unstar. */
@Composable
fun EditFavorites(onBack: () -> Unit) = EditList("Edit favorites", favorites(Ha.sections, Ha.layout), "No favorites yet", onBack,
    { id, i -> moveFavorite(Ha.layout, Ha.sections, id, i) }) { t, save ->
    IconButton({ save(toggle(Ha.layout, "favorites", t.id)) }) {
        Icon(Ic.Star, "Remove ${t.name} from favorites", tint = MaterialTheme.colorScheme.primary)
    }
}

/** "Edit cameras": a row per camera to reorder. */
@Composable
fun EditCameras(onBack: () -> Unit) = EditList("Edit cameras", orderCameras(Ha.cams, Ha.layout), "", onBack, { id, i -> moveCamera(Ha.layout, Ha.cams, id, i) })

/** A full screen of [tiles] with move up / move down buttons, then [more]; every change is saved at once. */
@Composable
fun EditList(title: String, tiles: List<Tile>, empty: String, onBack: () -> Unit, move: (String, Int) -> JSONObject,
    more: @Composable (Tile, save: (JSONObject?) -> Unit) -> Unit = { _, _ -> }) {
    val list = rememberLazyListState()
    /** Saves a change; the view stays where it is (the list would otherwise follow its first row when that row moves down). */
    fun save(l: JSONObject?) {
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        Ha.saveLayout(l)
    }
    Scaffold(contentWindowInsets = Bars, topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onBack) { Icon(Ic.Back, "Done") } }, windowInsets = Bars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)) }) { pad ->
        if (tiles.isEmpty()) Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ReadableList(pad, list) {
            itemsIndexed(tiles, key = { _, t -> t.id }) { i, t ->
                val e = Ha.ents[t.id]
                Row(Modifier.animateItem().fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon(domain(t.id), e?.s.orEmpty(), e?.a ?: JSONObject()), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(t.name, Modifier.weight(1f).padding(start = 16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton({ save(move(t.id, i - 1)) }, enabled = i > 0) { Icon(Ic.ArrowUp, "Move ${t.name} up") }
                    IconButton({ save(move(t.id, i + 1)) }, enabled = i < tiles.size - 1) { Icon(Ic.ArrowDown, "Move ${t.name} down") }
                    more(t, ::save)
                }
            }
        }
    }
}

private fun vec(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black)).build()

/** The few Material glyphs we use, as path data, so the extended icon library stays out of the APK. */
object Ic {
    val Home by lazy { vec("home", "M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z") }
    val Camera by lazy { vec("camera", "M17 10.5V7c0-.55-.45-1-1-1H4c-.55 0-1 .45-1 1v10c0 .55.45 1 1 1h12c.55 0 1-.45 1-1v-3.5l4 4v-11l-4 4z") }
    val Settings by lazy { vec("settings", "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z") }
    val Feedback by lazy { vec("feedback", "M20 2H4c-1.1 0-1.99.9-1.99 2L2 22l4-4h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-7 12h-2v-2h2v2zm0-4h-2V6h2v4z") }
    val Back by lazy { vec("back", "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z") }
    val Add by lazy { vec("add", "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z") }
    val Close by lazy { vec("close", "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z") }
    val Bulb by lazy { vec("bulb", "M9 21c0 .55.45 1 1 1h4c.55 0 1-.45 1-1v-1H9v1zm3-19C8.14 2 5 5.14 5 9c0 2.38 1.19 4.47 3 5.74V17c0 .55.45 1 1 1h6c.55 0 1-.45 1-1v-2.26c1.81-1.27 3-3.36 3-5.74 0-3.86-3.14-7-7-7z") }
    val Power by lazy { vec("power", "M13 3h-2v10h2V3zm4.83 2.17l-1.42 1.42C17.99 7.86 19 9.81 19 12c0 3.87-3.13 7-7 7s-7-3.13-7-7c0-2.19 1.01-4.14 2.58-5.42L6.17 5.17C4.23 6.82 3 9.26 3 12c0 4.97 4.03 9 9 9s9-4.03 9-9c0-2.74-1.23-5.18-3.17-6.83z") }
    val Fan by lazy { vec("fan", "M14.5 17c0 1.65-1.35 3-3 3s-3-1.35-3-3h2c0 .55.45 1 1 1s1-.45 1-1-.45-1-1-1H2v-2h9.5c1.65 0 3 1.35 3 3zM19 6.5C19 4.57 17.43 3 15.5 3S12 4.57 12 6.5h2c0-.83.67-1.5 1.5-1.5s1.5.67 1.5 1.5S16.33 8 15.5 8H2v2h13.5c1.93 0 3.5-1.57 3.5-3.5zm-.5 4.5H2v2h16.5c.83 0 1.5.67 1.5 1.5s-.67 1.5-1.5 1.5v2c1.93 0 3.5-1.57 3.5-3.5S20.43 11 18.5 11z") }
    val Window by lazy { vec("window", "M4 3h16v18H4zM6 5v6h5V5zm7 0v6h5V5zM6 13v6h5v-6zm7 0v6h5v-6z") }
    val Lock by lazy { vec("lock", "M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z") }
    val LockOpen by lazy { vec("lockopen", "M12 17c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6-9h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6h1.9c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm0 12H6V10h12v10z") }
    val Button by lazy { vec("button", "M12 7c-2.76 0-5 2.24-5 5s2.24 5 5 5 5-2.24 5-5-2.24-5-5-5zm0-5C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8z") }
    val Scene by lazy { vec("scene", "M19 9l1.25-2.75L23 5l-2.75-1.25L19 1l-1.25 2.75L15 5l2.75 1.25L19 9zm-7.5.5L9 4 6.5 9.5 1 12l5.5 2.5L9 20l2.5-5.5L17 12l-5.5-2.5zM19 15l-1.25 2.75L15 19l2.75 1.25L19 23l1.25-2.75L23 19l-2.75-1.25L19 15z") }
    val Thermo by lazy { vec("thermo", "M15 13V5c0-1.66-1.34-3-3-3S9 3.34 9 5v8c-1.21.91-2 2.37-2 4 0 2.76 2.24 5 5 5s5-2.24 5-5c0-1.63-.79-3.09-2-4z") }
    val Drop by lazy { vec("drop", "M12 2c-5.33 4.55-8 8.48-8 11.8 0 4.98 3.8 8.2 8 8.2s8-3.22 8-8.2c0-3.32-2.67-7.25-8-11.8z") }
    val Music by lazy { vec("music", "M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z") }
    val Shield by lazy { vec("shield", "M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4z") }
    val Bell by lazy { vec("bell", "M12 22c1.1 0 2-.9 2-2h-4c0 1.1.89 2 2 2zm6-6v-5c0-3.07-1.64-5.64-4.5-6.32V4c0-.83-.67-1.5-1.5-1.5s-1.5.67-1.5 1.5v.68C7.63 5.36 6 7.92 6 11v5l-2 2v1h16v-1l-2-2z") }
    val Tune by lazy { vec("tune", "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z") }
    val List by lazy { vec("list", "M3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm4 4h14v-2H7v2zm0 4h14v-2H7v2zM7 7v2h14V7H7z") }
    val Cloud by lazy { vec("cloud", "M19.35 10.04C18.67 6.59 15.64 4 12 4 9.11 4 6.6 5.64 5.35 8.04 2.34 8.36 0 10.91 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96z") }
    val Chart by lazy { vec("chart", "M3.5 18.49l6-6.01 4 4L22 6.92l-1.41-1.41-7.09 7.97-4-4L2 16.99z") }
    // robot vacuum seen from above: a ring with a bumper dot
    val Vacuum by lazy { vec("vacuum", "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8zM10 8a2 2 0 1 0 4 0 2 2 0 1 0-4 0z") }
    val Grass by lazy { vec("grass", "M2 20h20v-2H2zm2-3l2.5-8L9 17zm6 0l2-11 2 11zm5 0l2.5-8L20 17z") }
    val Search by lazy { vec("search", "M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z") }
    val Star by lazy { vec("star", "M12 17.27L18.18 21l-1.64-7.03L22 9.24l-7.19-.61L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21z") }
    val StarBorder by lazy { vec("starborder", "M22 9.24l-7.19-.62L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21 12 17.27 18.18 21l-1.63-7.03L22 9.24zM12 15.4l-3.76 2.27 1-4.28-3.32-2.88 4.38-.38L12 6.1l1.71 4.04 4.38.38-3.32 2.88 1 4.28L12 15.4z") }
    val Up by lazy { vec("up", "M7.41 15.41L12 10.83l4.59 4.58L18 14l-6-6-6 6z") }
    val Edit by lazy { vec("edit", "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41l-2.34-2.34c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z") }
    val Eye by lazy { vec("eye", "M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5c-1.73-4.39-6-7.5-11-7.5zM12 17c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5zm0-8c-1.66 0-3 1.34-3 3s1.34 3 3 3 3-1.34 3-3-1.34-3-3-3z") }
    val EyeOff by lazy { vec("eyeoff", "M12 7c2.76 0 5 2.24 5 5 0 .65-.13 1.26-.36 1.83l2.92 2.92c1.51-1.26 2.7-2.89 3.43-4.75-1.73-4.39-6-7.5-11-7.5-1.4 0-2.74.25-3.98.7l2.16 2.16C10.74 7.13 11.35 7 12 7zM2 4.27l2.28 2.28.46.46C3.08 8.3 1.78 10.02 1 12c1.73 4.39 6 7.5 11 7.5 1.55 0 3.03-.3 4.38-.84l.42.42L19.73 22 21 20.73 3.27 3 2 4.27zM7.53 9.8l1.55 1.55c-.05.21-.08.43-.08.65 0 1.66 1.34 3 3 3 .22 0 .44-.03.65-.08l1.55 1.55c-.67.33-1.41.53-2.2.53-2.76 0-5-2.24-5-5 0-.79.2-1.53.53-2.2zm4.31-.78l3.15 3.15.02-.16c0-1.66-1.34-3-3-3l-.17.01z") }
    val DragHandle by lazy { vec("drag", "M20 9H4v2h16V9zM4 15h16v-2H4v2z") }
    val ArrowUp by lazy { vec("arrowup", "M4 12l1.41 1.41L11 7.83V20h2V7.83l5.58 5.59L20 12l-8-8-8 8z") }
    val ArrowDown by lazy { vec("arrowdown", "M20 12l-1.41-1.41L13 16.17V4h-2v12.17l-5.58-5.59L4 12l8 8 8-8z") }
    val More by lazy { vec("more", "M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z") }
    val Script by lazy { vec("script","M10 16.5l6-4.5-6-4.5v9zM12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8z") }
}
