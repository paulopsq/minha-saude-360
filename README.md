# Minha Saúde 360° — Projeto Android (Google Play)

Wrapper Android (WebView) do aplicativo web **Minha Saúde 360°**
— *Sua saúde em suas mãos*.

| Item | Valor |
|---|---|
| Nome | Minha Saúde 360° |
| Pacote | `br.com.minhasaude360` |
| Versão | 1.0.0 (versionCode 1) |
| minSdk / targetSdk | 24 / 35 |
| App web | artifact estático `minha-saude-360deg-2` (publicado) |
| URL pública do app | https://muse.ai/s/minha-saude-360deg-2-xun6xd86h8xbqi/wyo6PUguEE6XFEvrFbLm-jXyjYiWc_66JXjTOFqwKwY |
| Modelo de acesso | 7 dias grátis, depois Premium R$ 14,90/mês |

## Estrutura do projeto

```
minha-saude-360-android/
├── app/
│   ├── build.gradle.kts                 # applicationId, versões, assinatura release
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml          # INTERNET + ACCESS_NETWORK_STATE
│       ├── kotlin/br/com/minhasaude360/MainActivity.kt   # WebView + bridge + offline
│       ├── res/values/                  # strings, cores (teal), tema
│       ├── res/layout/activity_main.xml
│       ├── res/mipmap-*/                # ícones do launcher (48–192 px)
│       └── assets/
│           ├── offline.html             # tela "Você está offline" + Tentar novamente
│           └── android-bridge.js        # referência do bridge JS (window.AndroidBridge)
├── gradle/wrapper/                      # gradle-8.11.1
├── scripts/
│   ├── build-aab.sh                     # gera o AAB de release
│   ├── gerar-chave-assinatura.sh        # cria a chave de upload + keystore.properties
│   └── assinar-aab.sh                   # verifica a assinatura do AAB
├── store-assets/
│   ├── icon-512.png                     # ícone da loja 512×512
│   ├── feature-graphic-1024x500.png     # banner da loja 1024×500
│   └── screenshots/README.md            # como capturar as telas da loja
├── docs/
│   ├── LISTA-LOJA.md                    # título, descrições, categoria, novidades
│   ├── PRIVACIDADE.md                   # política de privacidade (LGPD)
│   └── privacy-policy.html              # versão pronta para publicar na web
└── README.md                            # este arquivo
```

## Pré-requisitos (no computador que vai gerar o AAB)

- **JDK 17** (`java -version` deve mostrar 17)
- **Android SDK** com `platform-35` e `build-tools 35`
  (instale pelo Android Studio: SDK Manager)
- Variável de ambiente: `export ANDROID_HOME=$HOME/Android/Sdk`
- Memória: o build Gradle precisa de pelo menos 2 GB livres.
  **Nesta VM o AAB não foi gerado** (não há Java instalado e só há
  ~180 MB de memória livre). Gere o AAB num computador com mais
  memória ou no Android Studio — ver "Limitação conhecida" abaixo.

## 1. Apontar o WebView para o app (JÁ FEITO em 26/11/2026)

O app web foi publicado como artifact estático (`minha-saude-360deg-2`)
e a URL pública já está configurada em `app/build.gradle.kts`:

```kotlin
buildConfigField("String", "APP_URL", "\"https://muse.ai/s/minha-saude-360deg-2-xun6xd86h8xbqi/wyo6PUguEE6XFEvrFbLm-jXyjYiWc_66JXjTOFqwKwY\"")
```

URL pública: https://muse.ai/s/minha-saude-360deg-2-xun6xd86h8xbqi/wyo6PUguEE6XFEvrFbLm-jXyjYiWc_66JXjTOFqwKwY

> **Atenção:** se o app web for editado depois, é preciso compartilhar
> novamente o artifact para que as mudanças apareçam no mesmo link
> público. O WebView sempre carrega a versão publicada mais recente.

> **Sem conexão**, o app mostra a tela offline local
> (`assets/offline.html`) com o botão **Tentar novamente**.

## 2. Gerar a chave de upload

```bash
bash scripts/gerar-chave-assinatura.sh
```

O script cria `minha-saude-360-upload.keystore` e o arquivo
`keystore.properties` (não versionado). **Faça backup da chave e
das senhas** (gerenciador de senhas + cópia offline). Se a chave de
upload for perdida, é preciso pedir a redefinição no Play Console;
se a chave de assinatura do app for perdida, o app não pode mais ser
atualizado.

> A assinatura do app na Play Store usa o **Play App Signing**: o
> Google guarda a chave de assinatura e você envia os AABs assinados
> com a chave de upload criada aqui.

## 3. Gerar o AAB

```bash
bash scripts/build-aab.sh
# ou diretamente:
./gradlew bundleRelease
```

Saída: `app/build/outputs/bundle/release/app-release.aab`

Confira a assinatura:

```bash
bash scripts/assinar-aab.sh
```

## 4. Conta de desenvolvedor (US$ 25) — CONCLUÍDO em 26/11/2026

A conta de desenvolvedor já foi criada no Play Console com a conta
Google de Paulo (paulorcbezerra@gmail.com) e a taxa única de **US$ 25**
já foi paga. Falta apenas concluir a **verificação de identidade**
(documento com foto), se ainda estiver pendente — a conta só publica
após a verificação aprovada. Preencha também os dados do desenvolvedor
(nome, e-mail de contato, endereço) — alguns ficam visíveis na ficha
da loja.

## 5. Criar o app no Play Console

1. **Criar app** > nome **Minha Saúde 360°** > idioma padrão
   **Português (Brasil)** > tipo **Aplicativo** > **Gratuito**
   (o app é gratuito para baixar; a cobrança é por assinatura
   dentro do app).
2. Em **Configuração do app > Acesso ao app**: o app exige login?
   Se sim, informe uma conta de teste para o revisor do Google.
3. Em **Anúncios**: declare se o app exibe anúncios — **não exibe**.
4. Em **Classificação de conteúdo**: responda o questionário
   (conteúdo livre de violência/sexo; classificação esperada: Livre).
5. Em **Público-alvo**: faixa etária e se o app é direcionado a
   crianças (não é; há perfis de familiares gerenciados por adultos).
6. Em **Segurança dos dados** (formulário obrigatório):
   - O app coleta dados de saúde (sensíveis): medicamentos,
     pressão, glicemia, peso, diagnósticos etc.
   - Finalidade: funcionalidade do app.
   - Os dados são criptografados em trânsito e o usuário pode
     pedir exclusão da conta/dados (ver `docs/PRIVACIDADE.md`).
   - O app **não compartilha dados com terceiros para publicidade**.
7. Em **Política de Privacidade**: cole a URL pública da política
   (`docs/privacy-policy.html` — publique o arquivo em um link
   público antes de enviar).

## 6. Ficha da loja

Em **Presença na loja > Listagem principal**, copie os textos de
`docs/LISTA-LOJA.md` e envie:
- Ícone: `store-assets/icon-512.png`
- Feature graphic: `store-assets/feature-graphic-1024x500.png`
- Capturas de tela: ver `store-assets/screenshots/README.md`
  (mínimo 2 de celular, ideal 4 a 8, 1080×1920).

## 7. Assinatura Premium (dentro do app)

O app já controla o período gratuito de 7 dias e o bloqueio após o
prazo. A cobrança real é feita pelo Google Play:

1. No Play Console, em **Monetização > Produtos de assinatura**,
   crie a assinatura **Premium mensal — R$ 14,90/mês**, com
   **período de avaliação gratuita de 7 dias** (o app já informa os
   7 dias grátis; configure o mesmo período no Play Console para
   não haver divergência).
2. Associe a assinatura ao bloqueio de acesso do app (o botão
   "Já assinei — restaurar assinatura" usa a API de compras do
   Google Play no app publicado).

> Nesta versão web do app não há cobrança real: a tela Premium é
> informativa e avisa que a assinatura será feita pelo Google Play.

## 8. Enviar para revisão

1. Em **Versões > Produção** (ou primeiro em **Teste interno**),
   crie uma versão e envie o AAB (`app-release.aab`).
2. Preencha as **Notas de versão** (ver "Novidades" em
   `docs/LISTA-LOJA.md`).
3. Envie para revisão. A primeira revisão costuma levar de 1 a 7 dias.
4. Acompanhe em **Caixa de entrada** e **Políticas** eventuais
   pedidos de ajuste do Google (comuns para apps de saúde: deixar
   claro que o app não substitui acompanhamento médico — o texto
   da loja já traz esse aviso).

## 9. Após a publicação

- Monitore **Android vitals** (falhas e ANR) e as avaliações.
- Para cada nova versão: aumente `versionCode` (+1) e `versionName`
  em `app/build.gradle.kts`, gere novo AAB e envie.
- **Nunca perca a chave de upload** nem altere o `applicationId`.

## Limitação conhecida (esta VM)

O AAB **não foi gerado aqui**: esta VM não tem Java/JDK nem Android
SDK instalados e tem apenas ~180 MB de memória livre (o Gradle
precisa de ~2 GB). O comando `./gradlew bundleRelease` falha com
`JAVA_HOME is not set and no 'java' command could be found in your PATH`.
O projeto está completo e pronto para gerar o AAB no Android Studio
ou em um computador com JDK 17 + Android SDK 35 instalados.

## Bridge JavaScript (referência)

O app web pode usar `window.AndroidBridge` quando rodar no wrapper:
`getAppVersion()`, `isOnline()`, `retry()`, `shareText(text)` e
`showToast(msg)`. Ver `app/src/main/assets/android-bridge.js`.
