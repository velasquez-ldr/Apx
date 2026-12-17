package io.github.velasquez_ldr.apx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lógica del modo rápido que no necesita teléfono: leer la salida de `pm` y armar comandos. */
class LocalAdbTest {

    @Test
    fun exitoConCodigoCero() {
        val r = LocalAdb.parseExecOutput("pm install-commit 1", "Success\n__apx_rc=0\n")
        assertTrue(r.ok)
        assertEquals("Success", r.output)
    }

    @Test
    fun falloConCodigoDistintoDeCero() {
        val raw = "Exception occurred while executing 'grant':\njava.lang.SecurityException: x\n__apx_rc=255"
        val r = LocalAdb.parseExecOutput("pm grant", raw)
        assertFalse(r.ok)
        assertTrue(r.output.startsWith("Exception occurred"))
    }

    @Test
    fun codigoSinTextoDaUnMensajeClaro() {
        val r = LocalAdb.parseExecOutput("pm algo", "__apx_rc=1")
        assertFalse(r.ok)
        assertEquals("pm terminó con código 1 sin decir nada", r.output)
    }

    @Test
    fun sinMarcaSeJuzgaPorElTextoDePm() {
        assertTrue(LocalAdb.parseExecOutput("pm install-existing", "Package x installed for user: 12").ok)
        assertTrue(LocalAdb.parseExecOutput("pm install-commit", "Success").ok)
        assertFalse(LocalAdb.parseExecOutput("pm install-commit", "Failure [INSTALL_FAILED]").ok)
    }

    @Test
    fun sinRespuestaDeAdb() {
        val r = LocalAdb.parseExecOutput("pm list", "")
        assertFalse(r.ok)
        assertEquals("adb no respondió a «pm list»", r.output)
    }

    @Test
    fun laMarcaQueCuentaEsLaUltima() {
        // Si el propio texto del comando contiene la marca, manda la del final.
        val r = LocalAdb.parseExecOutput("echo", "__apx_rc=7 en el texto\n__apx_rc=0")
        assertTrue(r.ok)
        assertEquals("__apx_rc=7 en el texto", r.output)
    }

    @Test
    fun comillasSimplesSeEscapanParaSh() {
        assertEquals("'pm list'", LocalAdb.quote("pm list"))
        assertEquals("""'echo '\''hola'\'''""", LocalAdb.quote("echo 'hola'"))
    }

    @Test
    fun numeroDeUsuario() {
        assertEquals(12, LocalAdb.userIdFrom("UserHandle{12}"))
        assertEquals(0, LocalAdb.userIdFrom("UserHandle{0}"))
        assertNull(LocalAdb.userIdFrom("UserHandle{}"))
    }
}
