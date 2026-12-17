# Ponto e Extras — Android

Aplicação Android do **Ponto e Extras** para registar o trabalho diário e as
horas extraordinárias, preencher a folha Excel da empresa e manter uma cópia
automática no Google Drive.

- **Aplicação:** `pt.horasextra`
- **Android:** 10 ou mais recente (minSdk 29)
- **Download:** ver [Releases](../../releases/latest)
- **Versão web (PWA):** https://fincape.github.io/ponto-e-extras/ · [código](https://github.com/fincape/ponto-e-extras)
- **Página de instalação/partilha (PWA + APK):** https://fincape.github.io/ponto-e-extras/instalar.html

## Funcionalidades

- Picagem de entrada e saída, correção de dias, notas, folgas, férias, baixas
  e feriados.
- Picagem automática por GPS: sair do raio do trabalho pica a entrada; voltar
  pergunta se a jornada terminou.
- Alarmes e notificações do Android para horas extraordinárias e jantar.
- Widget no ecrã inicial com contador até às 9 horas, hora de saída prevista e
  botão de picagem.
- Importação e preenchimento da folha Excel da empresa.
- Cópias automáticas locais em `Downloads/Horas Extra/backups`.
- Cópia automática no Google Drive (opcional, na conta do próprio utilizador).
- Aviso no Android quando é publicada uma versão mais recente nas Releases.

## Google Drive

A ligação fica em **Definições → Cópia automática no Google Drive**. Ao tocar
em **Ligar Google Drive**, a app abre o browser na página de autorização,
recebe o consentimento e guarda o backup na pasta privada `appDataFolder` do
Drive de quem está a usar a app. Os outros ficheiros do Drive não são visíveis
para a aplicação.

A página de login usada pelo APK está publicada em
<https://fincape.github.io/ponto-e-extras-oauth/>. O cliente OAuth é o
mesmo do projeto Google Cloud já existente.

O token de acesso tem a duração habitual do Google. Quando expira, a app mostra
**Reconectar Google Drive**; depois de reconectar, o envio automático retoma.

## Dados e privacidade

Os dados de trabalho ficam guardados no telemóvel, num ficheiro privado da app;
as cópias locais ficam em `Downloads/Horas Extra/backups`. Sem o Google Drive
ligado, nada é enviado para a internet. A folha Excel da empresa é lida e
preenchida localmente.

## Compilar

Pré-requisitos: JDK 21, Android SDK com `platforms/android-34/android.jar` e
`build-tools` recente. O script não usa Gradle; segue o mesmo pipeline da app
(`aapt2` → `javac` → `d8` → `zipalign` → `apksigner`).

```bash
export ANDROID_SDK_ROOT="$HOME/android-sdk"
export KEYSTORE_PASS='...'        # password da keystore (não versionar)
# opcional: export KEY_PASS='...' # se for diferente
# opcional: export KEYSTORE=/caminho/horas-extra.jks
bash tools/build-apk-linux.sh -c 80 -n 6.0.7
```

O script lê a keystore de `keystore/horas-extra.jks` (ignorada pelo git) ou de
`KEYSTORE`. **A keystore de assinatura não está no repositório.** Para instalar
por cima de uma versão já publicada é obrigatório usar sempre a mesma chave.

Saída: `build/PontoEExtras-<versão>.apk`.

A app usa apenas APIs do Android (WebView, JSON, HTTPS); não existem
dependências externas do Gradle.
