package br.com.minhasaude360

import org.iq80.leveldb.Options
import org.iq80.leveldb.impl.Iq80DBFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

/**
 * Valida a recuperação nativa por LevelDB (v1.0.5) na JVM: cria um banco
 * no formato que o Chromium usa para o localStorage (chaves UTF-16LE
 * "_origem\0chave", valores com tag 0x00/0x01) e verifica que o scan
 * encontra a chave minhasaude360.v1 na origem do iframe, ignora a
 * origem file:// e decodifica o valor corretamente.
 *
 * Não usa org.json (os stubs do android.jar lançam RuntimeException em
 * unit test): a validação de "dados reais" é um lambda simples.
 */
class LevelDbRecoveryTest {

    private val utf16le = Charset.forName("UTF-16LE")
    private val utf8 = Charset.forName("UTF-8")

    private val iframeOrigin = "https://xun6xd86h8xbqi.cf.metaaiusercontent.com"
    private val realJson =
        "{\"profile\":{\"name\":\"Paulo\",\"blood\":\"O+\"},\"agenda\":[],\"meds\":[],\"trialStart\":123}"

    /** Cria app_webview/Default/Local Storage/leveldb com as entradas dadas. */
    private fun buildDb(root: File, entries: List<Pair<ByteArray, ByteArray>>): File {
        val dbDir = File(root, "app_webview/Default/Local Storage/leveldb")
        dbDir.mkdirs()
        val options = Options()
        options.createIfMissing(true)
        val db = Iq80DBFactory.factory.open(dbDir, options)
        try {
            for ((k, v) in entries) db.put(k, v)
        } finally {
            db.close()
        }
        return root
    }

    private fun isRealData(raw: String): Boolean = raw.contains("\"name\":\"Paulo\"")

    @Test
    fun recoversIframeOriginValueWithUtf16Tag() {
        val tmp = Files.createTempDirectory("ldb-test-").toFile()
        try {
            val key = ("_$iframeOrigin\u0000minhasaude360.v1").toByteArray(utf16le)
            val value = byteArrayOf(0x01) + realJson.toByteArray(utf16le)
            val metaKey = ("META:$iframeOrigin").toByteArray(utf16le)
            val fileKey = ("_file://\u0000minhasaude360.v1").toByteArray(utf16le)
            val fileValue = byteArrayOf(0x01) +
                "{\"profile\":{},\"agenda\":[],\"meds\":[]}".toByteArray(utf16le)
            val webViewBase = buildDb(
                tmp,
                listOf(
                    Pair(metaKey, byteArrayOf(1, 0, 0, 0)),
                    Pair(key, value),
                    Pair(fileKey, fileValue)
                )
            )
            val workDir = File(tmp, "work").apply { mkdirs() }
            val result = LevelDbRecovery.scan(
                listOf(File(webViewBase, "app_webview")),
                workDir,
                ::isRealData
            )
            assertNotNull("deveria recuperar o JSON", result.recoveredJson)
            assertEquals(realJson, result.recoveredJson)
            assertEquals(iframeOrigin, result.recoveredOrigin)
            assertTrue(
                "decodificação deveria ser UTF-16LE, foi: ${result.decodingUsed}",
                result.decodingUsed?.contains("UTF-16LE") == true
            )
            assertTrue(result.status.contains(iframeOrigin))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun recoversUtf8TaggedValue() {
        val tmp = Files.createTempDirectory("ldb-test-").toFile()
        try {
            val key = ("_https://muse.ai\u0000minhasaude360.v1").toByteArray(utf16le)
            val value = byteArrayOf(0x00) + realJson.toByteArray(utf8)
            val webViewBase = buildDb(tmp, listOf(Pair(key, value)))
            val workDir = File(tmp, "work").apply { mkdirs() }
            val result = LevelDbRecovery.scan(
                listOf(File(webViewBase, "app_webview")),
                workDir,
                ::isRealData
            )
            assertEquals(realJson, result.recoveredJson)
            assertEquals("https://muse.ai", result.recoveredOrigin)
            assertTrue(result.decodingUsed?.contains("UTF-8") == true)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun returnsNullWhenKeyAbsent() {
        val tmp = Files.createTempDirectory("ldb-test-").toFile()
        try {
            val otherKey = ("_https://muse.ai\u0000outra-chave").toByteArray(utf16le)
            val webViewBase = buildDb(tmp, listOf(Pair(otherKey, "x".toByteArray(utf8))))
            val workDir = File(tmp, "work").apply { mkdirs() }
            val result = LevelDbRecovery.scan(
                listOf(File(webViewBase, "app_webview")),
                workDir,
                ::isRealData
            )
            assertNull(result.recoveredJson)
            assertTrue(result.status.contains("nenhum dado antigo"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun returnsNullWhenNoLevelDbDir() {
        val tmp = Files.createTempDirectory("ldb-test-").toFile()
        try {
            val workDir = File(tmp, "work").apply { mkdirs() }
            val result = LevelDbRecovery.scan(
                listOf(File(tmp, "app_webview")),
                workDir,
                ::isRealData
            )
            assertNull(result.recoveredJson)
            assertTrue(result.status.contains("nenhuma pasta"))
        } finally {
            tmp.deleteRecursively()
        }
    }
}
