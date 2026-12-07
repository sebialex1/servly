package com.sebialex.servly

import android.content.Context
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
            when (state.screen) {
                Screen.Setup -> SetupScreen(state) { state.screen = Screen.Server }
                Screen.Server -> ServerScreen(state)
                Screen.Update -> UpdateScreen(state)
            }
        }
    }
}

@Composable
private fun Action(label: String, onClick: () -> Unit) {
    Text(label, color = TextMain, modifier = Modifier.clickable { onClick() })
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) TextMain else Faint,
        modifier = Modifier.clickable { onClick() },
    )
}

@Composable
private fun SetupScreen(state: ServlyState, onStart: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var tunnel by remember { mutableStateOf(state.prefs.tunnel) }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("servly", style = MaterialTheme.typography.titleLarge, color = TextMain)
        Spacer(Modifier.height(8.dp))
        Text("linux on your phone, reachable by agents.", color = Muted)
        Spacer(Modifier.height(28.dp))
        Text("access", color = Faint, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Choice("cloudflare tunnel", tunnel) { tunnel = true }
            Choice("local ip", !tunnel) { tunnel = false }
        }
        Spacer(Modifier.height(28.dp))
        Text("key", color = Faint, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val key = state.prefs.apiKey
            Text(key.take(8) + "..." + key.takeLast(4), color = TextMain)
            Spacer(Modifier.width(16.dp))
            Action("copy") { clipboard.setText(AnnotatedString(key)) }
        }
        Spacer(Modifier.height(36.dp))
        Action("start") {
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
    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1.2f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("commands", color = Faint, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Action("copy log") { clipboard.setText(AnnotatedString(controller.lines.joinToString("\n"))) }
                Spacer(Modifier.width(16.dp))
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
                Spacer(Modifier.width(12.dp))
                Action("run") {
                    controller.run(input)
                    input = ""
                }
            }
        }
        Column(Modifier.weight(0.8f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    controller.endpoint.value.ifEmpty { "not running" },
                    modifier = Modifier.weight(1f),
                    color = TextMain,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(12.dp))
                Action("copy prompt") { clipboard.setText(AnnotatedString(controller.agentPrompt())) }
            }
            Spacer(Modifier.height(16.dp))
            Text("processes", color = Faint, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(controller.processes) { p ->
                    Text(
                        "${p.id}  ${if (p.alive) "run" else "end"}  ${p.command}",
                        color = TextMain,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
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
    var releases by remember { mutableStateOf<List<Release>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action("back") { state.screen = Screen.Server }
            Spacer(Modifier.width(24.dp))
            Text("update", color = Faint, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text("v${UpdateChecker.installedVersionName(context)}", color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(16.dp))
        Action(if (busy) "checking..." else "check") {
            if (busy) return@Action
            scope.launch {
                busy = true
                status = ""
                try {
                    val (all, installed) = withContext(Dispatchers.IO) {
                        UpdateChecker.fetchReleases() to UpdateChecker.installedVersionCode(context)
                    }
                    releases = all.filter { it.versionCode != null }
                    status = if (UpdateChecker.latest(all, installed) == null) "up to date" else "update available"
                } catch (e: Exception) {
                    status = e.message ?: "check failed"
                }
                busy = false
            }
        }
        Text(status, color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(releases) { r ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${r.tag}  ${r.versionCode ?: ""}",
                        modifier = Modifier.weight(1f),
                        color = TextMain,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (r.apkUrl != null) {
                        Action("install") {
                            if (busy) return@Action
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
