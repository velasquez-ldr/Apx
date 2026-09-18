package com.example.apx

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
 * del fabricante (que en Xiaomi bloquea instalar dentro del contenedor).
 * La conexión es local (teléfono → teléfono); nada sale a internet.
 */
object LocalAdb {
    private const val TAG = "ApxAdb"
    private const val PREFS = "local_adb"
    private const val KEY_PAIRED = "paired"

    enum class State { NOT_PAIRED, NOT_CONNECTED, READY }

    data class Result(val ok: Boolean, val output: String)

    fun isPaired(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false)

    private fun setPaired(context: Context, paired: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, paired).apply()

    /** Estado actual; puede intentar conectar. Bloquea: llamar fuera del hilo principal. */
    fun state(context: Context): State = when {
        !isPaired(context) -> State.NOT_PAIRED
        connect(context) -> State.READY
        !isPaired(context) -> State.NOT_PAIRED // el teléfono olvidó el emparejamiento
        else -> State.NOT_CONNECTED
    }

    /** Empareja Apx con la depuración inalámbrica usando el código de 6 dígitos. */
    fun pair(context: Context, host: String, port: Int, code: String): Boolean = runCatching {
        manager(context).pair(host, port, code)
    }.onFailure { Log.w(TAG, "pair", it) }.getOrDefault(false).also { ok ->
        if (ok) setPaired(context, true)
    }

    /** Conecta (si no lo está ya) buscando el puerto de la depuración inalámbrica. */
    fun connect(context: Context): Boolean {
        val manager = manager(context)
        if (manager.isConnected) return true
        return try {
            manager.autoConnect(context.applicationContext, 5_000)
        } catch (e: AdbPairingRequiredException) {
            Log.w(TAG, "pairing required", e)
            setPaired(context, false)
            false
        } catch (e: Exception) {
            Log.w(TAG, "connect", e)
            false
        }
    }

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

    /** Instala uno o varios APK (base + splits) en [user]. Bloquea. */
    fun installApks(context: Context, uris: List<Uri>, user: UserHandle): Result {
        // pm necesita el tamaño exacto de cada archivo: se copian primero a la caché.
        val files = uris.mapIndexed { i, uri ->
            File(context.cacheDir, "install_$i.apk").also { file ->
                val input = context.contentResolver.openInputStream(uri)
                    ?: return Result(false, context.getString(R.string.apk_unreadable))
                input.use { src -> file.outputStream().use { src.copyTo(it) } }
            }
        }
        try {
            val create = exec(context, "pm install-create -r --user ${user.id()}")
            val session = Regex("""\[(\d+)]""").find(create.output)?.groupValues?.get(1)
                ?: return Result(false, create.output)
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
        } finally {
            files.forEach { it.delete() }
        }
    }

    /** Ejecuta [command] por el servicio `exec:` de adb (sin terminal, datos binarios limpios). */
    private fun exec(context: Context, command: String, stdin: InputStream? = null): Result = runCatching {
        check(connect(context)) { context.getString(R.string.fast_mode_unavailable) }
        manager(context).openStream("exec:$command").use { stream ->
            stdin?.let { src ->
                val out = stream.openOutputStream()
                src.copyTo(out)
                out.flush()
            }
            val output = readAll(stream).trim()
            Log.i(TAG, "$command -> $output")
            Result(output.startsWith("Success") || output.contains("installed for user"), output)
        }
    }.getOrElse {
        Log.e(TAG, "exec $command", it)
        Result(false, it.message.orEmpty())
    }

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

    /** Id numérico del usuario (p. ej. 10); `UserHandle.getIdentifier()` es API oculta. */
    private fun UserHandle.id(): String = hashCode().toString()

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
