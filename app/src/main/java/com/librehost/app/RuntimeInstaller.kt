package com.librehost.app

import android.content.Context
import android.os.Build
import android.system.Os
import android.system.OsConstants
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object RuntimeInstaller {
    private const val UBUNTU_DIR = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/"
    private const val PATH_IN = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    fun base(ctx: Context) = File(ctx.filesDir, "runtime")
    fun rootfs(ctx: Context) = File(base(ctx), "ubuntu")

    // ---------------------------------------------------------------- flujo
    fun run(ctx: Context) {
        val s = RuntimeState
        s.error = null
        s.done = false
        try {
            step("engine") { checkEngine(ctx) }
            if (!File(base(ctx), ".extracted").exists()) {
                step("download") { download(ctx) }
                step("extract") { extract(ctx) }
            } else {
                skip("download"); skip("extract")
            }
            step("config") { configure(ctx) }
            if (!File(base(ctx), ".java_ok").exists()) {
                step("java") { installJava(ctx) }
            } else skip("java")
            step("verify") { verify(ctx) }
            s.done = true
            s.log("=== Etapa 1 completada ===")
        } catch (e: Exception) {
            s.error = e.message ?: e.toString()
            s.log("ERROR: ${s.error}")
        } finally {
            s.running = false
        }
    }

    fun reset(ctx: Context) {
        rmrf(base(ctx))
        RuntimeState.steps.forEach { it.status = "pending"; it.progress = -1 }
        RuntimeState.done = false
        RuntimeState.error = null
        RuntimeState.log("Instalación borrada.")
    }

    private fun step(id: String, block: () -> Unit) {
        val st = RuntimeState.step(id)
        st.status = "running"; st.progress = -1
        RuntimeState.log("--- ${st.label} ---")
        try {
            block()
            st.status = "done"; st.progress = 100
        } catch (e: Exception) {
            st.status = "error"
            throw e
        }
    }

    private fun skip(id: String) {
        val st = RuntimeState.step(id)
        st.status = "done"; st.progress = 100
    }

    // --------------------------------------------------------------- pasos
    private fun checkEngine(ctx: Context) {
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            throw IllegalStateException("Este móvil no es arm64 (${Build.SUPPORTED_ABIS.joinToString()}). Por ahora solo se soporta arm64.")
        }
        val nl = ctx.applicationInfo.nativeLibraryDir
        val proot = File(nl, "libproot.so")
        val loader = File(nl, "libproot-loader.so")
        RuntimeState.log("nativeLibraryDir: $nl")
        if (!proot.exists() || !loader.exists()) {
            throw IllegalStateException("Faltan libproot.so o libproot-loader.so dentro del APK (revisa el paso 'Obtener PRoot' del build).")
        }
        proot.setExecutable(true, false)
        loader.setExecutable(true, false)
        try {
            val p = ProcessBuilder(proot.path, "--version").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            val code = p.waitFor()
            RuntimeState.log("proot --version (código $code): ${out.take(200)}")
        } catch (e: Exception) {
            throw IllegalStateException("No se pudo ejecutar PRoot: ${e.message}")
        }
    }

    private fun download(ctx: Context) {
        val dir = File(base(ctx), "dl").apply { mkdirs() }
        val listing = httpText(UBUNTU_DIR)
        val rx = Regex("ubuntu-base-24\\.04(?:\\.(\\d+))?-base-arm64\\.tar\\.gz")
        val name = rx.findAll(listing).map { it.value }.distinct()
            .maxByOrNull { rx.matchEntire(it)!!.groupValues[1].ifEmpty { "0" }.toInt() }
            ?: throw IllegalStateException("No se encontró la imagen de Ubuntu en el servidor")
        RuntimeState.log("Imagen: $name")
        val sums = httpText(UBUNTU_DIR + "SHA256SUMS")
        val expected = sums.lineSequence().firstOrNull { it.contains(name) }
            ?.trim()?.split(Regex("\\s+"))?.firstOrNull()

        val part = File(dir, "ubuntu.tar.gz.part")
        val target = File(dir, "ubuntu.tar.gz")
        val c = open(UBUNTU_DIR + name)
        val total = c.contentLengthLong
        val md = MessageDigest.getInstance("SHA-256")
        c.inputStream.use { ins ->
            FileOutputStream(part).use { out ->
                val buf = ByteArray(64 * 1024)
                var read = 0L
                var last = -1
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    md.update(buf, 0, n)
                    read += n
                    if (total > 0) {
                        val p = (read * 100 / total).toInt()
                        if (p != last) { last = p; RuntimeState.step("download").progress = p }
                    }
                }
            }
        }
        c.disconnect()
        val got = md.digest().joinToString("") { "%02x".format(it) }
        if (expected != null && !got.equals(expected, ignoreCase = true)) {
            part.delete()
            throw IllegalStateException("Checksum incorrecto, descarga descartada")
        }
        RuntimeState.log("Descarga verificada (${part.length() / 1024 / 1024} MB)")
        target.delete()
        part.renameTo(target)
    }

    private class CountIn(i: InputStream) : FilterInputStream(i) {
        @Volatile var n = 0L
        override fun read(): Int { val r = super.read(); if (r >= 0) n++; return r }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val r = super.read(b, off, len); if (r > 0) n += r; return r
        }
    }

    private fun extract(ctx: Context) {
        val root = rootfs(ctx)
        rmrf(root)
        root.mkdirs()
        val tar = File(File(base(ctx), "dl"), "ubuntu.tar.gz")
        val total = tar.length().coerceAtLeast(1)
        val counter = CountIn(FileInputStream(tar))
        var last = -1
        var files = 0
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(counter))).use { tin ->
            while (true) {
                val e = tin.nextTarEntry ?: break
                val name = e.name.removePrefix("./").trimEnd('/')
                if (name.isEmpty() || name.split('/').any { it == ".." }) continue
                val out = File(root, name)
                val mode = e.mode and 0xFFF
                when {
                    e.isDirectory -> {
                        out.mkdirs()
                        chmod(out, mode or 0x1C0)
                    }
                    e.isSymbolicLink -> {
                        out.parentFile?.mkdirs()
                        rmrf(out)
                        Os.symlink(e.linkName, out.path)
                    }
                    e.isLink -> {
                        out.parentFile?.mkdirs()
                        val src = File(root, e.linkName.removePrefix("./"))
                        rmrf(out)
                        src.copyTo(out, overwrite = true)
                        chmod(out, mode or 0x180)
                    }
                    e.isFile -> {
                        out.parentFile?.mkdirs()
                        rmrf(out)
                        FileOutputStream(out).use { o -> tin.copyTo(o) }
                        chmod(out, mode or 0x180)
                        files++
                    }
                    else -> { /* dispositivos / fifos: se ignoran */ }
                }
                val p = (counter.n * 100 / total).toInt()
                if (p != last) { last = p; RuntimeState.step("extract").progress = p }
            }
        }
        RuntimeState.log("Extraídos $files archivos")
        File(File(base(ctx), "dl"), "ubuntu.tar.gz").delete()
        File(base(ctx), ".extracted").writeText("ok")
    }

    private fun configure(ctx: Context) {
        val r = rootfs(ctx)
        fun w(path: String, text: String, mode: Int = 0x1A4) {   // 0644
            val f = File(r, path)
            f.parentFile?.mkdirs()
            rmrf(f)
            f.writeText(text)
            chmod(f, mode)
        }
        w("etc/resolv.conf", "nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        w("etc/hosts", "127.0.0.1 localhost\n::1 localhost\n")
        w(
            "etc/apt/apt.conf.d/99librehost",
            "APT::Sandbox::User \"root\";\n" +
                "APT::Install-Recommends \"false\";\n" +
                "APT::Get::Assume-Yes \"true\";\n" +
                "Acquire::Languages \"none\";\n" +
                "Dpkg::Use-Pty \"0\";\n"
        )
        w("usr/sbin/policy-rc.d", "#!/bin/sh\nexit 101\n", 0x1ED)   // 0755
        File(r, "tmp").mkdirs(); chmod(File(r, "tmp"), 0x3FF)       // 1777
        File(r, "var/tmp").mkdirs(); chmod(File(r, "var/tmp"), 0x3FF)
        File(r, "root").mkdirs()
        RuntimeState.log("Configuración escrita")
    }

    private fun installJava(ctx: Context) {
        val code = runInProot(
            ctx,
            "set -e; apt-get update; " +
                "apt-get install -y --no-install-recommends ca-certificates openjdk-21-jre-headless; " +
                "echo '=== Java instalado ==='"
        )
        if (code != 0) throw IllegalStateException("La instalación de Java falló (código $code). Mira el registro.")
        File(base(ctx), ".java_ok").writeText("ok")
    }

    private fun verify(ctx: Context) {
        val code = runInProot(
            ctx,
            "if java -version >/dev/null 2>&1; then : > /root/.jvmflags; echo 'Java OK (flags por defecto)'; java -version 2>&1; " +
                "elif java -Xshare:off -XX:-UseContainerSupport -version >/dev/null 2>&1; then " +
                "echo '-Xshare:off -XX:-UseContainerSupport' > /root/.jvmflags; echo 'Java OK (flags de compatibilidad)'; " +
                "java -Xshare:off -XX:-UseContainerSupport -version 2>&1; " +
                "else echo 'Java no arranca'; exit 1; fi; " +
                "echo '--- memoria ---'; head -2 /proc/meminfo"
        )
        if (code != 0) throw IllegalStateException("Java no arrancó dentro del contenedor (código $code).")
        File(base(ctx), ".verified").writeText("ok")
    }

    // ------------------------------------------------------------- PRoot
    fun prootBuilder(ctx: Context, script: String): ProcessBuilder {
        val nl = ctx.applicationInfo.nativeLibraryDir
        val tmp = File(ctx.cacheDir, "proot-tmp").apply { mkdirs() }
        val cmd = listOf(
            "$nl/libproot.so", "-0", "--link2symlink", "--kill-on-exit",
            "-r", rootfs(ctx).path,
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-w", "/root",
            "/usr/bin/env", "-i",
            "HOME=/root", "LANG=C.UTF-8", "TERM=xterm", "TMPDIR=/tmp",
            "PATH=$PATH_IN", "DEBIAN_FRONTEND=noninteractive",
            "/bin/bash", "-c", script
        )
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(true)
        pb.environment()["PROOT_LOADER"] = "$nl/libproot-loader.so"
        pb.environment()["PROOT_TMP_DIR"] = tmp.path
        if (RuntimeState.compat) pb.environment()["PROOT_NO_SECCOMP"] = "1"
        return pb
    }

    fun runInProot(ctx: Context, script: String): Int {
        val p = prootBuilder(ctx, script).start()
        BufferedReader(InputStreamReader(p.inputStream)).forEachLine { RuntimeState.log(it) }
        return p.waitFor()
    }

    // ------------------------------------------------------------ utilidades
    fun open(url: String): HttpURLConnection {
        var u = url
        for (i in 0 until 6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "LibreHost/2.0 (https://github.com/Vicente81110/LibrehostApp-McServer)")
            val code = c.responseCode
            if (code in 300..399) {
                u = URL(URL(u), c.getHeaderField("Location")).toString()
                c.disconnect()
                continue
            }
            if (code != 200) throw IllegalStateException("HTTP $code en $u")
            return c
        }
        throw IllegalStateException("Demasiadas redirecciones")
    }

    fun httpText(url: String): String {
        val c = open(url)
        return try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    private fun chmod(f: File, mode: Int) {
        try { Os.chmod(f.path, mode) } catch (_: Exception) {}
    }

    /** Borra sin seguir enlaces simbólicos. */
    fun rmrf(f: File) {
        val st = try { Os.lstat(f.path) } catch (_: Exception) { return }
        if (OsConstants.S_ISDIR(st.st_mode)) {
            chmod(f, 0x1C0)
            f.listFiles()?.forEach { rmrf(it) }
        }
        f.delete()
    }
}
