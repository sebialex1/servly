package com.sebialex.servly

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sebialex.servly.update.Release
import com.sebialex.servly.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TextMain = Color(0xFFDADADA)
private val Muted = Color(0xFF8A8A8E)
private val Faint = Color(0xFF55555A)
private val Pill = Color(0xFF1C1C20)
private val PillPressed = Color(0xFF2C2C32)

enum class Screen { Setup, Server, Update }

class ServlyState(context: Context) {
    private val app = context.applicationContext as ServlyApp
    val prefs = app.prefs
    val controller = app.controller
    var screen by mutableStateOf(if (prefs.configured) Screen.Server else Screen.Setup)

    init {
        if (prefs.configured) controller.start()
    }
}

@Composable
fun ServlyRoot() {
    val context = LocalContext.current
    val state = remember { ServlyState(context) }
    ServlyTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            AnimatedContent(
                targetState = state.screen,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInHorizontally { it / 24 }) togetherWith
                        (fadeOut(tween(140)) + slideOutHorizontally { -it / 24 })
                },
                label = "screen",
            ) { screen ->
                when (screen) {
                    Screen.Setup -> SetupScreen(state) { state.screen = Screen.Server }
                    Screen.Server -> ServerScreen(state)
                    Screen.Update -> UpdateScreen(state)
                }
            }
        }
    }
}

@Composable
private fun Action(label: String, enabled: Boolean = true, emphasized: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val background by animateColorAsState(
        when {
            !enabled -> Color.Transparent
            pressed -> PillPressed
            emphasized -> Color(0xFF2E2E34)
            else -> Pill
        },
        tween(120),
        label = "action-bg",
    )
    val foreground by animateColorAsState(if (enabled) TextMain else Faint, tween(120), label = "action-fg")
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(90), label = "action-scale")
    Text(
        label,
        color = foreground,
        fontSize = 12.sp,
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val background by animateColorAsState(if (selected) Pill else Color.Transparent, tween(160), label = "choice-bg")
    val foreground by animateColorAsState(if (selected) TextMain else Faint, tween(160), label = "choice-fg")
    Text(
        label,
        color = foreground,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun SetupScreen(state: ServlyState, onStart: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var tunnel by remember { mutableStateOf(state.prefs.tunnel) }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("servly", style = MaterialTheme.typography.titleLarge, color = TextMain)
        Spacer(Modifier.height(6.dp))
        Text("linux on your phone, reachable by agents.", color = Muted)
        Spacer(Modifier.height(32.dp))
        Text("access", color = Faint, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("cloudflare tunnel", tunnel) { tunnel = true }
            Choice("local ip", !tunnel) { tunnel = false }
        }
        Spacer(Modifier.height(28.dp))
        Text("key", color = Faint, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val key = state.prefs.apiKey
            Text(key.take(8) + "..." + key.takeLast(4), color = TextMain)
            Spacer(Modifier.width(12.dp))
            Action("copy") { clipboard.setText(AnnotatedString(key)) }
        }
        Spacer(Modifier.height(36.dp))
        Action("start", emphasized = true) {
            state.prefs.tunnel = tunnel
            state.prefs.configured = true
            state.controller.start()
            onStart()
        }
    }
}

@Composable
private fun ServerScreen(state: ServlyState) {
    val controller = state.controller
    val clipboard = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(controller.lines.size) {
        if (controller.lines.isNotEmpty()) listState.animateScrollToItem(controller.lines.lastIndex)
    }
    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1.2f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("commands", color = Faint, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Action("copy log") { clipboard.setText(AnnotatedString(controller.lines.joinToString("\n"))) }
                Spacer(Modifier.width(8.dp))
                Action("clear") { controller.clear() }
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f), state = listState) {
                items(controller.lines) { line ->
                    Text(line, color = TextMain, fontSize = 12.sp)
                }
            }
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
                Spacer(Modifier.width(8.dp))
                Action("run") {
                    controller.run(input)
                    input = ""
                }
            }
        }
        Column(Modifier.weight(0.8f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val alive = controller.tunnelAlive.value
                val color by animateColorAsState(if (alive == false) Faint else TextMain, tween(200), label = "endpoint")
                Text(
                    controller.endpoint.value.ifEmpty { "not running" } + if (alive == false) "  offline" else "",
                    modifier = Modifier.weight(1f),
                    color = color,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Action("copy prompt") { clipboard.setText(AnnotatedString(controller.agentPrompt())) }
            }
            Spacer(Modifier.height(16.dp))
            Text("processes", color = Faint, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(controller.processes) { p ->
                    Text(
                        "${p.id}  ${if (p.alive) "run" else "end"}  ${p.command}",
                        color = if (p.alive) TextMain else Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(if (controller.running.value) "stop" else "start") {
                    if (controller.running.value) controller.stop() else controller.start()
                }
                Action("update") { state.screen = Screen.Update }
            }
        }
    }
}

@Composable
private fun UpdateScreen(state: ServlyState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed = remember { UpdateChecker.installedVersionCode(context) }
    var releases by remember { mutableStateOf<List<Release>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action("back") { state.screen = Screen.Server }
            Spacer(Modifier.width(16.dp))
            Text("update", color = Faint, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text("v${UpdateChecker.installedVersionName(context)}", color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action(if (busy) "checking..." else "check", enabled = !busy) {
                scope.launch {
                    busy = true
                    status = ""
                    try {
                        val all = withContext(Dispatchers.IO) { UpdateChecker.fetchReleases() }
                        releases = all.filter { it.versionCode != null }
                        status = if (UpdateChecker.latest(all, installed) == null) "up to date" else "update available"
                    } catch (e: Exception) {
                        status = e.message ?: "check failed"
                    }
                    busy = false
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(status, color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(releases) { r ->
                val code = r.versionCode
                val newer = code != null && code > installed
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${r.tag}  ${code ?: ""}",
                        modifier = Modifier.weight(1f),
                        color = if (newer) TextMain else Faint,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (newer && r.apkUrl != null) {
                        Action("install", enabled = !busy) {
                            scope.launch {
                                busy = true
                                try {
                                    val file = withContext(Dispatchers.IO) { UpdateChecker.download(context, r) }
                                    UpdateChecker.install(context, file)
                                } catch (e: Exception) {
                                    status = e.message ?: "download failed"
                                }
                                busy = false
                            }
                        }
                    }
                }
            }
        }
    }
}
