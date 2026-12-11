package com.librehost.app

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.util.Collections
import java.util.LinkedList

object ServerManager {
    private const val API = "https://fill.papermc.io/v3/projects/paper"

    @Volatile var status = "stopped"          // stopped | starting | running | stopping
    @Volatile var versions: List<String> = emptyList()
    @Volatile var versionsError: String? = null
    @Volatile var loadingVersions = false
    @Volatile var dlBusy = false
    @Volatile var dlProgress = -1
    @Volatile var dlError: String? = null
    @Volatile var ramMb = 1024
    @Volatile private var proc: Process? = null
    @Volatile private var writer: OutputStreamWriter? = null

    private val lines = LinkedList<String>()
    private val ansi = Regex("\u001B\\[[0-9;?]*[A-Za-z]")

    fun log(l: String) {
        val c = ansi.replace(l, "").replace("\r", "")
        synchronized(lines) {
            lines.addLast(c)
            while (lines.size > 500) lines.removeFirst()
        }
    }

    fun dir(ctx: Context) = File(RuntimeInstaller.rootfs(ctx), "root/servers/main")
    private fun jar(ctx: Context) = File(dir(ctx), "paper.jar")
    private fun eulaOk(ctx: Context): Boolean {
        val f = File(dir(ctx), "eula.txt")
        return f.exists() && f.readText().contains("eula=true")
    }

    fun setEula(ctx: Context, v: Boolean) {
        dir(ctx).mkdirs()
        File(dir(ctx), "eula.txt").writeText("eula=$v\n")
    }

    // ------------------------------------------------------------ versiones
    fun loadVersions() {
        if (loadingVersions) return
        loadingVersions = true
        versionsError = null
        Thread {
            try {
                val j = JSONObject(RuntimeInstaller.httpText(API))
                val vs = j.getJSONObject("versions")
                val out = ArrayList<String>()
                val it = vs.keys()
                while (it.hasNext()) {
                    val arr = vs.getJSONArray(it.next())
                    for (i in 0 until arr.length()) out.add(arr.getString(i))
                }
                versions = out.take(15)
            } catch (e: Exception) {
                versionsError = e.message ?: e.toString()
            } finally {
                loadingVersions = false
            }
        }.start()
    }

    fun download(ctx: Context, version: String) {
        if (dlBusy || status != "stopped") return
        dlBusy = true; dlError = null; dlProgress = 0
        Thread {
            try {
                if (!Regex("^[0-9A-Za-z.\\-]+$").matches(version)) throw IllegalStateException("Versión inválida")
                val builds = JSONArray(RuntimeInstaller.httpText("$API/versions/$version/builds"))
                var found: JSONObject? = null
                for (i in 0 until builds.length()) {
                    val b = builds.getJSONObject(i)
                    if (b.optString("channel") == "STABLE") {
                        found = b.getJSONObject("downloads").getJSONObject("server:default")
                        break
                    }
                }
                val dl = found ?: throw IllegalStateException("No hay build estable de Paper para $version")
                val sha = dl.optJSONObject("checksums")?.optString("sha256")
                dir(ctx).mkdirs()
                val part = File(dir(ctx), "paper.jar.part")
                val c = RuntimeInstaller.open(dl.getString("url"))
                val total = c.contentLengthLong
                val md = MessageDigest.getInstance("SHA-256")
                c.inputStream.use { ins ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var read = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); md.update(buf, 0, n); read += n
                            if (total > 0) dlProgress = (read * 100 / total).toInt()
                        }
                    }
                }
                c.disconnect()
                val got = md.digest().joinToString("") { "%02x".format(it) }
                if (!sha.isNullOrEmpty() && !got.equals(sha, ignoreCase = true)) {
                    part.delete()
                    throw IllegalStateException("Checksum incorrecto, descarga descartada")
                }
                jar(ctx).delete()
                part.renameTo(jar(ctx))
                File(dir(ctx), "version.txt").writeText(version)
                log("[LibreHost] Paper $version descargado")
            } catch (e: Exception) {
                dlError = e.message ?: e.toString()
            } finally {
                dlBusy = false; dlProgress = -1
            }
        }.start()
    }

    // ------------------------------------------------------------- proceso
    fun start(ctx: Context, ram: Int) {
        if (status != "stopped") return
        if (!jar(ctx).exists()) { log("[LibreHost] Falta paper.jar: descarga una versión primero"); return }
        if (!eulaOk(ctx)) { log("[LibreHost] Debes aceptar el EULA de Minecraft"); return }
        ramMb = ram.coerceIn(256, 8192)
        status = "starting"
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, ServerService::class.java))
        } catch (e: Exception) {
            status = "stopped"
            log("[LibreHost] No se pudo iniciar el servicio: ${e.message}")
        }
    }

    /** Se ejecuta dentro de ServerService (hilo propio). */
    fun runProcess(ctx: Context) {
        try {
            val script = "cd /root/servers/main && exec java \$(cat /root/.jvmflags 2>/dev/null) " +
                "-Xms256M -Xmx${ramMb}M -jar paper.jar nogui"
            log("[LibreHost] Iniciando con ${ramMb} MB de RAM…")
            val p = RuntimeInstaller.prootBuilder(ctx, script).start()
            proc = p
            writer = OutputStreamWriter(p.outputStream)
            val done = Regex("Done \\([\\d.,]+s\\)!")
            BufferedReader(InputStreamReader(p.inputStream)).forEachLine { l ->
                log(l)
                if (status == "starting" && done.containsMatchIn(l)) status = "running"
            }
            val code = p.waitFor()
            log("[LibreHost] Servidor detenido (código $code)")
        } catch (e: Exception) {
            log("[LibreHost] Error: ${e.message}")
        } finally {
            status = "stopped"; proc = null; writer = null
        }
    }

    fun command(c: String) {
        val w = writer ?: return
        Thread {
            try { synchronized(w) { w.write(c + "\n"); w.flush() } } catch (_: Exception) {}
        }.start()
    }

    fun stop() {
        if (status != "running" && status != "starting") return
        status = "stopping"
        command("stop")
        val p = proc
        Thread {
            try { Thread.sleep(90000) } catch (_: Exception) {}
            if (p != null && p === proc) p.destroy()
        }.start()
    }

    fun kill() { proc?.destroy() }

    // --------------------------------------------------------------- estado
    private fun lanIp(ctx: Context): String {
        try {
            for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in Collections.list(ni.inetAddresses)) {
                    if (a is Inet4Address && !a.isLoopbackAddress) return a.hostAddress ?: ""
                }
            }
        } catch (_: Exception) {}
        try {
            @Suppress("DEPRECATION")
            val ip = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo.ipAddress
            if (ip != 0) return "${ip and 255}.${ip shr 8 and 255}.${ip shr 16 and 255}.${ip shr 24 and 255}"
        } catch (_: Exception) {}
        return ""
    }

    fun toJson(ctx: Context): String {
        val o = JSONObject()
        o.put("status", status)
        o.put("ramMb", ramMb)
        o.put("hasJar", jar(ctx).exists())
        val vf = File(dir(ctx), "version.txt")
        o.put("version", if (vf.exists()) vf.readText().trim() else "")
        o.put("eula", eulaOk(ctx))
        o.put("lan", lanIp(ctx))
        o.put("versions", JSONArray(versions))
        o.put("versionsError", versionsError ?: JSONObject.NULL)
        o.put("loadingVersions", loadingVersions)
        o.put("dlBusy", dlBusy)
        o.put("dlProgress", dlProgress)
        o.put("dlError", dlError ?: JSONObject.NULL)
        val l = JSONArray()
        synchronized(lines) { lines.takeLast(200).forEach { l.put(it) } }
        o.put("log", l)
        return o.toString()
    }
}
