package br.com.minhasaude360

import org.iq80.leveldb.DB
import org.iq80.leveldb.Options
import org.iq80.leveldb.impl.Iq80DBFactory
import java.io.File
import java.nio.charset.Charset

/**
 * Recuperação NATIVA dos dados antigos por leitura direta do LevelDB do
 * localStorage do WebView (v1.0.5).
 *
 * Por que isso existe: a v1.0.0 salvava os dados no localStorage da origem
 * do IFRAME que exibia o app na página pública
 * (https://xun6xd86h8xbqi.cf.metaaiusercontent.com); desde a v1.0.1 o app
 * carrega HTML local (origem file://, localStorage separado). A migração
 * por loadDataWithBaseURL (v1.0.4) NÃO recuperou os dados no aparelho do
 * usuário — nem automática, nem pelo botão manual. O mecanismo baseUrl foi
 * verificado só por analogia (iframe srcdoc no Chrome desktop), nunca pela
 * API real do WebView. Esta recuperação NÃO depende da API do WebView:
 * ela lê os arquivos do LevelDB onde o WebView guarda o localStorage
 * (app_webview/.../Local Storage/leveldb) e procura a chave
 * `minhasaude360.v1` em TODAS as origens.
 *
 * Formato do localStorage do Chromium no LevelDB (decodificado aqui com
 * tolerância, tentando UTF-16LE e UTF-8):
 *  - chave: "_" + origem serializada + '\0' + chave do localStorage
 *    (ex.: "_https://xun6xd86h8xbqi.cf.metaaiusercontent.com\0minhasaude360.v1");
 *    chaves de metadado por origem: "META:<origem>";
 *  - valor: 1 byte de tag (0x00 = UTF-8, 0x01 = UTF-16LE) + dados.
 * O valor cru (sem tag) também é tentado como UTF-8 e UTF-16LE.
 *
 * Segurança: o WebView em execução mantém o LevelDB travado — por isso o
 * diretório é COPIADO para um diretório de trabalho (excluindo o arquivo
 * LOCK) e só a cópia é aberta. A abertura é somente sobre a cópia; o
 * diretório original nunca é escrito. Se a cópia ou a abertura falhar,
 * o erro é registrado no status e o app segue normalmente.
 *
 * Esta classe é JVM pura (sem imports Android) para poder ser testada
 * em unit test na JVM.
 */
object LevelDbRecovery {

    private const val LS_KEY = "minhasaude360.v1"
    private const val META_PREFIX = "META:"

    data class ScanResult(
        /** Status legível da tentativa (várias linhas, separadas por \n). */
        val status: String,
        /** JSON recuperado com dados reais, ou null se nada foi encontrado. */
        val recoveredJson: String?,
        /** Origem onde a chave foi encontrada (ou null). */
        val recoveredOrigin: String?,
        /** Qual decodificação do valor funcionou (ou null). */
        val decodingUsed: String?
    )

    /**
     * Varre os diretórios LevelDB do localStorage do WebView.
     *
     * @param webViewBaseDirs diretórios "app_webview" a procurar (ex.:
     *   <dataDir>/app_webview e getDir("app_webview")).
     * @param workDir diretório de trabalho (ex.: cacheDir) onde as cópias
     *   temporárias são feitas; as cópias são apagadas ao final.
     * @param isRealData valida um JSON candidato (mesmo critério do app:
     *   perfil preenchido, arrays com itens, etc.).
     */
    fun scan(
        webViewBaseDirs: List<File>,
        workDir: File,
        isRealData: (String) -> Boolean
    ): ScanResult {
        val lines = mutableListOf<String>()
        var recoveredJson: String? = null
        var recoveredOrigin: String? = null
        var decodingUsed: String? = null

        val candidates = findLevelDbDirs(webViewBaseDirs)
        if (candidates.isEmpty()) {
            lines.add("LevelDB: nenhuma pasta 'Local Storage/leveldb' encontrada em app_webview.")
            lines.add("Resultado: nenhum dado antigo encontrado.")
            return ScanResult(lines.joinToString("\n"), null, null, null)
        }
        lines.add("LevelDB: ${candidates.size} pasta(s) encontrada(s):")
        for (dir in candidates) {
            lines.add(" - ${shortPath(dir)}")
        }

        var dirIndex = 0
        for (dir in candidates) {
            if (recoveredJson != null) break
            dirIndex++
            val copyDir = File(workDir, "leveldb-copy-$dirIndex")
            try {
                deleteRecursively(copyDir)
                copyLevelDbDir(dir, copyDir)
                val db = openDb(copyDir)
                try {
                    val entries = readAllEntries(db)
                    lines.add("Pasta ${shortPath(dir)}: ${entries.size} entrada(s) lida(s).")
                    val origins = mutableSetOf<String>()
                    for ((keyBytes, valueBytes) in entries) {
                        val keyTexts = decodeKey(keyBytes)
                        for (keyText in keyTexts) {
                            if (keyText.startsWith(META_PREFIX)) {
                                val origin = keyText.removePrefix(META_PREFIX)
                                    .trim('\u0000').trim()
                                if (origin.isNotEmpty()) origins.add(origin)
                            }
                        }
                        if (recoveredJson != null) break
                        val keyMatch = keyTexts.any { it.contains(LS_KEY) }
                        if (!keyMatch) continue
                        val origin = extractOrigin(keyTexts) ?: "origem não identificada"
                        if (origin == "file://") {
                            // Dados da origem local atual (file://) — não
                            // são os dados antigos; só registrar.
                            lines.add("Chave $LS_KEY encontrada na origem file:// (origem local atual, ignorada).")
                            continue
                        }
                        val decoded = decodeValue(valueBytes)
                        var accepted = false
                        for ((decoding, text) in decoded) {
                            if (isRealData(text)) {
                                recoveredJson = text
                                recoveredOrigin = origin
                                decodingUsed = decoding
                                accepted = true
                                break
                            }
                        }
                        if (accepted) {
                            lines.add("Chave $LS_KEY encontrada na origem $origin (${valueBytes.size} bytes, decodificação $decodingUsed) — dados reais.")
                        } else {
                            lines.add("Chave $LS_KEY encontrada na origem $origin (${valueBytes.size} bytes), mas o conteúdo não passou na validação de dados reais.")
                        }
                    }
                    if (origins.isNotEmpty()) {
                        lines.add("Origens com dados no LevelDB: ${origins.sorted().joinToString(", ")}")
                    } else {
                        lines.add("Origens com dados no LevelDB: nenhuma identificada (sem chaves META).")
                    }
                } finally {
                    try { db.close() } catch (e: Exception) { /* ignora */ }
                }
            } catch (e: Exception) {
                lines.add("Pasta ${shortPath(dir)}: ERRO ao ler (${e.javaClass.simpleName}: ${e.message}).")
            } finally {
                try { deleteRecursively(copyDir) } catch (e: Exception) { /* ignora */ }
            }
        }

        if (recoveredJson != null) {
            lines.add("Resultado: dados antigos encontrados na origem $recoveredOrigin — prontos para gravar na origem local.")
        } else {
            lines.add("Resultado: nenhum dado antigo encontrado no LevelDB.")
        }
        return ScanResult(lines.joinToString("\n"), recoveredJson, recoveredOrigin, decodingUsed)
    }

    /** Procura diretórios "leveldb" sob pastas "Local Storage" dentro das bases. */
    fun findLevelDbDirs(webViewBaseDirs: List<File>): List<File> {
        val found = linkedSetOf<File>()
        for (base in webViewBaseDirs) {
            // Caminhos explícitos (ordem de probabilidade).
            val explicit = listOf(
                File(base, "Default/Local Storage/leveldb"),
                File(base, "Local Storage/leveldb")
            )
            for (dir in explicit) {
                if (dir.isDirectory && File(dir, "CURRENT").exists()) {
                    found.add(dir.canonicalFile)
                }
            }
            // Varredura recursiva (profundidade limitada) para variações
            // de layout do WebView entre versões do Android.
            if (base.isDirectory) {
                base.walkTopDown()
                    .maxDepth(5)
                    .onEnter { dir -> !dir.name.startsWith(".") }
                    .filter { it.isDirectory && it.name == "leveldb" }
                    .forEach { dir ->
                        if (File(dir, "CURRENT").exists()) found.add(dir.canonicalFile)
                    }
            }
        }
        return found.toList()
    }

    /** Copia o diretório LevelDB, EXCLUINDO o arquivo LOCK (o WebView vivo o trava). */
    private fun copyLevelDbDir(source: File, dest: File) {
        dest.mkdirs()
        source.listFiles()?.forEach { file ->
            if (file.name == "LOCK") return@forEach
            val target = File(dest, file.name)
            if (file.isDirectory) {
                copyLevelDbDir(file, target)
            } else {
                file.copyTo(target, overwrite = true)
            }
        }
    }

    private fun openDb(dir: File): DB {
        val options = Options()
        options.createIfMissing(false)
        return Iq80DBFactory.factory.open(dir, options)
    }

    private fun readAllEntries(db: DB): List<Pair<ByteArray, ByteArray>> {
        val out = mutableListOf<Pair<ByteArray, ByteArray>>()
        val it = db.iterator()
        try {
            it.seekToFirst()
            while (it.hasNext()) {
                val entry = it.next()
                out.add(Pair(entry.key.copyOf(), entry.value.copyOf()))
            }
        } finally {
            try { it.close() } catch (e: Exception) { /* ignora */ }
        }
        return out
    }

    /** Decodifica a chave do LevelDB como UTF-16LE e como UTF-8 (tenta as duas). */
    fun decodeKey(bytes: ByteArray): List<String> {
        val out = mutableListOf<String>()
        try {
            val t16 = String(bytes, Charset.forName("UTF-16LE"))
            if (t16.isNotEmpty()) out.add(t16)
        } catch (e: Exception) { /* ignora */ }
        try {
            val t8 = String(bytes, Charset.forName("UTF-8"))
            if (t8.isNotEmpty() && (out.isEmpty() || out[0] != t8)) out.add(t8)
        } catch (e: Exception) { /* ignora */ }
        return out
    }

    /**
     * Extrai a origem de uma chave decodificada ("_origem\0chave" ou
     * "META:origem"). Devolve null se não der para identificar.
     */
    fun extractOrigin(keyTexts: List<String>): String? {
        for (text in keyTexts) {
            if (text.startsWith(META_PREFIX)) {
                return text.removePrefix(META_PREFIX).trim('\u0000').trim().ifEmpty { null }
            }
            if (text.startsWith("_")) {
                val afterPrefix = text.removePrefix("_")
                val nul = afterPrefix.indexOf('\u0000')
                val origin = if (nul >= 0) afterPrefix.substring(0, nul) else afterPrefix
                val clean = origin.trim()
                if (clean.isNotEmpty()) return clean
            }
        }
        return null
    }

    /**
     * Decodifica o valor do localStorage. Devolve pares (decodificação, texto)
     * na ordem de preferência: tag 0x00 → UTF-8; tag 0x01 → UTF-16LE;
     * valor cru como UTF-8; valor cru como UTF-16LE.
     */
    fun decodeValue(bytes: ByteArray): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        fun add(decoding: String, text: String?) {
            if (text.isNullOrEmpty()) return
            if (seen.add(text)) out.add(Pair(decoding, text))
        }
        if (bytes.isNotEmpty()) {
            when (bytes[0]) {
                0.toByte() -> add(
                    "UTF-8 (tag 0x00)",
                    runCatching { String(bytes, 1, bytes.size - 1, Charset.forName("UTF-8")) }.getOrNull()
                )
                1.toByte() -> add(
                    "UTF-16LE (tag 0x01)",
                    runCatching { String(bytes, 1, bytes.size - 1, Charset.forName("UTF-16LE")) }.getOrNull()
                )
            }
        }
        add("UTF-8 (cru)", runCatching { String(bytes, Charset.forName("UTF-8")) }.getOrNull())
        add("UTF-16LE (cru)", runCatching { String(bytes, Charset.forName("UTF-16LE")) }.getOrNull())
        return out
    }

    private fun shortPath(dir: File): String {
        // Mostra o caminho a partir de "app_webview" para o diagnóstico ficar legível.
        val path = dir.absolutePath.replace('\\', '/')
        val idx = path.indexOf("app_webview/")
        return if (idx >= 0) path.substring(idx) else path
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteRecursively(it) }
        }
        file.delete()
    }
}
