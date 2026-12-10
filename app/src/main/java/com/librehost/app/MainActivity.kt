package com.librehost.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

const val PANEL = "http://127.0.0.1:8080"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

suspend fun panelUp(): Boolean = withContext(Dispatchers.IO) {
    try {
        val c = URL(PANEL).openConnection() as HttpURLConnection
        c.connectTimeout = 800; c.readTimeout = 800
        c.responseCode; c.disconnect(); true
    } catch (e: Exception) { false }
}

suspend fun api(method: String, path: String, body: String? = null): String? = withContext(Dispatchers.IO) {
    try {
        val c = URL(PANEL + path).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 1500; c.readTimeout = 3000
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val r = c.inputStream.bufferedReader().readText(); c.disconnect(); r
    } catch (e: Exception) { null }
}

fun copyText(c: Context, t: String) {
    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .setPrimaryClip(ClipData.newPlainText("lh", t))
}

fun clean(s: String) = s.trim().filter { it.isLetterOrDigit() || it in "._-" }

fun openUrl(c: Context, u: String) =
    c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

@Composable
fun Step(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lh", 0) }
    var secret by remember { mutableStateOf(prefs.getString("secret", "") ?: "") }
    var domain by remember { mutableStateOf(prefs.getString("domain", "") ?: "") }
    var up by remember { mutableStateOf(false) }
    var st by remember { mutableStateOf<JSONObject?>(null) }
    var auto by remember { mutableStateOf(true) }
    var autoR by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    var showPanel by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var hasPerm by remember { mutableStateOf(Termux.granted(ctx)) }
    var hasTermux by remember { mutableStateOf(Termux.installed(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPerm = it }

    LaunchedEffect(Unit) {
        while (true) {
            val s = api("GET", "/api/settings")
            up = s != null
            st = s?.let { try { JSONObject(it) } catch (e: Exception) { null } }
            st?.let { auto = it.optBoolean("autoTunnel", true); autoR = it.optBoolean("autoRestart", true) }
            hasTermux = Termux.installed(ctx); hasPerm = Termux.granted(ctx)
            delay(2000)
        }
    }

    fun run(script: String, visible: Boolean, ok: String) {
        msg = Termux.run(ctx, script, visible)?.let { "Error: $it (¿activaste el paso 2?)" } ?: ok
    }

    if (showPanel) {
        BackHandler { showPanel = false }
        AndroidView(
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = WebViewClient()
                    loadUrl(PANEL)
                }
            }
        )
        return
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("LibreHost", style = MaterialTheme.typography.headlineMedium)
        Text(if (up) "● Panel activo" else "○ Panel apagado")
        if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary)

        Step("1. Instalar Termux (F-Droid)") {
            Text(if (hasTermux) "Termux instalado ✓" else "Termux no está instalado.")
            if (!hasTermux) Button(onClick = { openUrl(ctx, "https://f-droid.org/packages/com.termux/") }) { Text("Descargar Termux") }
        }

        Step("2. Dar permiso (solo una vez)") {
            Text("Abre Termux, pega este comando y pulsa Enter. Luego concede el permiso.")
            Button(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("cmd", Termux.ALLOW_CMD))
                msg = "Comando copiado"
            }) { Text("Copiar comando") }
            OutlinedButton(onClick = {
                ctx.packageManager.getLaunchIntentForPackage("com.termux")?.let { ctx.startActivity(it) }
            }) { Text("Abrir Termux") }
            Button(onClick = { permLauncher.launch(Termux.PERM) }, enabled = !hasPerm) {
                Text(if (hasPerm) "Permiso concedido ✓" else "Conceder permiso")
            }
        }

        Step("3. Instalar todo (tarda varios minutos)") {
            Text("Se abrirá Termux mostrando el progreso. Cuando diga LISTO, vuelve aquí.")
            Button(onClick = { run(Termux.SETUP, true, "Instalando…") }, enabled = hasPerm) { Text("Instalar") }
        }

        Step("4. Playit.gg") {
            Text("Crea un agente en playit.gg, un túnel Minecraft Java hacia 127.0.0.1:25565, y copia su Secret Key y el dominio.")
            OutlinedButton(onClick = { openUrl(ctx, "https://playit.gg") }) { Text("Abrir playit.gg") }
            OutlinedTextField(secret, { secret = it }, label = { Text("Secret Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(domain, { domain = it }, label = { Text("Dominio (xxxx.tun.ply.gg)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                secret = clean(secret); domain = clean(domain)
                prefs.edit().putString("secret", secret).putString("domain", domain).apply()
                if (up) scope.launch {
                    val b = JSONObject().put("playitSecret", secret).put("tunnelDomain", domain).toString()
                    msg = if (api("POST", "/api/settings", b) != null) "Configuración guardada" else "Error al guardar"
                } else run(Termux.configScript(secret, domain), false, "Configuración guardada")
            }, enabled = hasPerm && secret.isNotEmpty() && domain.isNotEmpty()) { Text("Guardar") }
        }

        Step("5. Servidor") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { run(Termux.START, false, "Iniciando panel…") }, enabled = hasPerm && !up) { Text("Iniciar") }
                OutlinedButton(onClick = { run(Termux.STOP, false, "Panel detenido") }, enabled = hasPerm && up) { Text("Detener") }
            }
            Button(onClick = { showPanel = true }, enabled = up) { Text("Abrir panel") }
            st?.let { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Túnel automático al iniciar", Modifier.weight(1f))
                    Switch(checked = auto, onCheckedChange = { v ->
                        auto = v
                        scope.launch { api("POST", "/api/settings", JSONObject().put("autoTunnel", v).toString()) }
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Reiniciar si se cae", Modifier.weight(1f))
                    Switch(checked = autoR, onCheckedChange = { v ->
                        autoR = v
                        scope.launch { api("POST", "/api/settings", JSONObject().put("autoRestart", v).toString()) }
                    })
                }
                val lan = s.optString("localIP") + ":" + s.optInt("port", 25565)
                val dom = s.optString("tunnelDomain")
                Text("Túnel: " + if (s.optBoolean("playitRunning")) "activo" else "apagado", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { copyText(ctx, lan); msg = "Copiado: $lan" }) { Text("Copiar LAN  $lan") }
                if (dom.isNotEmpty()) OutlinedButton(onClick = { copyText(ctx, dom); msg = "Copiado: $dom" }) { Text("Copiar remota  $dom") }
            }
            Text("Antes de detener, apaga el servidor de Minecraft desde el panel. Desactiva la optimización de batería para Termux y para esta app.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
