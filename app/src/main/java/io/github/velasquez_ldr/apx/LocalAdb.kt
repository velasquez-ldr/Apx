package io.github.velasquez_ldr.apx

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Modo rápido: Apx se conecta al adb de su propio teléfono (depuración inalámbrica) y
 * ejecuta comandos `pm` con permisos de adb. Es lo mismo que hace Shizuku, pero integrado:
 * no hace falta ninguna otra app.
 *
 * Instala con el gestor de paquetes de Android directamente, sin pasar por el instalador
 * del sistema ni sus pantallas de confirmación.
 * La conexión es local (teléfono → teléfono); nada sale a internet.
 */
object LocalAdb {
    private const val TAG = "ApxAdb"
    private const val PREFS = "local_adb"
    private const val KEY_PAIRED = "paired"
    private const val KEY_VERIFY_BACKUP = "verify_adb_installs_backup"
    private const val KEY_SKIP_VERIFICATION = "skip_verification"
    private const val STAGING_DIR = "apks"

    /**
     * STANDBY: emparejado y con la depuración inalámbrica apagada, pero Apx puede encenderla
     * sola en cuanto haga falta ([canAutoEnable]). Para el usuario es como READY.
     */
    enum class State { NOT_PAIRED, NOT_CONNECTED, STANDBY, READY }

    data class Result(val ok: Boolean, val output: String)

    fun isPaired(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false)

    private fun setPaired(context: Context, paired: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, paired).apply()

    /** Estado actual; puede intentar conectar. Bloquea: llamar fuera del hilo principal. */
    /**
     * Estado actual; puede intentar conectar. Con [wake], enciende la depuración inalámbrica si
     * hace falta y se puede (para hacer algo); sin él, solo mira (para enseñar el estado, sin
     * encender nada por abrir la app). Bloquea: llamar fuera del hilo principal.
     */
    fun state(context: Context, wake: Boolean = true): State = when {
        !isPaired(context) -> State.NOT_PAIRED
        connect(context, wake) -> State.READY
        !isPaired(context) -> State.NOT_PAIRED // el teléfono olvidó el emparejamiento
        canAutoEnable(context) && onWifi(context) -> State.STANDBY
        else -> State.NOT_CONNECTED
    }

    /** Empareja Apx con la depuración inalámbrica usando el código de 6 dígitos. */
    fun pair(context: Context, host: String, port: Int, code: String): Boolean = runCatching {
        manager(context).pair(host, port, code)
    }.onFailure { Log.w(TAG, "pair", it) }.getOrDefault(false).also { ok ->
        if (ok) setPaired(context, true)
    }

    /**
     * Conecta (si no lo está ya) buscando el puerto de la depuración inalámbrica.
     *
     * Buscar el puerto por mDNS tarda ~5 s en rendirse cuando no hay nada que encontrar, y la
     * app lo comprueba a menudo (al abrirse, al aislar, al instalar). Si la depuración
     * inalámbrica está apagada se responde al instante sin buscar. Sincronizado: lo llaman
     * varios hilos y una sola conexión de adb no admite dos intentos a la vez.
     */
    @Synchronized
    fun connect(context: Context, wake: Boolean = true): Boolean {
        val manager = manager(context)
        if (manager.isConnected) return true
        // Apagada: si Apx puede encenderla ella misma (ver [turnOnWirelessDebugging]), lo hace
        // y espera a que arranque; si no, no hay nada que buscar.
        val autoOn = wake && wirelessDebuggingOff(context) && turnOnWirelessDebugging(context)
        if (wirelessDebuggingOff(context) && !autoOn) return false
        val app = context.applicationContext
        // libadb puede quedarse esperando sin fin (visto tras cortarse a medias una conexión
        // anterior). Se le da un plazo; si se pasa, esa conexión se tira y la siguiente empieza
        // de cero, en vez de dejar la app en «Comprobando…» para siempre.
        val attempt = connector.submit<Boolean> {
            // Recién encendida, adb tarda un momento en anunciarse por la red: un intento más.
            manager.autoConnect(app, 5_000) || autoOn && manager.autoConnect(app, 5_000)
        }
        return try {
            attempt.get(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            Log.w(TAG, "connect: sin respuesta en $CONNECT_TIMEOUT_S s, se descarta la conexión")
            attempt.cancel(true)
            runCatching { manager.close() }
            instance = null
            false
        } catch (e: java.util.concurrent.ExecutionException) {
            when (val cause = e.cause) {
                is AdbPairingRequiredException -> {
                    Log.w(TAG, "pairing required", cause)
                    setPaired(context, false)
                }
                else -> Log.w(TAG, "connect", cause)
            }
            false
        }
    }

    /** Hilos para los intentos de conexión, que se vigilan con un plazo (ver [connect]). */
    private val connector = java.util.concurrent.Executors.newCachedThreadPool()

    private const val CONNECT_TIMEOUT_S = 15L

    // ---------- Encendido automático de la depuración inalámbrica ----------

    /**
     * true si Apx puede encender y apagar sola la depuración inalámbrica. Hace falta el permiso
     * WRITE_SECURE_SETTINGS, que ninguna app puede pedir al usuario pero adb sí puede conceder:
     * Apx se lo da con su propia conexión la primera vez que el modo rápido funciona
     * ([grantAutoWireless]). Así solo hay que emparejar una vez; después, ni reiniciar ni
     * cambiar de wifi obliga a volver a Ajustes.
     */
    fun canAutoEnable(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Se concede WRITE_SECURE_SETTINGS por adb. Requiere el modo rápido conectado. Bloquea. */
    fun grantAutoWireless(context: Context): Result =
        if (canAutoEnable(context)) Result(true, "")
        else exec(context, "pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}")

    /** Android solo enciende la depuración inalámbrica con wifi (no con datos móviles). */
    fun onWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /**
     * Enciende la depuración inalámbrica, si se puede: emparejado, con el permiso y con wifi.
     * Se recuerda que la encendió Apx para apagarla después ([releaseLater]): solo queda
     * encendida mientras se usa, que es más seguro que dejarla siempre activa.
     *
     * La primera vez en cada red Android puede preguntar «¿Permitir la depuración inalámbrica
     * en esta red?»: con «Permitir siempre en esta red» no vuelve a preguntar.
     */
    private fun turnOnWirelessDebugging(context: Context): Boolean {
        if (!isPaired(context) || !canAutoEnable(context) || !onWifi(context)) return false
        val ok = runCatching { Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 1) }
            .onFailure { Log.w(TAG, "no se pudo encender la depuración inalámbrica", it) }
            .getOrDefault(false)
        if (ok) {
            Log.i(TAG, "depuración inalámbrica encendida por Apx")
            prefs(context).edit().putBoolean(KEY_AUTO_ON, true).apply()
        }
        return ok
    }

    /** Operaciones de adb en marcha: no se apaga nada mientras haya alguna. */
    private val busy = java.util.concurrent.atomic.AtomicInteger()

    private val releaser by lazy { Handler(HandlerThread("apx-adb-release").apply { start() }.looper) }

    /**
     * Apaga la depuración inalámbrica dentro de [IDLE_MS], si la encendió Apx y nadie la usa ya.
     * La pantalla principal lo pide al quedar en segundo plano; volver a ella lo cancela
     * ([cancelRelease]). Si en ese momento hay un comando en marcha, se espera a que acabe.
     */
    fun releaseLater(context: Context, delay: Long = IDLE_MS) {
        val app = context.applicationContext
        releaser.removeCallbacksAndMessages(null)
        releaser.postDelayed({ release(app) }, delay)
    }

    fun cancelRelease() = releaser.removeCallbacksAndMessages(null)

    private fun release(context: Context) {
        if (!prefs(context).getBoolean(KEY_AUTO_ON, false)) return
        if (busy.get() > 0) return releaseLater(context, 10_000)
        synchronized(this) {
            runCatching { instance?.disconnect() }
            runCatching { Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 0) }
                .onSuccess { Log.i(TAG, "depuración inalámbrica apagada por Apx") }
                .onFailure { Log.w(TAG, "no se pudo apagar la depuración inalámbrica", it) }
            prefs(context).edit().remove(KEY_AUTO_ON).apply()
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val KEY_AUTO_ON = "auto_wireless_on"

    /** Tiempo sin usar Apx tras el que se apaga lo que Apx encendió. */
    private const val IDLE_MS = 60_000L

    /**
     * true si la «Depuración inalámbrica» está apagada. Se lee del ajuste del sistema; si no se
     * puede leer (algún fabricante lo oculta), se devuelve false y se busca como siempre.
     */
    private fun wirelessDebuggingOff(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, ADB_WIFI_ENABLED) == 0
    }.onFailure { Log.w(TAG, "no se puede leer $ADB_WIFI_ENABLED", it) }.getOrDefault(false)

    private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

    /** Abre las opciones de desarrollador resaltando «Depuración inalámbrica». */
    fun openWirelessDebugging(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---------- Comandos ----------

    /** Instala en [user] una app que ya existe en el dispositivo (no copia nada). */
    fun installExisting(context: Context, pkg: String, user: UserHandle) =
        exec(context, "pm install-existing --user ${user.id()} $pkg")

    /** Quita una app de [user] (en los demás perfiles sigue instalada). */
    fun uninstall(context: Context, pkg: String, user: UserHandle) =
        exec(context, "pm uninstall --user ${user.id()} $pkg")

    /**
     * Permite a Apx instalar APKs dentro del contenedor.
     *
     * Android exige un permiso por app («Instalar apps desconocidas») y el propietario del
     * perfil no puede concedérselo a sí mismo; adb sí. Sin él, PackageInstaller responde
     * «tu administrador no permite instalar apps de fuentes desconocidas», que parece una
     * política del contenedor y en realidad es este permiso.
     */
    fun allowUnknownSources(context: Context, user: UserHandle) = exec(
        context,
        "appops set --user ${user.id()} ${context.packageName} REQUEST_INSTALL_PACKAGES allow",
    )

    /**
     * Deja a Apx pausar y reanudar el contenedor. En Android 17 solo puede hacerlo el launcher
     * o quien tenga MODIFY_QUIET_MODE, un permiso de «desarrollo» que adb puede conceder.
     */
    fun grantQuietMode(context: Context) =
        exec(context, "pm grant ${context.packageName} android.permission.MODIFY_QUIET_MODE")

    /**
     * Copia los APK a la caché. `pm` necesita el tamaño exacto de cada archivo, y así además se
     * pueden examinar antes de instalarlos. Cada lote va en su carpeta; las de lotes viejos que
     * se quedaron sin instalar (diálogo cancelado, app cerrada) se borran aquí.
     * Devuelve null si algún archivo no se puede leer. Bloquea.
     */
    fun stageApks(context: Context, uris: List<Uri>): List<File>? {
        val root = File(context.cacheDir, STAGING_DIR)
        val stale = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)
        root.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.deleteRecursively() }
        val batch = File(root, System.nanoTime().toString()).apply { mkdirs() }
        return try {
            uris.mapIndexed { i, uri ->
                File(batch, "apk_$i.apk").also { file ->
                    val input = context.contentResolver.openInputStream(uri) ?: error("sin datos: $uri")
                    input.use { src -> file.outputStream().use { src.copyTo(it) } }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo leer el APK", e)
            batch.deleteRecursively()
            null
        }
    }

    /**
     * Instala en [user] los APK preparados con [stageApks] (base + splits) y los borra.
     * Si [skipVerification], Play Protect no los revisa (ver [withoutAdbVerification]). Bloquea.
     */
    fun installStaged(context: Context, files: List<File>, user: UserHandle, skipVerification: Boolean): Result =
        try {
            if (skipVerification) withoutAdbVerification(context) { commitApks(context, files, user) }
            else commitApks(context, files, user)
        } finally {
            files.firstOrNull()?.parentFile?.deleteRecursively()
        }

    private fun commitApks(context: Context, files: List<File>, user: UserHandle): Result {
        val create = exec(context, "pm install-create -r --user ${user.id()}")
        val session = Regex("""\[(\d+)]""").find(create.output)?.groupValues?.get(1)
            ?: return Result(false, create.output.ifBlank { "install-create no devolvió sesión" })
        for ((i, file) in files.withIndex()) {
            val write = file.inputStream().use {
                exec(context, "pm install-write -S ${file.length()} $session apk_$i -", stdin = it)
            }
            if (!write.ok) {
                exec(context, "pm install-abandon $session")
                return write
            }
        }
        return exec(context, "pm install-commit $session")
    }

    /** Si el usuario quiere saltarse Play Protect al instalar APK; null = aún no lo ha decidido. */
    fun skipVerification(context: Context): Boolean? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_SKIP_VERIFICATION)) prefs.getBoolean(KEY_SKIP_VERIFICATION, false) else null
    }

    fun setSkipVerification(context: Context, skip: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SKIP_VERIFICATION, skip).apply()

    /** Ajuste global que decide si Play Protect verifica lo que se instala por adb. */
    private const val VERIFY_ADB_INSTALLS = "verifier_verify_adb_installs"

    /**
     * Ejecuta [block] con la verificación de instalaciones por adb desactivada, y la restaura
     * pase lo que pase.
     *
     * Play Protect verifica cada instalación por adb; con un APK grande puede tardar minutos o
     * no contestar nunca, y `pm install-commit` se queda bloqueado esperando (medido en un
     * POCO F3: 35 MB → más de 5 minutos colgado, frente a 2 segundos sin verificar).
     *
     * Solo afecta a las instalaciones hechas por adb y solo durante esta operación, y solo si el
     * usuario lo ha elegido ([skipVerification]). El APK siempre lo ha elegido o confirmado él.
     */
    private fun <T> withoutAdbVerification(context: Context, block: () -> T): T {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Si un intento anterior murió sin restaurar (el proceso puede morir a mitad de una
        // instalación), el ajuste quedó en 0 y leerlo ahora daría un «original» falso. El valor
        // guardado manda: es el único que de verdad era tuyo.
        val original = prefs.getString(KEY_VERIFY_BACKUP, null)
            ?: exec(context, "settings get global $VERIFY_ADB_INSTALLS").output.trim()
        prefs.edit().putString(KEY_VERIFY_BACKUP, original).commit()
        exec(context, "settings put global $VERIFY_ADB_INSTALLS 0")
        return try {
            block()
        } finally {
            restore(context, original)
        }
    }

    /** Devuelve el ajuste a [original]; «null»/vacío significaba «sin definir». */
    private fun restore(context: Context, original: String) {
        exec(
            context,
            if (original.isEmpty() || original == "null") "settings delete global $VERIFY_ADB_INSTALLS"
            else "settings put global $VERIFY_ADB_INSTALLS $original",
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_VERIFY_BACKUP).commit()
    }

    /**
     * Repara el ajuste si una instalación anterior se quedó a medias (proceso muerto, adb caído).
     * Comprobar la preferencia no cuesta nada; solo se habla con adb si de verdad quedó pendiente.
     * Bloquea: llamar fuera del hilo principal.
     */
    fun restorePendingSettings(context: Context) {
        val pending = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VERIFY_BACKUP, null) ?: return
        Log.w(TAG, "restaurando $VERIFY_ADB_INSTALLS pendiente -> $pending")
        restore(context, pending)
    }

    /** Marca con la que el shell nos devuelve el código de salida del comando. */
    private const val RC_MARKER = "__apx_rc="

    /**
     * Ejecuta [command] por el servicio `exec:` de adb (sin terminal, datos binarios limpios,
     * que es lo que necesita `pm install-write` para recibir el APK por stdin).
     *
     * `exec:` no transmite stderr, y `pm` escribe ahí sus errores: sin esto, un fallo llega
     * como cadena vacía y el usuario no ve el motivo. Por eso el comando se envuelve en
     * `sh -c` con `2>&1`, y se añade el código de salida para no tener que deducir el
     * resultado del texto. `sh -c` lee el guion de sus argumentos, no de stdin, así que el
     * APK sigue llegando intacto a `pm`.
     */
    private fun exec(context: Context, command: String, stdin: InputStream? = null): Result {
        busy.incrementAndGet()
        try {
            return execNow(context, command, stdin)
        } finally {
            busy.decrementAndGet()
        }
    }

    private fun execNow(context: Context, command: String, stdin: InputStream?): Result = runCatching {
        check(connect(context)) { context.getString(R.string.fast_mode_unavailable) }
        val script = quote("$command 2>&1; echo $RC_MARKER$?")
        manager(context).openStream("exec:sh -c $script").use { stream ->
            stdin?.let { src ->
                val out = stream.openOutputStream()
                src.copyTo(out)
                out.flush()
            }
            val raw = readAll(stream)
            parseExecOutput(command, raw).also { Log.i(TAG, "$command -> ${it.ok} ${it.output}") }
        }
    }.getOrElse {
        Log.e(TAG, "exec $command", it)
        Result(false, it.message.orEmpty())
    }

    /**
     * Interpreta lo que devolvió `sh -c '<command> 2>&1; echo __apx_rc=$?'`: el texto del
     * comando y su código de salida. Sin la marca (no hubo shell) se juzga por el texto de pm.
     * Sin dependencias de Android, para poder probarlo sin teléfono.
     */
    internal fun parseExecOutput(command: String, rawOutput: String): Result {
        val raw = rawOutput.trim()
        val marker = raw.lastIndexOf(RC_MARKER)
        val output = (if (marker < 0) raw else raw.substring(0, marker)).trim()
        val code = if (marker < 0) null else raw.substring(marker + RC_MARKER.length).trim().toIntOrNull()
        val ok = when (code) {
            0 -> true
            // Sin marca no hubo shell (p. ej. `sh` ausente): se vuelve al texto de pm.
            null -> output.startsWith("Success") || output.contains("installed for user")
            else -> false
        }
        val detail = when {
            output.isNotEmpty() -> output
            code != null -> "pm terminó con código $code sin decir nada"
            // Ni salida ni marca: adb aceptó el stream pero no respondió.
            else -> "adb no respondió a «$command»"
        }
        return Result(ok, detail)
    }

    /** Envuelve [text] en comillas simples para pasarlo como un solo argumento a `sh -c`. */
    internal fun quote(text: String) = "'" + text.replace("'", """'\''""") + "'"

    /**
     * Lee hasta que adb cierra el stream. libadb lanza IOException («Stream closed») al
     * llegar al final en vez de devolver -1, así que eso se trata como fin de datos.
     */
    private fun readAll(stream: AdbStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            while (true) {
                val n = stream.read(buffer, 0, buffer.size)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
        } catch (e: java.io.IOException) {
            if (!stream.isClosed) throw e
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /**
     * Id numérico del usuario (p. ej. 10), que es lo que espera `pm --user`.
     * `UserHandle.getIdentifier()` es API oculta, así que se deduce de `toString()`
     * («UserHandle{10}»), que es el formato estable de AOSP. `hashCode()` devuelve el mismo
     * valor y sirve de respaldo; si discrepan, se avisa porque todos los comandos `pm`
     * dependen de este número.
     */
    /** Número de usuario dentro del texto de un UserHandle («UserHandle{10}» → 10). */
    internal fun userIdFrom(text: String): Int? = Regex("""\d+""").find(text)?.value?.toIntOrNull()

    private fun UserHandle.id(): String {
        val parsed = userIdFrom(toString())
        val fallback = hashCode()
        if (parsed != null && parsed != fallback) {
            Log.w(TAG, "user id ambiguo: toString=$this -> $parsed, hashCode=$fallback")
        }
        return (parsed ?: fallback).toString()
    }

    // ---------- Conexión ----------

    @Volatile
    private var instance: Manager? = null

    private fun manager(context: Context): Manager =
        instance ?: synchronized(this) {
            instance ?: Manager(context.applicationContext).also { instance = it }
        }

    /** Identidad de Apx ante adb: una clave RSA y un certificado propios, guardados en la app. */
    private class Manager(context: Context) : AbsAdbConnectionManager() {
        private val privateKey: PrivateKey
        private val certificate: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            setTimeout(10, TimeUnit.SECONDS)
            val keyFile = File(context.filesDir, "adb.key")
            val certFile = File(context.filesDir, "adb.crt")
            if (keyFile.exists() && certFile.exists()) {
                privateKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                certificate = certFile.inputStream().use {
                    CertificateFactory.getInstance("X.509").generateCertificate(it)
                }
            } else {
                val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
                val name = X500Name("CN=Apx")
                val now = System.currentTimeMillis()
                val holder = JcaX509v3CertificateBuilder(
                    name,
                    BigInteger.valueOf(now),
                    Date(now - TimeUnit.DAYS.toMillis(1)),
                    Date(now + TimeUnit.DAYS.toMillis(365L * 30)),
                    name,
                    keyPair.public,
                ).build(JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private))
                privateKey = keyPair.private
                certificate = JcaX509CertificateConverter().getCertificate(holder)
                keyFile.writeBytes(privateKey.encoded)
                certFile.writeBytes(certificate.encoded)
            }
        }

        override fun getPrivateKey() = privateKey
        override fun getCertificate() = certificate
        override fun getDeviceName() = "Apx"
    }
}
