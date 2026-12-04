package br.com.minhasaude360

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import org.json.JSONObject

/**
 * Minha Saúde 360° — wrapper WebView do aplicativo web.
 *
 * O aplicativo (artifact web estático "minha-saude-360deg-2") é EMBUTIDO
 * no APK em assets/app.html e carregado pela WebView a partir do arquivo
 * local, sem passar pelo link público da web — por isso a tela não exibe
 * a barra superior do Muse (logo, título, "O conteúdo foi gerado por..."
 * e botão "Cadastre-se").
 *
 * MIGRAÇÃO DE DADOS (v1.0.2): a v1.0.0 carregava o app pela URL pública
 * (muse.ai) e salvava os dados no localStorage daquela origem; a v1.0.1
 * passou a carregar o arquivo local (origem file://), com localStorage
 * separado — os dados antigos ficaram invisíveis, mas NÃO foram apagados
 * (a atualização do app preserva o armazenamento do WebView). Na primeira
 * abertura da v1.0.2, se o localStorage local ainda não tiver dados reais,
 * o app carrega a URL antiga, lê a chave `minhasaude360.v1` e a grava na
 * origem local. A migração:
 *  - NUNCA sobrescreve dados já digitados na versão local (local com
 *    dados reais = não migra; o app grava um banco vazio com trialStart
 *    na primeira abertura, por isso a verificação olha o CONTEÚDO, não
 *    só a existência da chave);
 *  - roda uma única vez (flag em SharedPreferences);
 *  - se a origem antiga não tiver dados, segue para o app local
 *    normalmente, sem erro, e NÃO marca a flag, para tentar de novo na
 *    próxima abertura.
 *
 * MIGRAÇÃO POR loadDataWithBaseURL (v1.0.4): os dados antigos NÃO estão
 * no localStorage da origem muse.ai, e sim no da origem do IFRAME que
 * exibe o app na página pública
 * (https://xun6xd86h8xbqi.cf.metaaiusercontent.com). A migração direta
 * da v1.0.2 lia a origem errada (vazia) e abortava sempre; a migração
 * por relay (postMessage) foi abandonada porque o snippet de relay no
 * artefato web bloqueava o re-share. Agora a recuperação NÃO usa a
 * rede nem o link público: uma página de dados mínima é carregada com
 * WebView.loadDataWithBaseURL(baseUrl, ...) usando a origem do iframe
 * como baseUrl — o documento passa a ter ESSA origem (a API usa o
 * baseUrl ao aplicar a política de mesma origem) e seu JavaScript lê
 * o localStorage daquela origem, entregando o valor ao Kotlin via
 * AndroidBridge.deliverRecoveredData(). O acesso direto ao domínio de
 * conteúdo pela rede retorna "unauthorized" e nunca é tentado. Se a
 * origem do iframe não tiver dados, a origem muse.ai é tentada como
 * fallback com a mesma técnica. O botão "Recuperar dados antigos" no
 * Perfil chama AndroidBridge.requestMigration() e roda o mesmo fluxo
 * sob demanda, mesmo com a flag já marcada.
 *
 * RECUPERAÇÃO NATIVA POR LEVELDB (v1.0.5): a migração por baseUrl NÃO
 * recuperou os dados no aparelho do usuário (nem automática, nem pelo
 * botão manual — resultado "nada"). O mecanismo baseUrl foi verificado
 * só por analogia, nunca pela API real do WebView. Antes de tentar o
 * baseUrl, a recuperação agora lê DIRETAMENTE os arquivos do LevelDB
 * do localStorage do WebView (LevelDbRecovery.kt, biblioteca LevelDB
 * pura em Java — sem código nativo): localiza as pastas
 * app_webview/.../Local Storage/leveldb, COPIA o diretório (o WebView
 * vivo mantém o original travado), abre a cópia e procura a chave
 * `minhasaude360.v1` em TODAS as origens. Se encontrar dados reais,
 * grava na origem local pelo fluxo WRITE_LOCAL existente. O baseUrl
 * continua como fallback. O status da última tentativa fica visível
 * na área de Administrador (AndroidBridge.getRecoveryStatus()).
 *
 * Em caso de erro ao carregar o arquivo local, o app exibe a página
 * offline (assets/offline.html) com botão "Tentar novamente".
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var migrationOverlay: View
    private var offlineShown = false

    /** Fase atual do fluxo de abertura (migração de dados). */
    private enum class Phase { CHECK_LOCAL, RECOVER, WRITE_LOCAL, NORMAL }
    private var phase = Phase.CHECK_LOCAL

    private var localCheckDone = false
    private var writeDone = false
    private var migrationValue: String? = null

    /** Recuperação por baseUrl (v1.0.4): índice da origem em tentativa. */
    private var recoveryAttempt = 0
    /** True quando um valor válido já foi entregue (primeiro válido vence). */
    private var recoveryDelivered = false
    /** True quando a migração foi pedida pelo botão manual (para o Toast). */
    private var manualMigrationRequested = false

    /**
     * Status legível da última tentativa de recuperação (LevelDB + baseUrl),
     * exibido na área de Administrador via AndroidBridge.getRecoveryStatus().
     * Persistido em SharedPreferences para sobreviver a reinícios do app.
     */
    @Volatile
    private var recoveryStatus: String =
        "Sem diagnóstico ainda — nenhuma tentativa de recuperação foi feita nesta instalação."

    private fun setRecoveryStatus(status: String) {
        recoveryStatus = status
        migrationPrefs.edit().putString(KEY_RECOVERY_STATUS, status).apply()
    }

    private fun appendRecoveryStatus(line: String) {
        val current = recoveryStatus
        val updated = if (current.startsWith("Sem diagnóstico ainda")) line else "$current\n$line"
        setRecoveryStatus(updated)
    }

    private fun loadSavedRecoveryStatus() {
        val saved = migrationPrefs.getString(KEY_RECOVERY_STATUS, null)
        if (!saved.isNullOrEmpty()) recoveryStatus = saved
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingTimeout: Runnable? = null

    private val migrationPrefs: SharedPreferences by lazy {
        getSharedPreferences(PREFS_MIGRATION, Context.MODE_PRIVATE)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        loadSavedRecoveryStatus()

        webView = findViewById(R.id.webview)
        migrationOverlay = findViewById(R.id.migration_overlay)
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        // Não permitir conteúdo misto (http dentro de https).
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        // Bridge local: o app web pode chamar window.AndroidBridge.*.
        // Ver assets/android-bridge.js para o uso no lado web.
        // A página de dados da migração também usa a bridge
        // (deliverRecoveredData) — ela é da WebView, não da origem.
        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.isEmpty()) return false
                // Durante a recuperação, a página de dados tem a origem
                // da tentativa atual; qualquer outro link externo abre
                // no navegador. O arquivo local abre na WebView.
                if (phase == Phase.RECOVER && recoveryAttempt < RECOVERY_ORIGINS.size &&
                    url.startsWith(RECOVERY_ORIGINS[recoveryAttempt])
                ) {
                    return false
                }
                if (!url.startsWith("file:///android_asset/")) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    if (phase == Phase.RECOVER) {
                        // Página de dados falhou (não deveria: é local):
                        // avança para a próxima origem.
                        recoveryAttempt++
                        loadRecoveryAttempt()
                    } else {
                        showOffline()
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val finishedUrl = url.orEmpty()
                when {
                    phase == Phase.CHECK_LOCAL &&
                        finishedUrl.startsWith(LOCAL_APP_URL) && !localCheckDone -> {
                        localCheckDone = true
                        cancelTimeout()
                        checkLocalData()
                    }
                    phase == Phase.WRITE_LOCAL &&
                        finishedUrl.startsWith(LOCAL_APP_URL) && !writeDone -> {
                        writeDone = true
                        cancelTimeout()
                        writeMigratedData()
                    }
                    phase == Phase.NORMAL && finishedUrl.startsWith(LOCAL_APP_URL) -> {
                        offlineShown = false
                    }
                    // Fase RECOVER: a entrega vem pela bridge
                    // (deliverRecoveredData); onPageFinished não faz nada.
                }
            }
        }

        webView.webChromeClient = WebChromeClient()

        // Botão "voltar" navega no histórico da WebView antes de sair.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        startAppWithMigration()
    }

    private fun loadApp() {
        offlineShown = false
        webView.visibility = View.VISIBLE
        // App embutido localmente: funciona offline, sem exigir internet.
        webView.loadUrl(LOCAL_APP_URL)
    }

    private fun showOffline() {
        if (offlineShown) return
        offlineShown = true
        webView.loadUrl("file:///android_asset/offline.html")
    }

    // ---------- Migração de dados (v1.0.2 / v1.0.4) ----------

    private fun isMigrationDone(): Boolean =
        migrationPrefs.getBoolean(KEY_MIGRATION_DONE, false)

    private fun markMigrationDone() {
        migrationPrefs.edit().putBoolean(KEY_MIGRATION_DONE, true).apply()
    }

    private fun showMigrationOverlay() {
        migrationOverlay.visibility = View.VISIBLE
    }

    private fun hideMigrationOverlay() {
        migrationOverlay.visibility = View.GONE
    }

    private fun scheduleTimeout(delayMs: Long, action: () -> Unit) {
        cancelTimeout()
        val runnable = Runnable { action() }
        pendingTimeout = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelTimeout() {
        pendingTimeout?.let { mainHandler.removeCallbacks(it) }
        pendingTimeout = null
    }

    /** Entrada do fluxo de abertura: verifica se a migração é necessária. */
    private fun startAppWithMigration() {
        if (isMigrationDone()) {
            phase = Phase.NORMAL
            loadApp()
            return
        }
        phase = Phase.CHECK_LOCAL
        localCheckDone = false
        // Segurança: se a verificação local não concluir, segue com o app
        // local normalmente e NÃO migra (nunca sobrescrever na dúvida).
        scheduleTimeout(CHECK_TIMEOUT_MS) {
            if (phase == Phase.CHECK_LOCAL) {
                manualMigrationRequested = false
                phase = Phase.NORMAL
            }
        }
        loadApp()
    }

    /** Passo 1: o app local já carregou — verifica se há dados reais nele. */
    private fun checkLocalData() {
        webView.evaluateJavascript(JS_HAS_REAL_DATA) { result ->
            if (phase != Phase.CHECK_LOCAL) return@evaluateJavascript
            if (result?.trim() == "\"1\"") {
                // Já há dados reais na origem local: nada a migrar.
                manualMigrationRequested = false
                setRecoveryStatus("Origem local já tem dados reais — migração desnecessária.")
                markMigrationDone()
                phase = Phase.NORMAL
                return@evaluateJavascript
            }
            // Origem local sem dados reais: tenta recuperar os dados
            // antigos pela página de dados (sem rede — a origem do
            // iframe primeiro, muse.ai como fallback).
            startRecovery()
        }
    }

    /** Passo 2: inicia a recuperação — LevelDB nativo primeiro, baseUrl como fallback. */
    private fun startRecovery() {
        recoveryAttempt = 0
        recoveryDelivered = false
        phase = Phase.RECOVER
        showMigrationOverlay()
        // Leitura nativa do LevelDB em thread de fundo (I/O de arquivos;
        // nunca na UI thread). Se encontrar dados reais, grava na origem
        // local; se não, cai para as tentativas por baseUrl.
        Thread {
            val result = try {
                val workDir = File(cacheDir, "leveldb-recovery").apply { mkdirs() }
                LevelDbRecovery.scan(webViewDirs(), workDir) { raw -> hasRealDataJson(raw) }
            } catch (e: Exception) {
                LevelDbRecovery.ScanResult(
                    status = "LevelDB: ERRO inesperado (${e.javaClass.simpleName}: ${e.message}).\nResultado: nenhum dado antigo encontrado no LevelDB.",
                    recoveredJson = null,
                    recoveredOrigin = null,
                    decodingUsed = null
                )
            }
            runOnUiThread {
                if (phase != Phase.RECOVER) return@runOnUiThread
                setRecoveryStatus(result.status)
                val value = result.recoveredJson
                if (value != null) {
                    recoveryDelivered = true
                    migrationValue = value
                    proceedToWriteLocal()
                } else {
                    loadRecoveryAttempt()
                }
            }
        }.start()
    }

    /** Diretórios "app_webview" onde o WebView guarda o localStorage. */
    private fun webViewDirs(): List<File> {
        val dirs = mutableListOf<File>()
        try {
            dirs.add(File(applicationContext.dataDir, "app_webview"))
        } catch (e: Exception) { /* ignora */ }
        try {
            dirs.add(getDir("app_webview", Context.MODE_PRIVATE))
        } catch (e: Exception) { /* ignora */ }
        return dirs
    }

    /**
     * Carrega a página de dados mínima com a origem da tentativa atual
     * como baseUrl. O documento passa a ter essa origem e seu script lê
     * o localStorage dela, entregando o valor via
     * AndroidBridge.deliverRecoveredData(). Nenhum acesso à rede é feito.
     * Sem entrega em RECOVERY_TIMEOUT_MS, tenta a próxima origem; sem
     * mais origens, desiste sem marcar a flag (tenta de novo na próxima
     * abertura ou pelo botão manual).
     */
    private fun loadRecoveryAttempt() {
        if (recoveryAttempt >= RECOVERY_ORIGINS.size) {
            abortMigration()
            return
        }
        val baseUrl = RECOVERY_ORIGINS[recoveryAttempt]
        scheduleTimeout(RECOVERY_TIMEOUT_MS) {
            if (phase == Phase.RECOVER) {
                appendRecoveryStatus("baseUrl $baseUrl sem resposta em 10s.")
                recoveryAttempt++
                loadRecoveryAttempt()
            }
        }
        webView.loadDataWithBaseURL(baseUrl, DATA_PAGE_HTML, "text/html", "UTF-8", null)
    }

    /**
     * Recebe o valor lido pela página de dados (chamado na thread do
     * bridge — por isso tudo roda na UI thread). Aceita só o primeiro
     * valor válido enquanto a fase for RECOVER; valores inválidos são
     * ignorados e o timeout avança para a próxima origem.
     */
    private fun onRecoveredDataDelivered(value: String) {
        if (phase != Phase.RECOVER || recoveryDelivered) return
        if (!hasRealDataJson(value)) return
        recoveryDelivered = true
        migrationValue = value
        appendRecoveryStatus(
            "baseUrl ${RECOVERY_ORIGINS.getOrNull(recoveryAttempt) ?: "?"}: dados reais encontrados — prontos para gravar na origem local."
        )
        proceedToWriteLocal()
    }

    /** Valida o JSON recuperado (mesmo critério de JS_HAS_REAL_DATA). */
    private fun hasRealDataJson(raw: String): Boolean {
        return try {
            val d = JSONObject(raw)
            if (d.optBoolean("premium", false)) return true
            val profile = d.optJSONObject("profile")
            if (profile != null) {
                val keys = profile.keys()
                while (keys.hasNext()) {
                    val v = profile.opt(keys.next())
                    if (v != null && v != JSONObject.NULL && v.toString().isNotEmpty()) return true
                }
            }
            val arrs = arrayOf(
                "agenda", "meds", "measures", "history", "family",
                "treatments", "habits", "professionals", "reminders",
                "pets", "petVaccines", "petBaths", "petVisits", "petMeds"
            )
            for (name in arrs) {
                if (d.optJSONArray(name)?.length() ?: 0 > 0) return true
            }
            if (d.optJSONObject("mood")?.length() ?: 0 > 0) return true
            if (d.optJSONObject("habitLog")?.length() ?: 0 > 0) return true
            val emergency = d.optJSONObject("emergency")
            if (emergency?.optJSONArray("contacts")?.length() ?: 0 > 0) return true
            false
        } catch (e: Exception) {
            false
        }
    }

    /** Transição comum para a fase WRITE_LOCAL. */
    private fun proceedToWriteLocal() {
        phase = Phase.WRITE_LOCAL
        writeDone = false
        scheduleTimeout(WRITE_TIMEOUT_MS) {
            if (phase == Phase.WRITE_LOCAL) {
                cancelTimeout()
                hideMigrationOverlay()
                migrationValue = null
                manualMigrationRequested = false
                phase = Phase.NORMAL
                webView.reload()
                // Evita voltar para a página de dados (em branco).
                webView.clearHistory()
            }
        }
        webView.loadUrl(LOCAL_APP_URL)
    }

    /** Passo 3: o app local carregou — grava os dados migrados e recarrega. */
    private fun writeMigratedData() {
        val value = migrationValue ?: run {
            abortMigration()
            return
        }
        scheduleTimeout(WRITE_TIMEOUT_MS) {
            if (phase == Phase.WRITE_LOCAL) {
                hideMigrationOverlay()
                migrationValue = null
                manualMigrationRequested = false
                phase = Phase.NORMAL
                webView.reload()
                webView.clearHistory()
            }
        }
        val quoted = JSONObject.quote(value)
        webView.evaluateJavascript(
            "localStorage.setItem('$LS_KEY', $quoted); 'ok';"
        ) {
            if (phase != Phase.WRITE_LOCAL) return@evaluateJavascript
            cancelTimeout()
            markMigrationDone()
            migrationValue = null
            manualMigrationRequested = false
            appendRecoveryStatus("Resultado: dados recuperados e gravados na origem local.")
            hideMigrationOverlay()
            phase = Phase.NORMAL
            // Recarrega para o app iniciar lendo os dados migrados.
            webView.reload()
            // Evita voltar para a página de dados (em branco).
            webView.clearHistory()
        }
    }

    /** Desiste da migração nesta abertura: app local normal, sem marcar a flag. */
    private fun abortMigration() {
        cancelTimeout()
        hideMigrationOverlay()
        migrationValue = null
        phase = Phase.NORMAL
        appendRecoveryStatus("Fim da tentativa: nada encontrado nas duas vias (LevelDB + baseUrl).")
        if (manualMigrationRequested) {
            manualMigrationRequested = false
            Toast.makeText(this, "Nenhum dado antigo encontrado", Toast.LENGTH_SHORT).show()
        }
        loadApp()
        // Evita voltar para a página de dados (em branco).
        webView.clearHistory()
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }

    /** Bridge JavaScript — métodos chamados pelo app web via window.AndroidBridge. */
    inner class AndroidBridge {
        @JavascriptInterface
        fun getAppVersion(): String = BuildConfig.VERSION_NAME

        /**
         * Status legível da última tentativa de recuperação de dados
         * antigos (LevelDB nativo + baseUrl), exibido na área de
         * Administrador do app. Devolve "Sem diagnóstico ainda" quando
         * nenhuma tentativa foi feita.
         */
        @JavascriptInterface
        fun getRecoveryStatus(): String = recoveryStatus

        @JavascriptInterface
        fun isOnline(): Boolean = this@MainActivity.isOnline()

        @JavascriptInterface
        fun retry() {
            runOnUiThread { loadApp() }
        }

        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startActivity(Intent.createChooser(intent, "Compartilhar"))
            }
        }

        @JavascriptInterface
        fun showToast(message: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }

        /**
         * Recebe o valor do localStorage lido pela página de dados da
         * migração. Os métodos @JavascriptInterface rodam fora da UI
         * thread — por isso o processamento vai para runOnUiThread.
         */
        @JavascriptInterface
        fun deliverRecoveredData(value: String) {
            runOnUiThread { onRecoveredDataDelivered(value) }
        }

        /**
         * Migração sob demanda (botão "Recuperar dados antigos" no
         * Perfil). Roda o mesmo fluxo da primeira abertura, mesmo com
         * a flag já marcada — limpa a flag e recomeça do CHECK_LOCAL.
         * Nunca sobrescreve dados reais já digitados na origem local
         * (a verificação por conteúdo impede isso). Se não encontrar
         * dados antigos, avisa com um Toast curto.
         */
        @JavascriptInterface
        fun requestMigration() {
            runOnUiThread {
                // Não interrompe uma migração já em andamento.
                if (phase != Phase.NORMAL) return@runOnUiThread
                manualMigrationRequested = true
                migrationPrefs.edit().putBoolean(KEY_MIGRATION_DONE, false).apply()
                localCheckDone = false
                writeDone = false
                recoveryAttempt = 0
                recoveryDelivered = false
                migrationValue = null
                startAppWithMigration()
            }
        }
    }

    override fun onDestroy() {
        cancelTimeout()
        webView.removeJavascriptInterface("AndroidBridge")
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val LOCAL_APP_URL = "file:///android_asset/app.html"
        private const val LS_KEY = "minhasaude360.v1"
        private const val PREFS_MIGRATION = "minhasaude360_migration"
        private const val KEY_MIGRATION_DONE = "migration_done"
        private const val KEY_RECOVERY_STATUS = "recovery_status"
        private const val CHECK_TIMEOUT_MS = 10_000L
        private const val RECOVERY_TIMEOUT_MS = 10_000L
        private const val WRITE_TIMEOUT_MS = 10_000L

        /**
         * Origens tentadas na recuperação, nesta ordem. A primeira é a
         * origem do iframe que exibe o app na página pública (onde os
         * dados antigos foram salvos); a segunda é a origem muse.ai
         * (fallback — a migração da v1.0.2/1.0.3 lia só ela, e vazia).
         * Nenhuma das duas é acessada pela rede: o baseUrl só define a
         * origem da página de dados local.
         */
        private val RECOVERY_ORIGINS = arrayOf(
            "https://xun6xd86h8xbqi.cf.metaaiusercontent.com/",
            "https://muse.ai/"
        )

        /**
         * Página de dados mínima da migração (v1.0.4): carregada com
         * loadDataWithBaseURL tendo a origem da tentativa como baseUrl,
         * de modo que seu JavaScript leia o localStorage DAQUELA origem
         * (a API usa o baseUrl ao aplicar a política de mesma origem) e
         * entregue o valor ao Kotlin via
         * AndroidBridge.deliverRecoveredData(). Só entrega quando o
         * conteúdo é de fato dados reais do usuário (mesmo critério de
         * JS_HAS_REAL_DATA); sem dados, fica em silêncio e o timeout do
         * Kotlin avança para a próxima origem. Não faz nenhum acesso à
         * rede e não carrega o app (não grava banco vazio na origem).
         */
        private const val DATA_PAGE_HTML = """
            <!doctype html><html><head><meta charset="utf-8"></head><body><script>
            (function(){
              try{
                var raw = localStorage.getItem('minhasaude360.v1');
                if(!raw) return;
                var d;
                try { d = JSON.parse(raw); } catch(e) { return; }
                if(!d || typeof d !== 'object') return;
                var real = false;
                if(d.premium) real = true;
                if(!real && d.profile){ for(var k in d.profile){ if(d.profile[k]){ real = true; break; } } }
                if(!real){
                  var arrs = ['agenda','meds','measures','history','family','treatments','habits','professionals','reminders','pets','petVaccines','petBaths','petVisits','petMeds'];
                  for(var i=0;i<arrs.length;i++){ if(d[arrs[i]] && d[arrs[i]].length){ real = true; break; } }
                }
                if(!real && d.mood){ for(var k in d.mood){ real = true; break; } }
                if(!real && d.habitLog){ for(var k in d.habitLog){ real = true; break; } }
                if(!real && d.emergency && d.emergency.contacts && d.emergency.contacts.length) real = true;
                if(!real) return;
                if(window.AndroidBridge && AndroidBridge.deliverRecoveredData){
                  AndroidBridge.deliverRecoveredData(raw);
                }
              }catch(e){}
            })();
            </script></body></html>
        """

        /**
         * Retorna '1' se o localStorage tiver dados REAIS do usuário e '0'
         * caso contrário. Um banco vazio recém-criado pelo app (só
         * trialStart, arrays vazios, perfil em branco) NÃO conta como dado
         * — o app grava esse banco na primeira abertura, então olhar só a
         * existência da chave erraria e pularia a migração.
         */
        private const val JS_HAS_REAL_DATA = """
            (function(){try{
              var raw = localStorage.getItem('minhasaude360.v1');
              if(!raw) return '0';
              var d = JSON.parse(raw);
              if(!d || typeof d !== 'object') return '0';
              if(d.premium) return '1';
              if(d.profile){ for(var k in d.profile){ if(d.profile[k]) return '1'; } }
              var arrs = ['agenda','meds','measures','history','family','treatments','habits','professionals','reminders','pets','petVaccines','petBaths','petVisits','petMeds'];
              for(var i=0;i<arrs.length;i++){ if(d[arrs[i]] && d[arrs[i]].length) return '1'; }
              if(d.mood){ for(var k in d.mood) return '1'; }
              if(d.habitLog){ for(var k in d.habitLog) return '1'; }
              if(d.emergency && d.emergency.contacts && d.emergency.contacts.length) return '1';
              return '0';
            }catch(e){ return '0'; }})()
        """
    }
}
