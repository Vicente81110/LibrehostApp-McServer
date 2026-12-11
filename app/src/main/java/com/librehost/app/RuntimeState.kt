package com.librehost.app

import android.content.Context
import android.os.Build
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import java.util.LinkedList

object RuntimeState {
    class Step(val id: String, val label: String) {
        @Volatile var status = "pending"   // pending | running | done | error
        @Volatile var progress = -1        // -1 = indeterminado
    }

    val steps = listOf(
        Step("engine", "Verificar motor PRoot"),
        Step("download", "Descargar Ubuntu 24.04"),
        Step("extract", "Extraer sistema"),
        Step("config", "Configurar sistema"),
        Step("java", "Instalar Java 21"),
        Step("verify", "Verificar Java")
    )

    private val lines = LinkedList<String>()
    @Volatile var running = false
    @Volatile var done = false
    @Volatile var error: String? = null
    @Volatile var compat = false

    fun log(line: String) {
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > 400) lines.removeFirst()
        }
    }

    fun fullLog(): String = synchronized(lines) { lines.joinToString("\n") }

    fun refreshFromDisk(ctx: Context) {
        if (running || done || error != null) return
        if (File(RuntimeInstaller.base(ctx), ".verified").exists()) {
            steps.forEach { it.status = "done"; it.progress = 100 }
            done = true
        }
    }

    fun step(id: String): Step = steps.first { it.id == id }

    fun toJson(): String {
        val o = JSONObject()
        o.put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "?")
        o.put("running", running)
        o.put("done", done)
        o.put("error", error ?: JSONObject.NULL)
        o.put("compat", compat)
        val a = JSONArray()
        for (s in steps) {
            a.put(JSONObject().put("id", s.id).put("label", s.label).put("status", s.status).put("progress", s.progress))
        }
        o.put("steps", a)
        val l = JSONArray()
        synchronized(lines) { lines.takeLast(150).forEach { l.put(it) } }
        o.put("log", l)
        return o.toString()
    }
}
