/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.zIndex
import androidx.compose.animation.*
import androidx.compose.animation.SharedTransitionScope.OverlayClip
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

sealed interface Route {
    object Favs : Route
    object Lists : Route
    object Audio : Route
    object Timer : Route
    object Share : Route
    object Bookmarks : Route
    object Stats : Route
    object Hidden : Route
    object Appearance : Route
    object Personalize : Route
    object Logs : Route
    object Advanced : Route
    object Lab : Route
    object Cloud : Route
    data class SettingsSection(val id: String) : Route
    data class Detail(val kind: String, val key: String, val title: String) : Route
}

data class NavState(val tab: Int, val route: Route?, val depth: Int)

private fun navSpec(a: NavState, b: NavState): ContentTransform {
    if (!AppSettings.motion) return EnterTransition.None togetherWith ExitTransition.None
    val slide = slideSpec()
    return when {
        // ENTRAR a una pantalla (estilo iOS, con profundidad): la nueva entra desde el borde derecho por ENCIMA y la anterior se aparta
        // hacia la izquierda un cuarto, se aleja (95 %) y se apaga. Todo con resortes, interrumpible.
        b.depth > a.depth ->
            ((slideInHorizontally(slide) { it } + fadeIn(Motion.effects())) togetherWith
                (slideOutHorizontally(slide) { -it / 4 } + scaleOut(Motion.spatial(), 0.95f) + fadeOut(tween(140)))).apply { targetContentZIndex = 1f }
        // VOLVER: al revés. La que se va (la de encima) sale hacia la derecha y deja ver la de debajo, que vuelve a su sitio creciendo.
        b.depth < a.depth ->
            ((slideInHorizontally(slide) { -it / 4 } + scaleIn(Motion.spatial(), 0.95f) + fadeIn(Motion.effects())) togetherWith
                (slideOutHorizontally(slide) { it } + fadeOut(tween(170)))).apply { targetContentZIndex = -1f }
        // Cambiar de pestaña: se desliza en el sentido de la barra (izquierda/derecha según el orden), con un pequeño zoom y fundido.
        else -> {
            val dir = if (b.tab >= a.tab) 1 else -1
            (slideInHorizontally(slide) { dir * it / 3 } + scaleIn(Motion.spatial(), 0.94f) + fadeIn(Motion.effects())) togetherWith
                (slideOutHorizontally(slide) { -dir * it / 6 } + scaleOut(Motion.spatial(), 0.96f) + quickExit())
        }
    }
}

// ───────────────────────── Bienvenida ─────────────────────────

@Composable
fun Welcome(granted: Boolean, onStart: () -> Unit) {
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(you(Color(0xFF26262B)) { surfaceContainerHigh }, you(PlayerBg) { surface })))
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(132.dp).clip(RoundedCornerShape(38.dp)).background(Color.Black), Alignment.Center) {
                Image(painterResource(R.drawable.rmusic_logo), "Logo de RMusic", Modifier.size(132.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text("Bienvenido a RMusic", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text("Disfruta tu música local", color = Tx2, fontSize = 16.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Feature(Icons.Rounded.LibraryMusic, "Tu música", "Canciones, álbumes, artistas, géneros y carpetas reales de tu teléfono.")
            Feature(Icons.Rounded.Equalizer, "Sonido de verdad", "Ecualizador de 10 curvas, efectos, balance y visualizador.")
            Feature(Icons.Rounded.AutoAwesome, "Para ti", "Favoritos, listas, historial y recomendaciones de tu biblioteca.")
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = PlayerBg)
            ) { Text(if (granted) "Comenzar" else "Dar acceso a mi música", fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(10.dp))
            Text(
                "Android te pedirá permiso para leer los audios del teléfono. Nada se sube a internet.",
                color = Tx2, fontSize = 12.sp, textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, sub: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(26.dp)).background(CardBg).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = Color.White)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(sub, color = Tx2, fontSize = 13.sp)
        }
    }
}

// ───────────────────────── Estructura principal ─────────────────────────

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MainScreen(
    vm: PlayerVM, granted: Boolean, blocked: Boolean,
    onAsk: () -> Unit, onPermSettings: () -> Unit, onExit: () -> Unit, onAddFolder: () -> Unit
) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var libTab by rememberSaveable { mutableIntStateOf(0) }
    var folderPath by rememberSaveable { mutableStateOf<String?>(null) }
    var open by rememberSaveable { mutableStateOf(false) }
    var addTracks by remember { mutableStateOf<List<Track>?>(null) }
    var infoTrack by remember { mutableStateOf<Track?>(null) }
    val stack = remember { mutableStateListOf<Route>() }
    val route = stack.lastOrNull()
    val cur = vm.tracks.firstOrNull { it.id == vm.currentId }
    val full = route is Route.Audio || route is Route.Timer

    val actions = remember {
        Actions(
            addToList = { addTracks = it },
            info = { infoTrack = it },
            push = { stack.add(it) },
            openFolder = { p -> folderPath = p; libTab = 4; tab = 2; stack.clear() },
            openPlayer = { open = true },
            addFolder = onAddFolder,
        )
    }
    val back: () -> Unit = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    val goTab: (Int) -> Unit = { vm.clearSelect(); tab = it; stack.clear() }

    // Tras abrir el reproductor una vez, el mini reproductor vuelve solo con un fundido (sin crecer en alto): su rectángulo tiene que
    // quedarse quieto porque la hoja y la portada vuelan hacia él.
    var playerSeen by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open) playerSeen = true
        AppSettings.playerOpen = open
        // Abrir/cerrar el reproductor es una animación larga: se pide tasa alta mientras dura y se suelta después.
        Perf.setScrolling(true); kotlinx.coroutines.delay(700); Perf.setScrolling(false)
    }
    LaunchedEffect(tab, route) { Perf.setScrolling(true); kotlinx.coroutines.delay(450); Perf.setScrolling(false) }
    // Calienta la portada grande de la canción actual: al abrir el reproductor ya está lista, sin esperar.
    // También al empezar a sonar y cuando la lista termina de cargar (la canción puede estar activa desde antes de abrir la app).
    LaunchedEffect(vm.currentId, vm.isPlaying, cur?.id) { cur?.let { Covers.preload(ctx, it) } }
    LaunchedEffect(vm.playerRequest) { if (vm.playerRequest > 0) open = true }
    LaunchedEffect(vm.message) {
        vm.message?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.clearMessage() }
    }

    BackHandler(route == null && tab == 2 && libTab == 4 && folderPath != null && !open) {
        folderPath = parentPath(folderPath!!)
    }
    // Retroceso predictivo de subpantallas (Ajustes > sección, Apariencia, etc.): mientras arrastras desde el borde la pantalla de encima
    // sigue al dedo (se desliza, se encoge y se redondea) y deja ver la anterior; al soltar se retira, y si cancelas vuelve con un resorte.
    var subBack by remember { mutableFloatStateOf(0f) }
    var subBackEdgeRight by remember { mutableStateOf(false) }
    androidx.activity.compose.PredictiveBackHandler(!open && stack.isNotEmpty()) { progress ->
        try {
            progress.collect { ev -> subBack = ev.progress; subBackEdgeRight = ev.swipeEdge == androidx.activity.BackEventCompat.EDGE_RIGHT }
            back()
            subBack = 0f
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            subBack = 0f
        }
    }
    val subBackAnimated by androidx.compose.animation.core.animateFloatAsState(
        subBack, if (AppSettings.motion && subBack == 0f) Motion.spatial() else androidx.compose.animation.core.snap(), label = "retrocesoSub"
    )
    // Retroceso predictivo (Android 14+): mientras arrastras desde el borde, el reproductor se encoge y se aleja;
    // al soltar se cierra (o vuelve a su sitio si cancelas). En versiones anteriores funciona como un retroceso normal.
    var backProgress by remember { mutableFloatStateOf(0f) }
    androidx.activity.compose.PredictiveBackHandler(open) { progress ->
        try {
            progress.collect { backProgress = it.progress }
            open = false
            backProgress = 0f
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            backProgress = 0f      // gesto cancelado: vuelve a su sitio
        }
    }

    CompositionLocalProvider(LocalActions provides actions) {
        SharedTransitionLayout {
            val sts = this
            var last by remember { mutableStateOf(cur) }
            LaunchedEffect(cur) { if (cur != null) last = cur }
            // Mismas pantallas y mismas barras en los dos estilos; solo cambia cómo se colocan.
            val screens: @Composable (Modifier) -> Unit = { m ->
                    Box(m.graphicsLayer {
                        val k = subBackAnimated
                        if (k > 0f) {
                            val dir = if (subBackEdgeRight) -1f else 1f
                            translationX = dir * k * 56.dp.toPx()
                            val sc = 1f - 0.06f * k
                            scaleX = sc; scaleY = sc
                            clip = true
                            shape = androidx.compose.foundation.shape.RoundedCornerShape((28.dp * k))
                            alpha = 1f - 0.12f * k
                        }
                    }) {
                        AnimatedContent(
                            NavState(tab, route, stack.size),
                            transitionSpec = { navSpec(initialState, targetState) },
                            label = "navegación"
                        ) { n ->
                            when (val r = n.route) {
                                null -> when (n.tab) {
                                    0 -> Home(
                                        vm, granted, blocked, onAsk, onPermSettings,
                                        onLib = { libTab = it; goTab(2) }, onSearch = { goTab(1) }, onSettings = { goTab(3) }
                                    )
                                    1 -> SearchScreen(vm)
                                    2 -> LibraryScreen(vm, libTab, { libTab = it }, folderPath, { folderPath = it }, onSearch = { goTab(1) })
                                    else -> SettingsScreen(vm, onExit)
                                }
                                Route.Favs -> FavoritesScreen(vm, back)
                                Route.Lists -> PlaylistsScreen(vm, back)
                                Route.Audio -> AudioScreen(back)
                                Route.Timer -> TimerScreen(back)
                                Route.Share -> ShareScreen(back, vm)
                                Route.Bookmarks -> BookmarksScreen(vm, back)
                                Route.Stats -> StatsScreen(vm, back)
                                Route.Hidden -> HiddenScreen(vm, back)
                                Route.Appearance -> AppearanceScreen(back)
                                Route.Personalize -> PersonalizeScreen(back) { stack.add(Route.Appearance) }
                                Route.Logs -> LogsScreen(back)
                                Route.Advanced -> AdvancedToolsScreen(vm, back)
                                Route.Lab -> RMusicLabScreen(vm, back)
                                Route.Cloud -> CloudScreen(vm, back)
                                is Route.SettingsSection -> SettingsSectionScreen(vm, r.id, back, onExit)
                                is Route.Detail -> DetailScreen(vm, r, back)
                            }
                        }
                    }
            }
            val miniPlayerBar: @Composable () -> Unit = {
                AnimatedVisibility(
                    visible = cur != null && !open,
                    enter = if (!AppSettings.motion) EnterTransition.None
                    else if (playerSeen) fadeIn(Motion.effects())
                    else expandVertically(sizeSpec()) + fadeIn(Motion.effects()),
                    exit = ExitTransition.None
                ) {
                    last?.let { MiniPlayer(it, vm, sts, this) { open = true } }
                }
            }
            val bars: @Composable () -> Unit = {
                miniPlayerBar()
                if (vm.selecting) SelectionActions(vm) else BottomNav(tab, goTab)
            }
            var wideDockPx by remember { mutableIntStateOf(0) }
            val density = androidx.compose.ui.platform.LocalDensity.current
            val wideDockMeasured = with(density) { wideDockPx.toDp() }
            val wideDockHeight = wideDockMeasured.coerceAtLeast(
                if (full) 0.dp else if (vm.selecting) 68.dp else if (cur != null) 86.dp else 0.dp
            )
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Diseño adaptable sin materiales translúcidos ni capas de desenfoque.
                val wideLayout = maxWidth >= 600.dp
                val expandedLayout = maxWidth >= 840.dp
                if (!wideLayout) {
                    Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        screens(Modifier.weight(1f))
                        if (!full) {
                            Column(Modifier.navigationBarsPadding()) { bars() }
                        } else {
                            Spacer(Modifier.navigationBarsPadding())
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxSize().statusBarsPadding()
                                .padding(bottom = if (full) 0.dp else wideDockHeight)
                        ) {
                            if (!full) AdaptiveNavigationRail(tab, goTab, expandedLayout)
                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                                Box(Modifier.fillMaxHeight().widthIn(max = 1480.dp).fillMaxWidth()) {
                                    screens(Modifier.fillMaxSize())
                                }
                            }
                        }
                        if (!full) {
                            Column(
                                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                                    .onSizeChanged { wideDockPx = it.height }
                            ) {
                                if (vm.selecting) SelectionActions(vm) else miniPlayerBar()
                            }
                        }
                    }
                }
                // Un solo movimiento limpio: la hoja sube desde abajo con un resorte. Sin escala ni fundido global:
                // escalar toda la pantalla obligaba a volver a pintar portada, fondo y letra en cada fotograma.
                // Con las animaciones desactivadas aparece y desaparece al instante, sin restos de transición.
                // Un SOLO movimiento: la portada vuela de la miniatura a su sitio (transición compartida). La hoja ya no sube desde abajo
                // por su cuenta: dos movimientos con resortes distintos se desfasaban (la portada llegaba antes y quedaba flotando,
                // sin recorte, sobre una hoja a medias). Ahora la hoja solo aparece con un fundido corto y rápido.
                // La hoja del reproductor es OPACA desde el primer fotograma (sin fundido de entrada): con un fundido arrancaba transparente
                // y dejaba ver la pantalla de Inicio (su botón de reproducir, su portada) detrás, con la portada volando encima.
                // Entrada y salida las gobierna el progreso de la propia transición dentro de FullPlayer (la hoja es una ventana que crece
                // desde el mini reproductor y vuelve a él, sincronizada con la portada voladora), así que aquí no hay fundido propio.
                // AnimatedVisibility mantiene el contenido mientras esa transición (y la portada compartida) siga animando.
                AnimatedVisibility(open, enter = EnterTransition.None, exit = ExitTransition.None) {
                    Box(Modifier.graphicsLayer {
                        // El reproductor sigue al dedo en el gesto de retroceso: se reduce hasta un 10 % y se redondea.
                        val k = 1f - 0.10f * backProgress
                        scaleX = k; scaleY = k
                        translationY = backProgress * 24f
                        alpha = 1f - 0.25f * backProgress
                    }) {
                        FullPlayer(
                            vm, cur, onClose = { open = false }, onNav = { open = false; actions.push(it) },
                            selectedTab = tab, onTab = { selected -> goTab(selected); open = false },
                            sts = sts, avs = this@AnimatedVisibility
                        )
                    }
                }
                DuplicatesDialog(vm)
                // El borde se decide por la canción que suena (por id, aunque esté oculta por el filtro) y se mide al instante.
                HiResFrame(rememberPlayingHiRes(vm.byIdOrNull(vm.currentId))?.hiRes == true && vm.isPlaying)
                addTracks?.let { AddToListDialog(vm, it) { addTracks = null } }
                infoTrack?.let { InfoDialog(it) { infoTrack = null } }
            }
        }
    }
}

/** Navegación lateral para ventanas medianas y expandidas. Conserva exactamente las cuatro pestañas existentes. */
@Composable
fun AdaptiveNavigationRail(sel: Int, onSel: (Int) -> Unit, expanded: Boolean) {
    val items = listOf(
        "Inicio" to Icons.Rounded.Home,
        "Buscar" to Icons.Rounded.Search,
        "Biblioteca" to Icons.Rounded.LibraryMusic,
        "Ajustes" to Icons.Rounded.Settings
    )
    val ticks = remember { mutableStateListOf(0, 0, 0, 0) }
    val railWidth = if (expanded) 208.dp else 82.dp
    val railModifier = Modifier.width(railWidth).fillMaxHeight()
        .background(BgSolid)
        .padding(horizontal = if (expanded) 12.dp else 7.dp, vertical = 12.dp)

    Column(railModifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (expanded) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(painterResource(R.drawable.rmusic_logo), "RMusic", Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)))
                Spacer(Modifier.width(10.dp))
                Text("RMusic", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Fg)
            }
        } else {
            Image(painterResource(R.drawable.rmusic_logo), "RMusic", Modifier.padding(top = 4.dp, bottom = 18.dp).size(42.dp).clip(RoundedCornerShape(13.dp)))
        }
        Spacer(Modifier.height(if (expanded) 20.dp else 8.dp))
        items.forEachIndexed { index, (label, icon) ->
            val selected = sel == index
            val tint = if (selected) AccentBtn else Tx2
            val itemShape = RoundedCornerShape(if (expanded) 20.dp else 18.dp)
            val itemModifier = Modifier.fillMaxWidth().height(if (expanded) 56.dp else 66.dp)
                .clip(itemShape)
                .background(if (selected) AccentBtn.copy(alpha = 0.14f) else Color.Transparent)
                .softClick(itemShape, highlight = AccentBtn.copy(alpha = 0.12f), scale = 0.96f) {
                    ticks[index]++
                    onSel(index)
                }
            if (expanded) {
                Row(itemModifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    BottomNavAnimatedIcon(icon, label, index, ticks[index], if (selected) 1.1f else 1f, tint)
                    Spacer(Modifier.width(14.dp))
                    Text(label, color = tint, fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            } else {
                Column(itemModifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    BottomNavAnimatedIcon(icon, label, index, ticks[index], if (selected) 1.1f else 1f, tint)
                    Spacer(Modifier.height(4.dp))
                    Text(label, color = tint, fontSize = 10.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun BottomNav(sel: Int, onSel: (Int) -> Unit) {
    val items = listOf(
        "Inicio" to Icons.Rounded.Home, "Buscar" to Icons.Rounded.Search,
        "Biblioteca" to Icons.Rounded.LibraryMusic, "Ajustes" to Icons.Rounded.Settings
    )
    var shown by remember { mutableIntStateOf(sel) }
    LaunchedEffect(sel) { shown = sel }
    val accent = AccentBtn
    val pillShape = RoundedCornerShape(24.dp)
    val you = Palettes.darkScheme != null
    val pillColor = if (you) MaterialTheme.colorScheme.secondaryContainer else accent.copy(alpha = 0.24f)
    val navTicks = remember { mutableStateListOf(0, 0, 0, 0) }

    Row(
        Modifier.fillMaxWidth()
            .background((if (you) MaterialTheme.colorScheme.surfaceContainer else BgSolid).copy(alpha = if (hasBackdrop) 0.78f else 1f))
            .padding(horizontal = 6.dp, vertical = 12.dp)
    ) {
        items.forEachIndexed { i, (label, icon) ->
            val on = i == shown
            val pillA by androidx.compose.animation.core.animateFloatAsState(
                if (on) 1f else 0f,
                if (AppSettings.motion) Motion.effects() else snap(),
                label = "pastilla"
            )
            val scale by androidx.compose.animation.core.animateFloatAsState(
                if (on) 1.12f else 1f,
                if (AppSettings.motion) Motion.press() else snap(),
                label = "icono"
            )
            Column(
                Modifier.weight(1f).padding(horizontal = 4.dp)
                    .pressScale(0.92f)
                    .clip(pillShape)
                    .clickable { shown = i; navTicks[i] = navTicks[i] + 1; onSel(i) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.size(width = 64.dp, height = 34.dp).clip(CircleShape)
                        .drawBehind { drawRect(pillColor.copy(alpha = pillColor.alpha * pillA)) },
                    contentAlignment = Alignment.Center
                ) {
                BottomNavAnimatedIcon(
                    icon = icon,
                    label = label,
                    index = i,
                    tapTick = navTicks[i],
                    selectedScale = scale,
                    tint = if (on) (if (you) MaterialTheme.colorScheme.onSecondaryContainer else accent) else Tx2
                )
                }
                Spacer(Modifier.height(4.dp))
                Text(label, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) accent else Tx2)
            }
        }
    }
}

/**
 * Iconos de navegación con gestos expresivos y breves:
 * Inicio da un pequeño salto, Buscar barre la lupa, Biblioteca levanta sus capas
 * y Ajustes gira el engranaje. La animación se dispara al tocar, incluso si la pestaña
 * ya estaba seleccionada; no hay animaciones infinitas ni trabajo cuando está inactiva.
 */
@Composable
private fun BottomNavAnimatedIcon(
    icon: ImageVector,
    label: String,
    index: Int,
    tapTick: Int,
    selectedScale: Float,
    tint: Color
) {
    val motion = remember { androidx.compose.animation.core.Animatable(0f) }
    val travelPx = with(androidx.compose.ui.platform.LocalDensity.current) { 5.dp.toPx() }

    LaunchedEffect(tapTick, AppSettings.motion) {
        if (tapTick == 0) return@LaunchedEffect
        if (!Motion.on) {
            motion.snapTo(0f)
            return@LaunchedEffect
        }
        motion.snapTo(0f)
        when (index) {
            0 -> { // La casa se eleva y aterriza suavemente.
                motion.animateTo(-1f, tween(125, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                motion.animateTo(0f, Motion.tune(0.52f, 720f))
            }
            1 -> { // El mango de la lupa hace un barrido corto y vuelve al centro.
                motion.animateTo(23f, tween(155, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                motion.animateTo(-7f, tween(85, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
                motion.animateTo(0f, Motion.tune(0.58f, 760f))
            }
            2 -> { // Las tarjetas de biblioteca parecen separarse y encajar de nuevo.
                motion.animateTo(1f, tween(145, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                motion.animateTo(0f, Motion.tune(0.56f, 680f))
            }
            3 -> { // El engranaje da un giro de selección, sin rotación permanente.
                motion.animateTo(82f, tween(205, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                motion.animateTo(-8f, tween(75, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
                motion.animateTo(0f, Motion.tune(0.62f, 700f))
            }
        }
    }

    Icon(
        imageVector = icon,
        contentDescription = label,
        modifier = Modifier.size(26.dp).graphicsLayer {
            scaleX = selectedScale
            scaleY = selectedScale
            when (index) {
                0 -> translationY = motion.value * travelPx
                1 -> rotationZ = motion.value
                2 -> {
                    translationY = -motion.value * travelPx
                    rotationZ = motion.value * 6f
                    scaleX = selectedScale * (1f + 0.035f * motion.value.coerceAtLeast(0f))
                }
                3 -> rotationZ = motion.value
            }
        },
        tint = tint
    )
}

/**
 * Dónde está el mini reproductor en pantalla (px, coordenadas de la raíz). La hoja del reproductor nace de ese rectángulo al abrir
 * y vuelve a él al cerrar. Se actualiza solo mientras el mini existe; al abrir conserva el último valor medido.
 */
object MiniAnchor {
    @JvmField var l = 0f
    @JvmField var t = 0f
    @JvmField var r = 0f
    @JvmField var b = 0f
    @JvmField var radius = 0f
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun MiniPlayer(t: Track, vm: PlayerVM, sts: SharedTransitionScope, avs: AnimatedVisibilityScope, onOpen: () -> Unit) {
    var frac by remember(t.id) { mutableFloatStateOf(0f) }
    LaunchedEffect(t.id, vm.isPlaying) {
        // Una lectura al entrar (para pintar la posición exacta) y, si está sonando, una cada 500 ms. En pausa no hay ciclo.
        frac = if (t.durationMs > 0) (vm.position().toFloat() / t.durationMs).coerceIn(0f, 1f) else 0f
        while (vm.isPlaying) {
            delay(500)
            frac = if (t.durationMs > 0) (vm.position().toFloat() / t.durationMs).coerceIn(0f, 1f) else 0f
        }
    }
    val densityF = androidx.compose.ui.platform.LocalDensity.current.density
    val dockRadius = 28.dp
    val dockShape = RoundedCornerShape(dockRadius)
    Column(
        Modifier.fillMaxWidth().clip(dockShape).background(CardBg).premiumOutline(dockShape, emphasized = true)
        .onGloballyPositioned { c ->
            val bnd = c.boundsInRoot()
            if (bnd.width > 1f && bnd.height > 1f) {
                MiniAnchor.l = bnd.left; MiniAnchor.t = bnd.top; MiniAnchor.r = bnd.right; MiniAnchor.b = bnd.bottom
                // El radio real también se mide en el tema oscuro.
                MiniAnchor.radius = dockRadius.value * densityF
            }
        }
    ) {
        LinearProgressIndicator({ frac }, Modifier.fillMaxWidth().height(2.dp), color = Fg, trackColor = Color.Transparent)
        // Gestos del mini reproductor: deslizar a los lados = anterior/siguiente (sigue al dedo y vuelve con resorte);
        // deslizar hacia arriba = abrir el reproductor.
        val dx = remember { androidx.compose.animation.core.Animatable(0f) }
        val miniScope = rememberCoroutineScope()
        val miniDensity = androidx.compose.ui.platform.LocalDensity.current
        val skipPx = with(miniDensity) { 72.dp.toPx() }
        val openPx = with(miniDensity) { 40.dp.toPx() }
        Row(
            Modifier.fillMaxWidth()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val o = dx.value
                            if (o > skipPx) vm.previous() else if (o < -skipPx) vm.next()
                            miniScope.launch { dx.animateTo(0f, Motion.press()) }
                        },
                        onDragCancel = { miniScope.launch { dx.animateTo(0f, Motion.spatial()) } },
                        onHorizontalDrag = { c, d -> c.consume(); miniScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { dx.snapTo((dx.value + d * 0.6f).coerceIn(-skipPx * 1.6f, skipPx * 1.6f)) } }
                    )
                }
                .pointerInput(Unit) {
                    var total = 0f
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = { if (total < -openPx) onOpen() },
                        onDragCancel = { total = 0f },
                        onVerticalDrag = { c, d -> c.consume(); total += d }
                    )
                }
                .pressScale(0.985f)
                .graphicsLayer { translationX = dx.value }
                .clickable(onClick = onOpen).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            with(sts) {
                Cover(
                    t,
                    (if (AppSettings.motion && AppSettings.playerEntry == 0) Modifier.sharedElement(rememberSharedContentState("cover"), avs, boundsTransform = { _, _ -> Motion.playerMorph() }, clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(16.dp))) else Modifier).size(44.dp),
                    RoundedCornerShape(14.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            AnimatedContent(t, transitionSpec = { if (AppSettings.motion) fadeIn(Motion.effects()) togetherWith fadeOut(Motion.effects()) else EnterTransition.None togetherWith ExitTransition.None }, label = "mini") { tr ->
                Column(Modifier.fillMaxWidth(0.66f)) {
                    Text(tr.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(tr.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Tx2, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton({ vm.toggle() }, Modifier.pressScale(0.82f)) {
                AnimatedContent(
                    vm.isPlaying,
                    transitionSpec = {
                        if (AppSettings.motion) (scaleIn(Motion.press(), 0.6f) + fadeIn(Motion.effects())) togetherWith (scaleOut(Motion.effects(), 0.6f) + fadeOut(Motion.effects()))
                        else EnterTransition.None togetherWith ExitTransition.None
                    },
                    label = "miniPlay"
                ) { playing -> Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Reproducir o pausar", Modifier.size(30.dp)) }
            }
            IconButton({ vm.next() }, Modifier.pressScale(0.82f)) { Icon(Icons.Rounded.SkipNext, "Siguiente") }
        }
    }
}

// ───────────────────────── Inicio ─────────────────────────

@Composable
private fun Home(
    vm: PlayerVM, granted: Boolean, blocked: Boolean, onAsk: () -> Unit, onPermSettings: () -> Unit,
    onLib: (Int) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit
) {
    val a = LocalActions.current
    // Las listas derivadas se calculan en segundo plano y la pantalla enseña lo último que haya (nunca bloquea el hilo
    // principal). Las claves son las entradas REALES de cada lista: p. ej. las recomendaciones dependen de la canción
    // actual, pero no se vuelven a calcular por cambios que no las afecten.
    val home by produceState(HomeData.EMPTY, vm.history, vm.tracks, vm.plays, vm.favs, vm.currentId) {
        value = withContext(Perf.bg) {
            val recent = vm.recentTracks().take(20)
            val added = vm.addedTracks().take(20)
            HomeData(
                recent = recent, added = added,
                top = vm.topTracks().take(20),
                rec = vm.recommendations(30),
                fav = vm.tracks.filter { it.id in vm.favs },
                albums = HomeDiscovery.albums(vm.tracks, vm.plays, 10),
                artists = HomeDiscovery.artists(vm.tracks, vm.plays, 12),
                folders = vm.tracks.groupBy { it.dir }.entries.sortedByDescending { it.value.size }.take(8).map { it.key to it.value },
                tiles = HomeDiscovery.tiles(recent, added, 8),
            )
        }
    }
    val recent = home.recent; val added = home.added; val top = home.top; val rec = home.rec
    val favTracks = home.fav; val albums = home.albums; val artists = home.artists
    val folders = home.folders
    val tiles = home.tiles; val genres = home.genres

    if (AppSettings.homeLayout == 1 && vm.tracks.isNotEmpty()) {
        HomeWatchLayout(vm, recent, onLib, onSearch, onSettings)
        return
    }

    val homeState = rememberLazyListState(); ReportScroll(homeState)
    // Posición real de cada bloque en la lista. Varios bloques son condicionales (solo existen si hay datos), así que el
    // índice se calcula aquí, fuera de la lista y de forma pura, con las MISMAS condiciones que decidirán si el bloque existe.
    val hasLib = vm.tracks.isNotEmpty()
    val existe = booleanArrayOf(
        hasLib, hasLib,                                           // 0 hero, 1 accesos rápidos
        hasLib && recent.isNotEmpty(), hasLib && added.isNotEmpty(), hasLib && albums.isNotEmpty(), hasLib && artists.isNotEmpty(),
        hasLib && favTracks.isNotEmpty(), hasLib && vm.playlists.isNotEmpty(), hasLib && top.isNotEmpty(), hasLib && folders.isNotEmpty(),
        hasLib && genres.isNotEmpty()
    )
    // pos[k] = índice en la LazyColumn del bloque k (el 0 de la lista es la cabecera, o la tarjeta vacía)
    val pos = IntArray(existe.size).also { var c = 1; for (k in existe.indices) { if (existe[k]) { it[k] = c; c++ } } }
    LazyColumn(state = homeState, modifier = Modifier, contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
        item {
          Column(Modifier.enterStagger(0)) {
            Text("RMusic", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
            Spacer(Modifier.height(14.dp))
            Text(greeting(), fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, color = AccentBtn)
            Text("Disfruta tu música local", color = Tx2, fontSize = 16.sp)
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().height(60.dp).cardSurface(CircleShape, strong = true)
                    .softClick(CircleShape, scale = 0.985f, onClick = onSearch).padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Search, null, tint = Tx2)
                Spacer(Modifier.width(10.dp))
                Text("Buscar canciones, artistas, álbumes…", color = Tx2, fontSize = 14.sp)
            }
            Spacer(Modifier.height(16.dp))
          }
        }
        if (vm.tracks.isEmpty()) {
            item { EmptyCard(vm.loaded, granted, blocked, onAsk, onPermSettings) }
        } else {
            item { Box(Modifier.enterStagger(1)) { RandomHero(vm) } }
            if (AppSettings.homeLayout == 2 && tiles.isNotEmpty()) item {
                // Debajo del banner: las músicas recientes en dos columnas; tocar una la reproduce.
                Box(Modifier.enterStagger(2).padding(top = 18.dp)) {
                    HomeTiles(tiles) { i -> vm.play(tiles, i) }
                }
            }
            item {
                Spacer(Modifier.height(18.dp))
                Column(Modifier.enterStagger(2), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Quick(Icons.Rounded.Favorite, "Favoritos", Modifier.weight(1f)) { a.push(Route.Favs) }
                        Quick(Icons.Rounded.LibraryMusic, "Listas", Modifier.weight(1f)) { a.push(Route.Lists) }
                        Quick(Icons.Rounded.Album, "Álbumes", Modifier.weight(1f)) { onLib(1) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Quick(Icons.Rounded.Person, "Artistas", Modifier.weight(1f)) { onLib(2) }
                        Quick(Icons.Rounded.Sell, "Géneros", Modifier.weight(1f)) { onLib(3) }
                        Quick(Icons.Rounded.Folder, "Carpetas", Modifier.weight(1f)) { onLib(4) }
                    }
                }
            }
            if (recent.isNotEmpty()) item { Column(Modifier.enterStagger(3)) {
                SectionHeader("Reproducido recientemente") { a.push(Route.Detail("recent", "", "Reproducido recientemente")) }
                TrackCards(vm, recent)
            } }
            if (added.isNotEmpty()) item { Column(Modifier.enterStagger(4)) {
                SectionHeader("Agregadas recientemente") { a.push(Route.Detail("added", "", "Agregadas recientemente")) }
                TrackCards(vm, added)
            } }
            if (albums.isNotEmpty()) item { Column(Modifier) {
                SectionHeader("Álbumes recomendados") { onLib(1) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(albums, key = { it.albumName }) { t ->
                        CoverCard(t, t.albumName, t.artist, Modifier.width(132.dp), onClick = { a.push(Route.Detail("album", t.albumName, t.albumName)) })
                    }
                }
            } }
            if (artists.isNotEmpty()) item { Column(Modifier) {
                SectionHeader("Descubre artistas nuevos") { onLib(2) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(artists, key = { it.artist }) { t ->
                        Column(
                            Modifier.width(92.dp).softClick(RoundedCornerShape(20.dp)) { a.push(Route.Detail("artist", t.artist, t.artist)) },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Cover(t, Modifier.size(84.dp), CircleShape)
                            Spacer(Modifier.height(6.dp))
                            Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                        }
                    }
                }
            } }
            if (favTracks.isNotEmpty()) item { Column(Modifier) {
                SectionHeader("Favoritos") { a.push(Route.Favs) }
                TrackCards(vm, favTracks.take(20), favTracks)
            } }
            if (vm.playlists.isNotEmpty()) item { Column(Modifier) {
                SectionHeader("Listas de reproducción") { a.push(Route.Lists) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(vm.playlists, key = { it.id }) { p ->
                        val ts = p.ids.mapNotNull { vm.track(it) }
                        CoverCard(null, p.name, plural(ts.size, "canción", "canciones"), Modifier.width(132.dp), mosaic = ts, onClick = { a.push(Route.Detail("pl", p.id, p.name)) })
                    }
                }
            } }
            if (top.isNotEmpty()) item { Column(Modifier) {
                SectionHeader("Más escuchadas") { a.push(Route.Detail("top", "", "Más escuchadas")) }
                TrackCards(vm, top)
            } }
            if (folders.isNotEmpty()) item { Column(Modifier) {
                SectionHeader("Carpetas") { onLib(4) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(folders, key = { it.first }) { (dir, list) ->
                        Column(
                            Modifier.width(132.dp).cardSurface(RoundedCornerShape(24.dp)).softClick(RoundedCornerShape(24.dp)) { a.openFolder(dir) }.padding(14.dp)
                        ) {
                            Icon(Icons.Rounded.Folder, null, Modifier.size(30.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(dir.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(plural(list.size, "canción", "canciones"), color = Tx2, fontSize = 12.sp)
                        }
                    }
                }
            } }
            if (genres.isNotEmpty()) item { Column(Modifier) {
                SectionHeader("Géneros") { onLib(3) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(genres, key = { it.first }) { (genero, cuantas) ->
                        Column(
                            Modifier.width(132.dp).cardSurface(RoundedCornerShape(24.dp)).softClick(RoundedCornerShape(24.dp)) { onLib(3) }.padding(14.dp)
                        ) {
                            Icon(Icons.Rounded.Sell, null, Modifier.size(28.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(genero, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(plural(cuantas, "canción", "canciones"), color = Tx2, fontSize = 12.sp)
                        }
                    }
                }
            } }
            item { SectionHeader("Recomendado") { a.push(Route.Detail("rec", "", "Recomendado")) } }
            itemsIndexed(rec.take(8), key = { _, it -> it.id }) { i, t -> TrackRow(t, vm, Modifier.enterStagger(i, t.id)) { vm.play(rec, rec.indexOf(t)) } }
        }
    }
}

private data class HomeWheelAction(val title: String, val icon: ImageVector, val open: () -> Unit)

/** Inicio alternativo con rueda de accesos tipo smartwatch. */
@Composable
private fun HomeWatchLayout(
    vm: PlayerVM,
    recent: List<Track>,
    onLib: (Int) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit
) {
    val actions = LocalActions.current
    val items = listOf(
        HomeWheelAction("Buscar", Icons.Rounded.Search, onSearch),
        HomeWheelAction("Favoritos", Icons.Rounded.Favorite, { actions.push(Route.Favs) }),
        HomeWheelAction("Listas", Icons.Rounded.QueueMusic, { actions.push(Route.Lists) }),
        HomeWheelAction("Álbumes", Icons.Rounded.Album, { onLib(1) }),
        HomeWheelAction("Artistas", Icons.Rounded.Person, { onLib(2) }),
        HomeWheelAction("Géneros", Icons.Rounded.Sell, { onLib(3) }),
        HomeWheelAction("Carpetas", Icons.Rounded.Folder, { onLib(4) }),
        HomeWheelAction("Biblioteca", Icons.Rounded.LibraryMusic, { onLib(0) }),
        HomeWheelAction("Ajustes", Icons.Rounded.Settings, onSettings)
    )
    var rotation by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    val step = (2.0 * kotlin.math.PI / items.size).toFloat()
    fun normalizeAngle(value: Float): Float = kotlin.math.atan2(kotlin.math.sin(value), kotlin.math.cos(value))
    fun snapWheelToNearest() {
        val nearest = items.indices.minByOrNull { index ->
            kotlin.math.abs(normalizeAngle(index * step + rotation))
        } ?: 0
        rotation = normalizeAngle(rotation - normalizeAngle(nearest * step + rotation))
    }
    val animatedRotation by androidx.compose.animation.core.animateFloatAsState(
        targetValue = rotation,
        animationSpec = if (AppSettings.motion && !isDragging) Motion.tune(0.82f, 620f) else snap(),
        label = "homeWatchRotation"
    )
    // Durante el gesto el anillo sigue al dedo 1:1; el resorte solo se usa para ajustar al soltar.
    val wheelRotation = if (isDragging) rotation else animatedRotation
    val focusedIndex = items.indices.minByOrNull { index ->
        kotlin.math.abs(normalizeAngle(index * step + wheelRotation))
    } ?: 0

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
            Text("RMusic", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text("Tu música", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("Desliza la rueda para explorar", color = Tx2, fontSize = 13.sp)
        }

        BoxWithConstraints(
            Modifier.fillMaxWidth().height(222.dp)
                .pointerInput(items.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = {
                            snapWheelToNearest()
                            isDragging = false
                        },
                        onDragCancel = {
                            snapWheelToNearest()
                            isDragging = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val delta = dragAmount / size.width.coerceAtLeast(1) * (kotlin.math.PI.toFloat() * 1.45f)
                            rotation = normalizeAngle(rotation + delta)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            val iconSize = 60.dp
            val radiusX = minOf(maxWidth * 0.35f, 124.dp)
            val radiusY = minOf(maxHeight * 0.33f, 74.dp)
            items.forEachIndexed { index, item ->
                val angle = index * step + wheelRotation - (kotlin.math.PI.toFloat() / 2f)
                val focusDistance = kotlin.math.abs(normalizeAngle(angle + kotlin.math.PI.toFloat() / 2f))
                val focus = (1f - focusDistance / (step * 2.15f)).coerceIn(0f, 1f)
                val scale by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = 0.84f + focus * 0.18f,
                    animationSpec = if (AppSettings.motion && !isDragging) Motion.tune(0.76f, 650f) else snap(),
                    label = "homeWheelIcon$index"
                )
                val focused = focus > 0.88f
                val x = maxWidth * 0.5f + radiusX * kotlin.math.cos(angle) - iconSize * 0.5f
                val y = maxHeight * 0.5f + radiusY * kotlin.math.sin(angle) - iconSize * 0.5f
                Box(
                    Modifier.align(Alignment.TopStart).offset(x = x, y = y).size(iconSize)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            alpha = 0.76f + focus * 0.24f
                        }
                        .shadow(if (focused) 8.dp else 1.dp, RoundedCornerShape(20.dp))
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (focused) you(Color(0xFF393940)) { surfaceContainerHighest } else you(Color(0xFF222226)) { surfaceContainer })
                        .softClick(RoundedCornerShape(24.dp)) { item.open() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(item.icon, item.title, Modifier.size(27.dp), tint = Color.White)
                }
            }
        }

        Text(items[focusedIndex].title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Text("Desliza para girar · toca para abrir", color = Tx2, fontSize = 12.sp)
        Spacer(Modifier.height(14.dp))

        if (recent.isNotEmpty()) {
            SectionHeader("Reproducido recientemente") {
                actions.push(Route.Detail("recent", "", "Reproducido recientemente"))
            }
            TrackCards(vm, recent.take(12))
        } else {
            Text(
                "Cuando reproduzcas música, tus canciones recientes aparecerán aquí.",
                color = Tx2, fontSize = 13.sp, textAlign = TextAlign.Center
            )
        }
        // El contenido puede desplazarse hasta quedar por encima del mini reproductor y el dock.
        Spacer(Modifier.height(38.dp))
    }
}

private fun greeting(): String {
    val h = java.time.LocalTime.now().hour
    return when { h < 6 -> "Buenas noches"; h < 12 -> "Buenos días"; h < 19 -> "Buenas tardes"; else -> "Buenas noches" }
}

@Composable
private fun TrackCards(vm: PlayerVM, shown: List<Track>, queue: List<Track> = shown) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(shown, key = { it.id }) { t ->
            CoverCard(t, t.title, t.artist, Modifier.width(132.dp), onClick = { vm.play(queue, queue.indexOf(t)) })
        }
    }
}

/**
 * Cuadrícula de Inicio (estilo "Cuadrícula"): ocho tarjetas en dos columnas con las músicas recientes,
 * como los atajos de las apps de música grandes. Tocar una la reproduce.
 */
@Composable
private fun HomeTiles(tiles: List<Track>, onPlay: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(2).forEach { fila ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                fila.forEach { t ->
                    Row(
                        Modifier.weight(1f).height(68.dp).clip(RoundedCornerShape(24.dp)).cardSurface(RoundedCornerShape(24.dp))
                            .softClick(RoundedCornerShape(24.dp)) { onPlay(tiles.indexOf(t)) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Cover(t, Modifier.size(68.dp), RoundedCornerShape(24.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                t.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontSize = 11.sp, color = Tx2
                            )
                        }
                    }
                }
                if (fila.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RandomHero(vm: PlayerVM) {
    if (vm.tracks.isEmpty()) return
    // Semilla fija mientras no cambie la biblioteca: las portadas no bailan en cada recomposición.
    val semilla = remember(vm.tracks) { System.nanoTime() }
    val picks = remember(vm.tracks, semilla) { HomeDiscovery.heroPicks(vm.tracks, semilla, 3) }
    val centro = picks.getOrNull(1) ?: picks.firstOrNull() ?: return
    val izquierda = picks.getOrNull(0)?.takeIf { it.id != centro.id }
    val derecha = picks.getOrNull(2)?.takeIf { it.id != centro.id && it.id != izquierda?.id }
    val lado = 150.dp
    Box(
        Modifier.fillMaxWidth().height(208.dp).clip(RoundedCornerShape(44.dp))
            .softClick(RoundedCornerShape(44.dp)) { vm.shuffleList(vm.tracks) }
    ) {
        Box(Modifier.fillMaxSize().background(CardBg))
        // Portadas de atrás: media portada a cada lado, asomando detrás de la del centro.
        if (izquierda != null) Cover(
            izquierda,
            Modifier.align(Alignment.Center).offset(x = -(lado * 0.88f)).size(lado)
                .graphicsLayer { alpha = 0.9f; scaleX = 0.94f; scaleY = 0.94f },
            RoundedCornerShape(22.dp), large = true
        )
        if (derecha != null) Cover(
            derecha,
            Modifier.align(Alignment.Center).offset(x = lado * 0.88f).size(lado)
                .graphicsLayer { alpha = 0.9f; scaleX = 0.94f; scaleY = 0.94f },
            RoundedCornerShape(22.dp), large = true
        )
        Cover(centro, Modifier.align(Alignment.Center).size(lado).zIndex(2f), RoundedCornerShape(22.dp), large = true)
        // Velo: el texto y el botón se leen sobre cualquier portada.
        Box(
            Modifier.fillMaxSize().zIndex(3f)
                .background(Brush.horizontalGradient(listOf(Color.Black.copy(0.8f), Color.Black.copy(0.32f), Color.Black.copy(0.5f))))
        )
        Text(
            "Reproducir\nmúsicas aleatorias", Modifier.align(Alignment.BottomStart).padding(18.dp).zIndex(4f),
            fontSize = 23.sp, fontWeight = FontWeight.Bold, lineHeight = 27.sp, color = Color.White
        )
        Box(
            Modifier.align(Alignment.CenterEnd).padding(end = 20.dp).size(72.dp).zIndex(4f).clip(RoundedCornerShape(26.dp)).background(AccentBtn),
            Alignment.Center
        ) { Icon(Icons.Rounded.Shuffle, "Reproducir músicas aleatorias", Modifier.size(36.dp), tint = OnAccentBtn) }
    }
}

@Composable
private fun Quick(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier.clip(shape).background(Card2).softClick(shape, scale = 0.93f, onClick = onClick).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, Modifier.size(28.dp), tint = AccentBtn)
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun EmptyCard(loaded: Boolean, granted: Boolean, blocked: Boolean, onAsk: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(30.dp)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (granted && !loaded) {
            CircularProgressIndicator(color = Fg)
            Spacer(Modifier.height(12.dp))
            Text("Leyendo tu música…", color = Tx2)
            return@Column
        }
        Text(if (granted) "No encontramos canciones" else "Aún no hay canciones", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                granted -> "Guarda música en tu teléfono y aparecerá aquí automáticamente."
                blocked -> "Activa el permiso de música y audio en los ajustes de la app."
                else -> "Da permiso para leer los audios de tu teléfono."
            },
            color = Tx2, textAlign = TextAlign.Center
        )
        if (!granted) {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = if (blocked) onSettings else onAsk,
                colors = ButtonDefaults.buttonColors(containerColor = AccentBtn, contentColor = OnAccentBtn)
            ) { Text(if (blocked) "Abrir ajustes" else "Dar acceso a mi música", fontWeight = FontWeight.Bold) }
        }
    }
}

// ───────────────────────── Buscar ─────────────────────────

private fun visionFailureMessage(error: Throwable): String {
    val chain = generateSequence(error) { it.cause }.toList()
    return when {
        chain.any { it is SecurityException } ->
            "Android no concedió acceso a esa captura. Vuelve a elegirla desde Galería o Archivos."
        chain.any { it is java.io.FileNotFoundException } ->
            "La imagen ya no está disponible en ese proveedor. Guárdala en el teléfono y vuelve a seleccionarla."
        chain.any { it is OutOfMemoryError } ->
            "La captura es demasiado grande para analizarla. Prueba una versión más pequeña."
        chain.any { it is java.io.IOException } ->
            error.message?.takeIf { it.isNotBlank() }
                ?: "No se pudo abrir el archivo. Prueba con una captura JPG o PNG."
        else -> "RMusic Vision no pudo analizar esta captura: ${error.message?.take(140) ?: "error desconocido"}"
    }
}

@Composable
private fun SearchScreen(vm: PlayerVM) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var visionText by rememberSaveable { mutableStateOf("") }
    var visionActive by rememberSaveable { mutableStateOf(false) }
    var visionLoading by remember { mutableStateOf(false) }
    var visionMatching by remember { mutableStateOf(false) }
    var visionMessage by remember { mutableStateOf<String?>(null) }
    var visionScan by remember { mutableStateOf<VisionScan?>(null) }
    var visionRequestId by remember { mutableIntStateOf(0) }
    // La vista previa pertenece a esta pantalla; liberar la anterior evita acumular bitmaps al probar capturas.
    DisposableEffect(visionScan?.preview) {
        val ownedPreview = visionScan?.preview
        onDispose {
            if (ownedPreview != null && !ownedPreview.isRecycled) ownedPreview.recycle()
        }
    }
    val a = LocalActions.current
    // OpenDocument entrega acceso SAF persistible; GetContent puede revocar permisos al cerrar el selector.
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val requestId = ++visionRequestId
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            visionActive = true
            visionLoading = true
            visionMessage = "Leyendo texto y buscando la portada…"
            visionScan = null
            scope.launch {
                val result = try {
                    Result.success(withContext(kotlinx.coroutines.Dispatchers.IO) { RMusicVision.scan(ctx, uri) })
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: OutOfMemoryError) {
                    AppLog.e("RMusic Vision", "La captura agotó la memoria durante el análisis", error)
                    Result.failure(error)
                } catch (error: Exception) {
                    AppLog.e("RMusic Vision", "Falló el análisis de la captura (uri=${uri.scheme})", error)
                    Result.failure(error)
                }
                if (requestId != visionRequestId) {
                    result.getOrNull()?.preview?.let { preview -> if (!preview.isRecycled) preview.recycle() }
                    return@launch
                }
                visionLoading = false
                result.onSuccess { scan ->
                    visionScan = scan
                    visionText = scan.text
                    visionMessage = when {
                        scan.ocrWarning != null -> scan.ocrWarning
                        scan.text.isBlank() -> "No se detectó texto legible. Buscaré por la portada de la captura."
                        else -> null
                    }
                }.onFailure { error ->
                    visionScan = null
                    visionMessage = visionFailureMessage(error)
                }
            }
        }
    }
    val visualMatches by produceState<List<VisionMatch>>(emptyList(), visionText, visionScan, vm.tracks, vm.hiddenTracks, visionActive) {
        val scan = visionScan
        if (!visionActive || scan == null) {
            visionMatching = false
            value = emptyList()
        } else {
            visionMatching = true
            try {
                value = withContext(Perf.bg) {
                    RMusicVision.findMatches(ctx, scan, vm.allLibraryTracks(), ocrText = visionText)
                }
            } catch (error: Exception) {
                AppLog.e("RMusic Vision", "Falló la comparación con la biblioteca local", error)
                visionMessage = "La imagen se leyó, pero ocurrió un error comparando las portadas. Puedes buscar por el texto detectado."
                value = emptyList()
            } finally {
                visionMatching = false
            }
        }
    }

    val key = q.trim()
    // Índice normalizado: se reconstruye SOLO cuando cambia la biblioteca, y en segundo plano.
    val index by produceState<SearchIndex?>(null, vm.tracks) { value = withContext(Perf.bg) { SearchIndex(vm.tracks) } }
    var res by remember { mutableStateOf(SearchResult.EMPTY) }
    var doneFor by remember { mutableStateOf("") }
    LaunchedEffect(key, index) {
        val idx = index
        if (key.isEmpty() || idx == null) { res = SearchResult.EMPTY; doneFor = key; return@LaunchedEffect }
        delay(220)
        res = withContext(Perf.bg) { idx.query(key) { isActive } }
        doneFor = key
    }
    val songs = res.songs; val artists = res.artists; val albums = res.albums; val genres = res.genres; val folders = res.folders
    val lists = remember(key, vm.playlists) { if (key.isEmpty()) emptyList() else vm.playlists.filter { SearchIndex.norm(it.name).contains(SearchIndex.norm(key)) } }
    val none = key.isNotEmpty() && doneFor == key && songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && genres.isEmpty() && folders.isEmpty() && lists.isEmpty()

    Column(Modifier.fillMaxSize()) {
        TopBar("Buscar")
        TextField(
            q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text("Canciones, artistas, álbumes, géneros…") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Rounded.Close, "Borrar") } },
            shape = RoundedCornerShape(32.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = CardBg, unfocusedContainerColor = CardBg,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
            )
        )
        OButton({ photoPicker.launch(arrayOf("image/*")) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(60.dp), accent = true) {
            Icon(Icons.Rounded.Image, null); Spacer(Modifier.width(8.dp)); Text("Buscar una canción desde una imagen", fontWeight = FontWeight.SemiBold)
        }
        if (visionActive) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).cardSurface(RoundedCornerShape(24.dp), strong = true).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    visionScan?.preview?.let { preview ->
                        Image(
                            bitmap = preview.asImageBitmap(),
                            contentDescription = "Vista previa de la captura seleccionada",
                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(16.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("RMusic Vision", fontWeight = FontWeight.SemiBold)
                        Text("Busca por texto y por la portada de la captura", color = Tx2, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        visionActive = false
                        visionText = ""
                        visionScan = null
                        visionMessage = null
                    }) { Text("Cerrar") }
                }
                if (visionLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
                    Text(visionMessage ?: "Analizando imagen…", color = Tx2, fontSize = 12.sp)
                } else {
                    Text("Texto detectado (puedes corregirlo):", color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                    TextField(
                        value = visionText, onValueChange = { visionText = it; if (it.isNotBlank()) visionMessage = null },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp), minLines = 2, maxLines = 5,
                        placeholder = { Text("Título o artista; no es obligatorio si la portada coincide") },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = CardBg, unfocusedContainerColor = CardBg,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                        )
                    )
                    visionMessage?.let { Text(it, color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                    Spacer(Modifier.height(8.dp))
                    when {
                        visionMatching -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Comparando portadas con tu biblioteca local…", color = Tx2, fontSize = 12.sp)
                        }
                        visualMatches.isNotEmpty() -> {
                            Text("Coincidencias en tu biblioteca", fontWeight = FontWeight.Medium)
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                                itemsIndexed(visualMatches, key = { _, match -> match.track.id }) { indexMatch, match ->
                                    TrackRow(
                                        t = match.track,
                                        vm = vm,
                                        trailing = {
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text("${match.confidence}%", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                Text(match.source, color = Tx2, fontSize = 9.sp, maxLines = 1)
                                            }
                                        }
                                    ) { vm.play(visualMatches.map { it.track }, indexMatch) }
                                }
                            }
                            Text("Se reproducen únicamente archivos que ya existen en tu teléfono.", color = Tx2, fontSize = 11.sp)
                        }
                        visionScan != null -> Text(
                            if (visionText.isBlank()) "No encontré una portada suficientemente parecida. Prueba otra captura donde la carátula se vea más grande."
                            else "No encontré coincidencias claras. Puedes corregir el título o el artista, o probar otra captura.",
                            color = Tx2, fontSize = 12.sp
                        )
                    }
                    TextButton(onClick = { photoPicker.launch(arrayOf("image/*")) }, modifier = Modifier.align(Alignment.End)) {
                        Icon(Icons.Rounded.Image, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Elegir otra captura")
                    }
                }
            }
        }
        when {
            key.isEmpty() -> Hint("Busca en toda tu biblioteca o selecciona una captura de cualquier reproductor.")
            none -> Hint("No hay resultados para «$q».")
            else -> LazyColumn(modifier = Modifier, contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
                if (artists.isNotEmpty()) { item { SectionHeader("Artistas") }
                    items(artists, key = { "ar$it" }) { n -> ResultRow(Icons.Rounded.Person, n, "Artista") { a.push(Route.Detail("artist", n, n)) } } }
                if (albums.isNotEmpty()) { item { SectionHeader("Álbumes") }
                    items(albums, key = { "al${it.albumName}" }) { t -> ResultRow(Icons.Rounded.Album, t.albumName, t.artist) { a.push(Route.Detail("album", t.albumName, t.albumName)) } } }
                if (genres.isNotEmpty()) { item { SectionHeader("Géneros") }
                    items(genres, key = { "ge$it" }) { g -> ResultRow(Icons.Rounded.Sell, g, "Género") { a.push(Route.Detail("genre", g, g)) } } }
                if (folders.isNotEmpty()) { item { SectionHeader("Carpetas") }
                    items(folders, key = { "fo$it" }) { d -> ResultRow(Icons.Rounded.Folder, d.substringAfterLast('/'), d) { a.openFolder(d) } } }
                if (lists.isNotEmpty()) { item { SectionHeader("Listas") }
                    items(lists, key = { "pl${it.id}" }) { p -> ResultRow(Icons.Rounded.LibraryMusic, p.name, plural(p.ids.size, "canción", "canciones")) { a.push(Route.Detail("pl", p.id, p.name)) } } }
                if (songs.isNotEmpty()) { item { SectionHeader("Canciones") }
                    items(songs, key = { "so${it.id}" }) { t -> TrackRow(t, vm) { vm.play(songs, songs.indexOf(t)) } } }
            }
        }
    }
}

@Composable
private fun ResultRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().softClick(RoundedCornerShape(20.dp), onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(48.dp).cardSurface(RoundedCornerShape(16.dp), strong = true), Alignment.Center) { Icon(icon, null) }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Tx2, fontSize = 12.sp)
        }
    }
}


/** Listas de la pantalla de inicio, calculadas fuera del hilo principal. */
class HomeData(
    val recent: List<Track>, val added: List<Track>, val top: List<Track>, val rec: List<Track>,
    val fav: List<Track>, val albums: List<Track>, val artists: List<Track>, val folders: List<Pair<String, List<Track>>>,
    val tiles: List<Track>, val genres: List<Pair<String, Int>> = emptyList(),
) {
    companion object { val EMPTY = HomeData(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()) }
}
