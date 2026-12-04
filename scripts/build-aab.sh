#!/usr/bin/env bash
# build-aab.sh — Minha Saúde 360°
# Gera o AAB de release: app/build/outputs/bundle/release/app-release.aab
# Requisitos: JDK 17 e Android SDK com platform-36 e build-tools 36.
#
# ATENÇÃO — particularidades deste ambiente (descobertas em 30/11/2026):
# 1. O download do Gradle pelo wrapper está BLOQUEADO (services.gradle.org
#    negado pelo egress). Use a distribuição local em /home/hatch/gradle-8.11.1.
# 2. JVMs precisam de -Djava.net.preferIPv4Stack=true (via JAVA_TOOL_OPTIONS,
#    que vale para o daemon Gradle também): sem ele, o cliente Gradle não
#    consegue falar com o daemon no loopback E o proxy de egress responde
#    "Other TCP connections is turned off" às conexões IPv6 da JVM.
# 3. A senha do proxy de egress GIRA a cada chamada: o gradle.properties do
#    Gradle (/root/.gradle/gradle.properties) precisa ser reescrito com a
#    senha ATUAL de $https_proxy na MESMA chamada do build, e o daemon
#    precisa ser reiniciado (--stop) para carregar a senha nova.
# 4. O proxy de egress faz interceptação TLS (MITM) com a CA própria
#    "Hatch Sandbox Egress CA" (CN = Hatch Sandbox Egress CA, O = Hatch):
#    o curl confia nela via /run/hatch/egress-tls/ca-bundle.pem, mas a JVM
#    NÃO — sem ela no cacerts do JDK, o Gradle falha com
#    "PKIX path building failed" ao resolver plugins. A CA foi importada
#    em 01/12/2026 no cacerts do JDK em /home/hatch/jdk17
#    (keytool -importcert -alias hatch-sandbox-egress-ca -trustcacerts).
#    ATENÇÃO (01/12/2026, build da v1.0.2): a CA GIRA — o certificado
#    importado em 01/12/2026 (SHA256 B3:86:CF:...) foi SUBSTITUÍDO por
#    outro com o mesmo subject mas outra chave (SHA256 8F:55:BF:...),
#    e o build voltou a falhar com "PKIX path validation failed:
#    signature check failed". A fonte atual da CA é o arquivo
#    /run/hatch/egress-tls/hatch-egress-ca.pem (NÃO o ca-bundle.pem,
#    que tem 121 certificados públicos). Se o build falhar com erro
#    PKIX/signature, compare o fingerprint do cacerts com o desse
#    arquivo e, se divergir, apague o alias antigo e reimporte:
#    (01/12/2026 ~03:00, build da v1.0.3: a CA GIROU DE NOVO —
#    8F:55:BF:... substituída por 25:F4:E4:AE:41:17:98:B3:23:2A:17:CF:
#    A2:7D:A7:FD:0E:FB:D3:02:E8:AE:6B:F1:A3:FE:A2:63:B9:84:CF:0B.
#    Reimportada do mesmo caminho; build passou em seguida.)
#    keytool -delete -alias hatch-sandbox-egress-ca -keystore
#    $JAVA_HOME/lib/security/cacerts -storepass changeit &&
#    keytool -importcert -alias hatch-sandbox-egress-ca -file
#    /run/hatch/egress-tls/hatch-egress-ca.pem -keystore
#    $JAVA_HOME/lib/security/cacerts -storepass changeit -trustcacerts
#    -noprompt. Se o JDK for substituído, reimporte a CA antes de buildar.
#    JDK nesta VM: /home/hatch/jdk17 (não /usr/lib/jvm/...); é preciso
#    exportar JAVA_HOME=/home/hatch/jdk17 e PATH=$JAVA_HOME/bin:$PATH,
#    pois o script só testa `command -v java`.
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:--Djava.net.preferIPv4Stack=true}"
export GRADLE_OPTS="${GRADLE_OPTS:--Djava.net.preferIPv4Stack=true}"

if ! command -v java >/dev/null 2>&1; then
  echo "ERRO: Java não encontrado. Instale o JDK 17 e defina JAVA_HOME." >&2
  exit 1
fi
if [ ! -d "$ANDROID_HOME" ]; then
  echo "ERRO: ANDROID_HOME não aponta para um SDK válido: $ANDROID_HOME" >&2
  exit 1
fi

# Senha atual do proxy de egress -> /root/.gradle/gradle.properties
# (Gradle lê o user home de Java, que aqui é /root, não $HOME.)
if [ -n "${https_proxy:-}" ]; then
  PASS="$(printf '%s' "$https_proxy" | sed -E 's|.*://[^:]+:([^@]+)@.*|\1|')"
  mkdir -p /root/.gradle
  cat > /root/.gradle/gradle.properties <<EOF
systemProp.http.proxyHost=hatch-egress-proxy
systemProp.http.proxyPort=3128
systemProp.http.proxyUser=hatch-runtime
systemProp.http.proxyPassword=$PASS
systemProp.https.proxyHost=hatch-egress-proxy
systemProp.https.proxyPort=3128
systemProp.https.proxyUser=hatch-runtime
systemProp.https.proxyPassword=$PASS
systemProp.http.nonProxyHosts=localhost|127.0.0.1
systemProp.https.nonProxyHosts=localhost|127.0.0.1
systemProp.org.gradle.internal.http.socketTimeout=180000
systemProp.org.gradle.internal.http.connectionTimeout=60000
org.gradle.jvmargs=-Xmx1536m -Djava.net.preferIPv4Stack=true
org.gradle.daemon=true
EOF
  chmod 600 /root/.gradle/gradle.properties
fi

# Gradle local (o wrapper tentaria baixar a distribuição e falharia).
GRADLE_BIN="/home/hatch/gradle-8.11.1/bin/gradle"
if [ ! -x "$GRADLE_BIN" ]; then
  echo "AVISO: Gradle local não encontrado em $GRADLE_BIN; tentando ./gradlew." >&2
  GRADLE_BIN="./gradlew"
fi

"$GRADLE_BIN" --stop >/dev/null 2>&1 || true
"$GRADLE_BIN" bundleRelease --max-workers=1 --stacktrace

AAB="app/build/outputs/bundle/release/app-release.aab"
if [ -f "$AAB" ]; then
  echo "AAB gerado: $AAB"
  ls -lh "$AAB"
else
  echo "ERRO: AAB não foi gerado." >&2
  exit 1
fi
