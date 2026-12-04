#!/usr/bin/env bash
# gerar-chave-assinatura.sh — Minha Saúde 360°
# Cria a CHAVE DE UPLOAD (upload key) do Google Play e o arquivo
# keystore.properties usado pelo build de release.
#
# ATENÇÃO: faça BACKUP da chave e das senhas em local seguro
# (ex.: gerenciador de senhas + cópia offline). Se a chave de upload
# for perdida, é preciso pedir a redefinição no Play Console
# (Suporte > Gerenciar chave de assinatura do app) — e se a chave
# de ASSINATURA do app (guardada pelo Google) for perdida, o app
# não pode mais ser atualizado.
set -euo pipefail
cd "$(dirname "$0")/.."

KEYSTORE="minha-saude-360-upload.keystore"

if [ -f "$KEYSTORE" ]; then
  echo "A chave $KEYSTORE já existe. Nada a fazer."
  exit 0
fi

if ! command -v keytool >/dev/null 2>&1; then
  echo "ERRO: keytool não encontrado (vem com o JDK). Instale o JDK 17." >&2
  exit 1
fi

echo "Informe os dados da chave de upload (a senha NÃO aparece ao digitar)."
read -rp "Senha da keystore: " -s STORE_PASS; echo
read -rp "Confirme a senha: " -s STORE_PASS2; echo
[ "$STORE_PASS" = "$STORE_PASS2" ] || { echo "ERRO: senhas diferentes." >&2; exit 1; }
read -rp "Senha da chave (pode ser igual): " -s KEY_PASS; echo
read -rp "Nome completo (ex.: Paulo Ricardo Cosme Bezerra): " NOME
read -rp "Unidade organizacional (ex.: Minha Saúde 360): " UNIDADE
read -rp "Empresa (ex.: Paulo Ricardo Cosme Bezerra): " EMPRESA
read -rp "Cidade (ex.: Natal): " CIDADE
read -rp "Estado (ex.: RN): " ESTADO
read -rp "País (código de 2 letras, ex.: BR): " PAIS

keytool -genkeypair \
  -v \
  -keystore "$KEYSTORE" \
  -alias minha-saude-360-upload \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -storepass "$STORE_PASS" \
  -keypass "$KEY_PASS" \
  -dname "CN=$NOME, OU=$UNIDADE, O=$EMPRESA, L=$CIDADE, ST=$ESTADO, C=$PAIS"

cat > keystore.properties <<EOF
# NÃO VERSIONAR este arquivo (está no .gitignore).
storeFile=$KEYSTORE
storePassword=$STORE_PASS
keyAlias=minha-saude-360-upload
keyPassword=$KEY_PASS
EOF
chmod 600 keystore.properties

echo
echo "Chave criada: $KEYSTORE"
echo "Configuração salva em keystore.properties"
echo "FAÇA BACKUP da chave e das senhas AGORA (gerenciador de senhas + cópia offline)."
echo "Depois, gere o AAB com: bash scripts/build-aab.sh"
