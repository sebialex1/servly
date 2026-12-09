package com.sebialex.servly

import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sebialex.servly.server.GpuInfo
import com.sebialex.servly.server.LiveProc
import com.sebialex.servly.server.ResourceStats
import com.sebialex.servly.server.Resources
import com.sebialex.servly.server.ServerController
import com.sebialex.servly.server.StackState
import com.sebialex.servly.update.Release
import com.sebialex.servly.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val TextMain = Color(0xFFEDEDEF)
private val Muted = Color(0xA8FFFFFF)
private val Faint = Color(0x66FFFFFF)

private val PanelShape = RoundedCornerShape(18.dp)
private val PillShape = RoundedCornerShape(50)

private val ScrimBrush = Brush.verticalGradient(
    listOf(Color.Black.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.55f)),
)

private val LocalRootSize = staticCompositionLocalOf { IntSize.Zero }

/** 0 = on the wallpaper itself, 1+ = already inside a frosted container. */
private val LocalGlassDepth = staticCompositionLocalOf { 0 }

/** Accumulated white tint of the frosted containers around this element. */
private val LocalGlassTint = staticCompositionLocalOf { 0f }

enum class Screen { Setup, Server, Update }

class ServlyState(context: Context) {
    private val app = context.applicationContext as ServlyApp
    val prefs = app.prefs
    val secure = app.secure
    val controller = app.controller

    init {
        if (prefs.configured) controller.start()
    }
}

@Composable
fun ServlyRoot() {
    val context = LocalContext.current
    val state = remember { ServlyState(context) }
    var screen by rememberSaveable { mutableStateOf(if (state.prefs.configured) Screen.Server else Screen.Setup) }
    ServlyTheme {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val rootSize = with(LocalDensity.current) {
                IntSize(maxWidth.roundToPx(), maxHeight.roundToPx())
            }
            CompositionLocalProvider(LocalRootSize provides rootSize) {
                Box(Modifier.fillMaxSize()) {
                    Image(
                        painter = painterResource(R.drawable.bg_servly),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(Modifier.fillMaxSize().background(ScrimBrush))
                    AnimatedContent(
                        targetState = screen,
                        transitionSpec = {
                            (fadeIn(tween(220)) + slideInHorizontally { it / 24 }) togetherWith
                                (fadeOut(tween(140)) + slideOutHorizontally { -it / 24 })
                        },
                        label = "screen",
                    ) { target ->
                        when (target) {
                            Screen.Setup -> SetupScreen(state) { screen = Screen.Server }
                            Screen.Server -> ServerScreen(state) { screen = Screen.Update }
                            Screen.Update -> UpdateScreen(state) { screen = Screen.Server }
                        }
                    }
                }
            }
        }
    }
}

/** A frosted panel: it shows the wallpaper behind it, blurred and clipped to its shape. */
@Composable
private fun GlassBox(
    modifier: Modifier = Modifier,
    shape: Shape = PanelShape,
    strength: Float = 0.09f,
    content: @Composable BoxScope.() -> Unit,
) {
    Frosted(modifier, shape, strength, blurRadius = 12.dp) {
        CompositionLocalProvider(
            LocalGlassDepth provides LocalGlassDepth.current + 1,
            LocalGlassTint provides LocalGlassTint.current + strength,
        ) {
            content()
        }
    }
}

/** Fades the top edge of a scrolling list into the panel, but only once it is scrolled. */
private fun Modifier.fadeTop(height: androidx.compose.ui.unit.Dp): Modifier =
    if (height <= 0.dp) {
        this
    } else {
        this
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black,
                        startY = 0f,
                        endY = height.toPx(),
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
    }

/** Measures the content at the full root size but reports zero size, placing it at -position. */
private fun Modifier.backdropBlur(root: IntSize, position: Offset): Modifier =
    this.layout { measurable, _ ->
        if (root.width == 0 || root.height == 0) {
            layout(0, 0) {}
        } else {
            val placeable = measurable.measure(Constraints.fixed(root.width, root.height))
            layout(0, 0) {
                placeable.place(-position.x.roundToInt(), -position.y.roundToInt())
            }
        }
    }

@Composable
private fun WallpaperPatch(blurRadius: Dp, tint: Float = 0f) {
    Image(
        painter = painterResource(R.drawable.bg_servly),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().blur(blurRadius),
    )
    Box(Modifier.fillMaxSize().background(ScrimBrush))
    if (tint > 0f) {
        Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = tint)))
    }
}

/**
 * Translucent surface. On the wallpaper itself (depth 0) it also blurs the wallpaper behind it,
 * so pills outside a panel are frosted too; inside a panel they only add the tint.
 */
@Composable
private fun Frosted(
    modifier: Modifier = Modifier,
    shape: Shape = PillShape,
    strength: Float = 0.07f,
    blurRadius: Dp = 8.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    var position by remember { mutableStateOf(Offset.Zero) }
    val root = LocalRootSize.current
    Box(
        modifier
            .clip(shape)
            .onGloballyPositioned { position = it.positionInRoot() }
            .border(
                BorderStroke(
                    1.dp,
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f)),
                    ),
                ),
                shape,
            ),
    ) {
        if (Build.VERSION.SDK_INT >= 31 && root != IntSize.Zero) {
            Box(Modifier.backdropBlur(root, position)) {
                WallpaperPatch(blurRadius, LocalGlassTint.current)
            }
        }
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = strength + 0.03f),
                            Color.White.copy(alpha = strength * 0.45f),
                        ),
                    ),
                ),
        )
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassAction(
    label: String,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.94f else 1f,
        spring(dampingRatio = 0.45f, stiffness = 700f),
        label = "press",
    )
    val foreground by animateColorAsState(if (enabled) TextMain else Faint, tween(120), label = "action-fg")
    val clicks = if (onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    } else {
        Modifier.clickable(interactionSource = interaction, indication = null, enabled = enabled) { onClick() }
    }
    Frosted(
        Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(clicks),
        strength = if (emphasized) 0.17f else 0.07f,
    ) {
        Text(
            label,
            color = foreground,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun GlassChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val foreground by animateColorAsState(if (selected) TextMain else Faint, tween(160), label = "choice-fg")
    val strength by animateFloatAsState(if (selected) 0.16f else 0.02f, tween(160), label = "choice-bg")
    Frosted(Modifier.clickable { onClick() }, strength = strength) {
        Text(
            label,
            color = foreground,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun Chevron(open: Boolean) {
    val rotation by animateFloatAsState(
        if (open) 90f else 0f,
        spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "chevron",
    )
    Text("›", color = Muted, fontSize = 14.sp, modifier = Modifier.rotate(rotation))
}

@Composable
private fun SetupScreen(state: ServlyState, onStart: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val gpuOk = remember { GpuInfo.supported() }
    var tunnel by remember { mutableStateOf(state.prefs.tunnel) }
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        GlassBox(Modifier.widthIn(max = 480.dp)) {
            Column(Modifier.animateContentSize(spring()).padding(20.dp)) {
                Text("servly", style = MaterialTheme.typography.titleLarge, color = TextMain)
                Spacer(Modifier.height(4.dp))
                Text("linux on your phone, reachable by agents.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassChoice("cloudflare tunnel", tunnel) { tunnel = true }
                    GlassChoice("local ip", !tunnel) { tunnel = false }
                }
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val key = state.secure.apiKey
                    Text(key.take(8) + "..." + key.takeLast(4), color = TextMain, fontSize = 13.sp)
                    Spacer(Modifier.width(10.dp))
                    GlassAction("copy") { clipboard.setText(AnnotatedString(key)) }
                }
                Spacer(Modifier.height(24.dp))
                GlassAction("start", enabled = gpuOk, emphasized = true) {
                    state.prefs.tunnel = tunnel
                    state.prefs.configured = true
                    state.controller.start()
                    onStart()
                }
                if (!gpuOk) {
                    Spacer(Modifier.height(6.dp))
                    Text("Unsupported GPU", color = Faint, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun EndpointChip(controller: ServerController, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val alive = controller.tunnelAlive.value
    val stack = controller.stackState.value
    val ready = controller.endpoint.value.isNotEmpty()
    val shown = when {
        stack == StackState.ERROR -> controller.stackMessage.value.ifEmpty { "error" }
        ready -> controller.endpoint.value
        else -> controller.stackMessage.value.ifEmpty { "not running" }
    }
    val color by animateColorAsState(
        if (alive == false || stack == StackState.ERROR) Faint else TextMain,
        tween(200),
        label = "endpoint",
    )
    Frosted(
        modifier.clickable(enabled = ready) {
            clipboard.setText(AnnotatedString(controller.agentPrompt()))
        },
        strength = 0.06f,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                shown,
                color = color,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            AnimatedVisibility(alive == false, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                Text("  offline", color = Faint, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun ServerScreen(state: ServlyState, onUpdate: () -> Unit) {
    val controller = state.controller
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(controller.lines.size) {
        if (controller.lines.isNotEmpty()) listState.animateScrollToItem(controller.lines.lastIndex)
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EndpointChip(controller, Modifier.weight(1f))
            val stack = controller.stackState.value
            GlassAction(
                when (stack) {
                    StackState.STOPPED -> "start"
                    StackState.STARTING_MODEL -> "loading"
                    StackState.STARTING_TUNNEL -> "tunnel"
                    StackState.RUNNING -> "stop"
                    StackState.STOPPING -> "stopping"
                    StackState.ERROR -> "retry"
                },
                emphasized = stack == StackState.STOPPED || stack == StackState.ERROR,
                onClick = {
                    when (stack) {
                        StackState.RUNNING, StackState.STARTING_MODEL, StackState.STARTING_TUNNEL -> controller.stop()
                        else -> controller.start(includeTunnel = false)
                    }
                },
                onLongClick = {
                    if (stack == StackState.RUNNING) controller.restartTunnel() else controller.start(includeTunnel = true)
                },
            )
            GlassAction("update") { onUpdate() }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassBox(Modifier.weight(1.25f).fillMaxHeight()) {
                Box(Modifier.fillMaxSize().padding(10.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        LazyColumn(Modifier.weight(1f).fadeTop(if (listState.canScrollBackward) 28.dp else 0.dp), state = listState) {
                            items(controller.lines) { line ->
                                Text(line, color = TextMain, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("$ ", color = Muted)
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                textStyle = TextStyle(color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                                cursorBrush = SolidColor(TextMain),
                                decorationBox = { inner ->
                                    Box {
                                        if (input.isEmpty()) Text("command", color = Faint)
                                        inner()
                                    }
                                },
                            )
                            AnimatedVisibility(input.isNotBlank(), enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                                Row {
                                    Spacer(Modifier.width(6.dp))
                                    GlassAction("run") {
                                        controller.run(input)
                                        input = ""
                                    }
                                }
                            }
                        }
                    }
                    Box(Modifier.align(Alignment.TopEnd)) {
                        TerminalActions(controller)
                    }
                }
            }
            Column(Modifier.weight(0.75f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ResourcePanel(Modifier.weight(1f).fillMaxWidth())
                ProcessPanel(controller, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun TerminalActions(controller: ServerController) {
    val clipboard = LocalClipboardManager.current
    AnimatedVisibility(
        controller.lines.isNotEmpty(),
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            GlassAction("copy") { clipboard.setText(AnnotatedString(controller.lines.joinToString("\n"))) }
            GlassAction("clear") { controller.clear() }
        }
    }
}

private fun iconFor(name: String): Int = when (name) {
    "cloudflared" -> R.drawable.ic_cloudflare
    "proot" -> R.drawable.ic_linux
    "apt", "dpkg" -> R.drawable.ic_debian
    else -> R.drawable.ic_bash
}

@Composable
private fun ProcessPanel(controller: ServerController, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(true) }
    var live by remember { mutableStateOf<List<LiveProc>>(emptyList()) }
    LaunchedEffect(Unit) {
        while (true) {
            live = withContext(Dispatchers.IO) { controller.liveProcesses() }
            delay(1000)
        }
    }
    val hasProcesses = live.isNotEmpty()
    GlassBox(modifier) {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(enabled = hasProcesses) { open = !open },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                if (hasProcesses) Chevron(open)
            }
            AnimatedVisibility(
                open && hasProcesses,
                modifier = Modifier.weight(1f),
                enter = expandVertically(spring()) + fadeIn(),
                exit = shrinkVertically(spring()) + fadeOut(),
            ) {
                val groups = live.groupBy { it.name }.values.map { list -> list.first().name to list.size }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(groups, key = { it.first }) { (name, count) ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(Color.White.copy(alpha = 0.08f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(iconFor(name)),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                name,
                                modifier = Modifier.weight(1f),
                                color = TextMain,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (count > 1) {
                                Text("$count", color = Faint, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class Metric(val fraction: Float?, val own: Float?, val title: String)

@Composable
private fun ResourcePanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var stats by remember { mutableStateOf<ResourceStats?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            stats = withContext(Dispatchers.IO) { Resources.read(context) }
            delay(500)
        }
    }
    GlassBox(modifier) {
        val s = stats ?: return@GlassBox
        val metrics = listOf(
            Metric(s.gpuFraction, null, "gpu"),
            Metric(s.ramFraction, s.appRamFraction, "ram"),
            Metric(s.storageFraction, s.appStorageFraction, "storage"),
            Metric(s.batteryFraction, null, "battery"),
        )
        val pager = rememberPagerState(pageCount = { 4 })
        HorizontalPager(pager, Modifier.fillMaxSize().padding(6.dp)) { page ->
            Donut(metrics[page])
        }
    }
}

@Composable
private fun Donut(metric: Metric) {
    val animated by animateFloatAsState(
        (metric.fraction ?: 0f).coerceIn(0f, 1f),
        spring(stiffness = 300f),
        label = "donut",
    )
    Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val stroke = size.minDimension * 0.09f
            val radius = (size.minDimension - stroke) / 2
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            drawArc(
                color = Color.White.copy(alpha = 0.10f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Butt),
            )
            if (animated > 0f) {
                drawArc(
                    color = Color.White.copy(alpha = 0.92f),
                    startAngle = -90f,
                    sweepAngle = 360f * animated,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Butt),
                )
            }
            // The part of the usage that is this app: punched back out at the end of the arc.
            val own = (metric.own ?: 0f).coerceIn(0f, 1f)
            if (own > 0f) {
                val ownSweep = 360f * own
                drawArc(
                    color = Color.Black.copy(alpha = 0.6f),
                    startAngle = -90f + 360f * animated - ownSweep,
                    sweepAngle = ownSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Butt),
                    blendMode = BlendMode.DstOut,
                )
            }
        }
        Text(metric.title, color = TextMain, fontSize = 13.sp)
    }
}

@Composable
private fun UpdateScreen(state: ServlyState, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed = remember { UpdateChecker.installedVersionCode(context) }
    var releases by remember { mutableStateOf<List<Release>>(emptyList()) }
    var latest by remember { mutableStateOf<Release?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun install(release: Release) {
        scope.launch {
            busy = true
            try {
                val file = withContext(Dispatchers.IO) { UpdateChecker.download(context, release) }
                UpdateChecker.install(context, file)
            } catch (e: Exception) {
                status = e.message ?: "download failed"
            }
            busy = false
        }
    }

    fun check() {
        scope.launch {
            busy = true
            status = ""
            try {
                val all = withContext(Dispatchers.IO) { UpdateChecker.fetchReleases() }
                releases = all.filter { it.versionCode != null }
                latest = UpdateChecker.latest(all, installed)
                status = if (latest == null) "up to date" else "update available"
            } catch (e: Exception) {
                status = e.message ?: "check failed"
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { check() }

    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        GlassBox(Modifier.widthIn(max = 640.dp).fillMaxHeight()) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassAction("back") { onBack() }
                    val pending = latest
                    GlassAction(
                        when {
                            busy -> "checking..."
                            pending != null -> "install"
                            else -> "check"
                        },
                        enabled = !busy,
                    ) {
                        if (pending != null) install(pending) else check()
                    }
                    AnimatedContent(targetState = status, label = "status") { text ->
                        if (text.isNotEmpty()) Text(text, color = Muted, fontSize = 11.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Text("v${UpdateChecker.installedVersionName(context)}", color = Muted, fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(releases) { r ->
                        val code = r.versionCode
                        val newer = code != null && code > installed
                        Text(
                            "${r.tag}  ${code ?: ""}",
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            color = if (newer) TextMain else Faint,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
