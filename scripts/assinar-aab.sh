#!/usr/bin/env bash
# assinar-aab.sh — Minha Saúde 360°
# Verifica a assinatura do AAB gerado e mostra os certificados.
# O AAB já sai assinado pelo Gradle quando keystore.properties existe
# (ver app/build.gradle.kts). Este script apenas CONFERE a assinatura.
# Requer: JDK (jarsigner) e apksigner (Android SDK build-tools).
set -euo pipefail
cd "$(dirname "$0")/.."

AAB="app/build/outputs/bundle/release/app-release.aab"
[ -f "$AAB" ] || { echo "ERRO: AAB não encontrado em $AAB. Gere-o com bash scripts/build-aab.sh" >&2; exit 1; }

echo "== Verificação com jarsigner =="
jarsigner -verify -verbose -certs "$AAB" | head -40

if command -v apksigner >/dev/null 2>&1; then
  echo
  echo "== Verificação com apksigner (recomendado pelo Google) =="
  apksigner verify --verbose --print-certs "$AAB"
else
  echo
  echo "AVISO: apksigner não encontrado no PATH. Adicione o build-tools do Android SDK ao PATH para verificação completa."
fi

echo
echo "Assinatura conferida: $AAB"
ls -lh "$AAB"
