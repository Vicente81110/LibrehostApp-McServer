package com.librehost.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

object Termux {
    const val PERM = "com.termux.permission.RUN_COMMAND"
    private const val BASH = "/data/data/com.termux/files/usr/bin/bash"
    private const val HOME = "/data/data/com.termux/files/home"

    // Comando que el usuario pega UNA sola vez en Termux
    const val ALLOW_CMD =
        "mkdir -p ~/.termux && (grep -q '^allow-external-apps' ~/.termux/termux.properties 2>/dev/null || " +
            "echo 'allow-external-apps=true' >> ~/.termux/termux.properties); termux-reload-settings"

    const val SETUP = """
export DEBIAN_FRONTEND=noninteractive
pkg update -y && pkg install -y git nodejs openjdk-21 curl zip unzip proot || { echo ERROR; exit 1; }
cd ~ && curl -L https://github.com/playit-cloud/playit-agent/releases/latest/download/playit-linux-aarch64 -o playit-linux-aarch64 && chmod +x playit-linux-aarch64
if [ -d ~/Librehost-McServer ]; then cd ~/Librehost-McServer && git pull; else git clone https://github.com/Vicente81110/Librehost-McServer.git ~/Librehost-McServer && cd ~/Librehost-McServer; fi
npm install
[ -f config.json ] || cp config.example.json config.json
echo; echo "=== LISTO: vuelve a la app LibreHost ==="
"""

    const val START = """
termux-wake-lock
pkill -f server.js 2>/dev/null
cd ~/Librehost-McServer && nohup npm start > ~/librehost.log 2>&1 &
"""

    const val STOP = "pkill -f server.js; termux-wake-unlock"

    fun configScript(secret: String, domain: String) = """
cd ~/Librehost-McServer || exit 1
[ -f config.json ] || cp config.example.json config.json
S='$secret' D='$domain' node -e "const fs=require('fs');const c=JSON.parse(fs.readFileSync('config.json','utf8'));c.playitSecret=process.env.S;c.tunnelDomain=process.env.D;fs.writeFileSync('config.json',JSON.stringify(c,null,2))"
"""

    fun installed(c: Context) = try {
        c.packageManager.getPackageInfo("com.termux", 0); true
    } catch (e: Exception) { false }

    fun granted(c: Context) =
        ContextCompat.checkSelfPermission(c, PERM) == PackageManager.PERMISSION_GRANTED

    /** visible=true abre una sesión de Termux para ver el progreso. Devuelve error o null. */
    fun run(c: Context, script: String, visible: Boolean): String? {
        val i = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", BASH)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", script))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", !visible)
            if (visible) putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        }
        return try { c.startForegroundService(i); null } catch (e: Exception) { e.message ?: "Error" }
    }
}
