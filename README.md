# ⚠️ stoat-mod — só as modificações no app Stoat Android

> **Este repositório NÃO é o app original.**
> Ele contém **apenas os arquivos que foram modificados** no app oficial do
> Stoat, alterados por **polvolunarck** com ajuda de IA.
>
> **🌍 Fonte / projeto original: [stoatchat/for-android](https://github.com/stoatchat/for-android)**
> — é de lá que vem todo o resto do código. Este repo é uma **modificação**
> (fork modificado) desse projeto, não o projeto em si.

## 📦 O que tem aqui

| Arquivo | O que foi modificado |
|---|---|
| [`app/build.gradle.kts`](app/build.gradle.kts) | `applicationId = chat.revolt.mod` para coexistir com o original; dependência UnifiedPush/ntfy **removida** |
| [`app/src/main/res/values/strings.xml`](app/src/main/res/values/strings.xml) | Nome exibido "Stoat Mod" (o original continua "Stoat") |
| [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml) | Serviço keep-alive, receiver de boot e permissões `FOREGROUND_SERVICE_SPECIAL_USE` / `RECEIVE_BOOT_COMPLETED`; serviço `UnifiedPushService` removido |
| `app/src/main/java/chat/stoat/c2dm/UnifiedPushService.kt` | **Removido** — nada de ntfy/UnifiedPush sobra no mod |
| [`app/src/main/java/chat/stoat/c2dm/RealtimeNotifier.kt`](app/src/main/java/chat/stoat/c2dm/RealtimeNotifier.kt) | **Novo**: `ActiveChannel` + `RealtimeNotifier.handle()` — cria a notificação local sem depender da tela do chat |
| [`app/src/main/java/chat/stoat/services/RealtimeKeepAliveService.kt`](app/src/main/java/chat/stoat/services/RealtimeKeepAliveService.kt) | Serviço em primeiro plano ("Stoat conectado") que escuta o websocket, faz login/reconexão sozinho se o processo foi recriado e repassa os frames ao `RealtimeNotifier` |
| [`app/src/main/java/chat/stoat/services/BootReceiver.kt`](app/src/main/java/chat/stoat/services/BootReceiver.kt) | **Novo**: religa o serviço após `BOOT_COMPLETED` |
| [`app/src/main/java/chat/stoat/c2dm/HandlerService.kt`](app/src/main/java/chat/stoat/c2dm/HandlerService.kt) | Push robusto: não descarta mensagem por falta de `image`/`body`, monta a notificação fora da main thread, `onNewToken` à prova de falha, filtro por nível de notificação, `postMessageNotification()` compartilhada |
| [`app/src/main/java/chat/stoat/screens/chat/ChatRouterScreen.kt`](app/src/main/java/chat/stoat/screens/chat/ChatRouterScreen.kt) | `fetchToken()` + `subscribePush()` no login e em toda abertura do chat; `fcmToken` só após subscribe OK; inicia o keep-alive e publica o canal ativo em `ActiveChannel`. O listener antigo da tela foi removido (agora é o serviço que escuta) |
| [`app/src/main/java/chat/stoat/screens/settings/NotificationsSettingsScreen.kt`](app/src/main/java/chat/stoat/screens/settings/NotificationsSettingsScreen.kt) | Toggle que explica por que o push está desligado + **correção do texto sobreposto** (`Column` no `supportingContent`); bloco do ntfy removido |
| [`app/src/main/java/chat/stoat/screens/settings/SettingsScreen.kt`](app/src/main/java/chat/stoat/screens/settings/SettingsScreen.kt) e [`MainActivity.kt`](app/src/main/java/chat/stoat/activities/MainActivity.kt) | Parar o serviço keep-alive no logout |
| [`app/src/main/java/chat/stoat/composables/chat/MessageField.kt`](app/src/main/java/chat/stoat/composables/chat/MessageField.kt) | Botão de microfone liberado (a condição do experimento interno foi removida) |
| [`app/src/main/java/chat/stoat/composables/voice/VoiceSheet.kt`](app/src/main/java/chat/stoat/composables/voice/VoiceSheet.kt) | Botões de **tela cheia** e de **assistir com o chat** sobre o tile da transmissão |
| [`app/src/main/java/chat/stoat/composables/voice/StreamChatLayout.kt`](app/src/main/java/chat/stoat/composables/voice/StreamChatLayout.kt) | **Novo**: layout Kick — vídeo em cima + chat embaixo (vertical) ou vídeo à esquerda + chat à direita (horizontal) |
| [`app/src/main/java/chat/stoat/voice/VoiceCallManager.kt`](app/src/main/java/chat/stoat/voice/VoiceCallManager.kt) e [`ChannelScreen.kt`](app/src/main/java/chat/stoat/screens/chat/views/channel/ChannelScreen.kt) | Guardam qual transmissão está sendo assistida e enrolam o chat no `StreamChatLayout` |
| [`app/src/main/res/values/ic_launcher_background.xml`](app/src/main/res/values/ic_launcher_background.xml), [`drawable/ic_launcher_foreground.xml`](app/src/main/res/drawable/ic_launcher_foreground.xml) e `mipmap-*/ic_launcher*.webp` | Ícone do app com **cores invertidas** |
| [`app/src/main/java/chat/stoat/activities/voice/ScreenShareActivity.kt`](app/src/main/java/chat/stoat/activities/voice/ScreenShareActivity.kt) | **Novo**: activity imersiva que mostra a tela compartilhada inteira (estilo Discord), com seletor de qualidade (baixa/média/alta) e botão de janela flutuante (PiP) |
| [`core/api/src/commonMain/kotlin/chat/stoat/api/settings/NotificationSettingsProvider.kt`](core/api/src/commonMain/kotlin/chat/stoat/api/settings/NotificationSettingsProvider.kt) | `NotificationLevel` (`all` / `mention` / `none` / `muted`), `shouldNotify()` e `setServerLevel()` (salvo nas configurações sincronizadas da conta) |
| [`app/src/main/java/chat/stoat/sheets/ServerContextSheet.kt`](app/src/main/java/chat/stoat/sheets/ServerContextSheet.kt) | Seletor **Todas as mensagens / Apenas @menções / Nada** no menu de contexto do servidor |
| [`shared/src/commonMain/composeResources/values/strings.xml`](shared/src/commonMain/composeResources/values/strings.xml) e [`values-pt-rBR/strings.xml`](shared/src/commonMain/composeResources/values-pt-rBR/strings.xml) | Textos novos (erro de push, níveis de notificação, keep-alive) |

Também está aqui o **patch completo** dessas alterações:
**[`stoat-mod.patch`](stoat-mod.patch)** (diff contra o original).

## 🔧 Como aplicar no projeto original

```bash
git clone https://github.com/stoatchat/for-android.git
cd for-android
git apply /caminho/para/stoat-mod.patch        # se reclamar: git apply --3way stoat-mod.patch
```

O patch cria `RealtimeKeepAliveService.kt`, `RealtimeNotifier.kt`,
`BootReceiver.kt`, `ScreenShareActivity.kt` e `StreamChatLayout.kt`, e altera os
demais arquivos da tabela. Inclui também os binários do ícone invertido.

Depois é só buildar:

```bash
export ANDROID_HOME=<seu-android-sdk>
./gradlew assembleRelease \
  --build-cache --parallel --max-workers=2 \
  -x :app:uploadSentryProguardMappingsRelease
```

> Lembrete: o APK sai **sem assinatura** — é preciso assinar com o seu keystore
> (`apksigner sign --ks ...`) antes de instalar, senão o Android avisa
> *"o pacote parece ser inválido"*.

## 📲 Instalando e atualizando

O mod usa um **package name diferente** (`chat.revolt.mod`, app "Stoat Mod"),
então ele instala **lado a lado** com o Stoat original (`chat.revolt`). Não é
preciso desinstalar nada: os dois ficam na gaveta ao mesmo tempo.

Os APKs dos Releases são assinados com um keystore **fixo** deste repositório
(`signing/mod-keystore.jks.b64`). Por isso, para atualizar de uma build anterior
do mod basta instalar o APK novo por cima — **não precisa desinstalar**.

Cada Release traz no corpo o **histórico de commits desde o release anterior**,
o package name, o commit exato, o commit base e o SHA-256 do APK.

## 🔔 Sobre as notificações

O `google-services.json` do projeto original é um **placeholder**: o Firebase
não registra o aparelho e, mesmo com outro projeto Firebase, o servidor do
Stoat envia pushes com as **credenciais dele**. Por isso:

- sem um distribuidor, a única forma de receber com a tela apagada é o próprio
  Stoat continuar rodando: o **serviço em primeiro plano** mantém o processo e
  o websocket vivos e gera a notificação local;
- o serviço escuta os frames direto do `StoatAPI.wsFrameChannel` (não depende da
  tela) e, se o Android recriar o processo, ele faz login e reconecta sozinho;
- no celular, abra **Configurações → Apps → Stoat → Bateria → Sem restrições**
  e ative a **inicialização automática** se o fabricante oferecer essa opção.
  Não use **Forçar parada**: isso mata tudo até você abrir o app de novo.

Para esconder a notificação fixa "Stoat conectado": segure a notificação →
**Desativar notificações** da categoria **Conexão** (ou Configurações → Apps →
Stoat → Notificações → desligar só **Conexão**). No Android 14+ também basta
deslizar a notificação para o lado. O serviço continua funcionando.

### 📵 Sem ntfy / UnifiedPush

O suporte a **ntfy/UnifiedPush foi removido**: dependência, serviço, código de
registro, opção nas configurações e strings foram apagados. As notificações com
a tela apagada continuam funcionando pelo **RealtimeKeepAliveService** (desde
que o app não seja forçado a parar).

O padrão é: **todas as mensagens em DMs/grupos, só @menções em canais de
servidor**. Em cada servidor você pode mudar segurando o ícone do servidor →
**Configurações de notificação do servidor**. A escolha é salva na conta e
também vale no Stoat pelo navegador.

## 📝 Resumo das modificações

- **Push que realmente chega ao aparelho** — `HandlerService` não joga fora
  mensagem por falta de `image`/`body`, monta a notificação longa da main
  thread e não descarta só porque `POST_NOTIFICATIONS` não foi concedido.
- **`onNewToken` à prova de falha** — token rotacionado é salvo primeiro e o
  re-subscribe fica protegido.
- **(Re)inscrição no login e ao abrir o chat** — sempre que há permissão;
  `fcmToken` só é gravado após o subscribe dar certo.
- **Notificações locais estilo Discord** (MessagingStyle com avatar, responder,
  marcar como lida) para mensagens recebidas pelo websocket quando você não
  está olhando aquele canal — nunca para suas próprias mensagens.
- **Keep-alive que realmente notifica**: o serviço escuta o websocket e cria as
  notificações mesmo com a tela do chat destruída; reconecta e faz login após
  recriação do processo e volta a rodar depois do reboot.
- **ntfy/UnifiedPush removido por completo** — nenhuma referência sobra no
  código; o keep-alive continua cuidando das notificações com a tela apagada.
- **Níveis de notificação por servidor** aplicados tanto ao websocket quanto
  ao push, com seletor no menu do servidor.
- **Texto sobreposto corrigido** nas configurações de notificação.
- **Compartilhamento de tela em tela cheia** (estilo Discord): durante a chamada,
  um botão no canto do tile da tela compartilhada abre a transmissão inteira em
  uma activity imersiva (barras do sistema escondidas, tela sempre ligada).
  Se a pessoa parar de compartilhar, aparece "Compartilhamento encerrado".
- **Qualidade de visualização**: no topo da tela cheia, o seletor alterna entre
  **Baixa / Média / Alta** (camada de vídeo assinada do LiveKit).
- **Janela flutuante (PiP)**: o botão de janela flutuante minimiza a transmissão
  para o picture-in-picture do Android, permitindo usar outros apps enquanto
  continua assistindo. Toque na janela para voltar à tela cheia.
- **Mensagens de voz liberadas**: o botão de microfone no campo de texto aparece
  para todo mundo (antes exigia o selo de desenvolvedor do Stoat). Gravação,
  cancelamento ao deslizar e player na mensagem já existiam no app.
- **Assistir transmissão com o chat (estilo Kick)**: na chamada, o botão de chat
  no tile da transmissão abre o chat do canal com o vídeo em cima (vertical) ou
  à esquerda (horizontal). Toque no vídeo mostra/esconde os controles; o botão
  de tela cheia e o X para voltar ao chat normal estão no canto. Se a
  transmissão acabar, o chat volta ao layout normal sozinho.
- **Ícone com cores invertidas** (fundo claro, desenho escuro), tanto no ícone
  adaptativo quanto nos PNG/WebP legados.

## 📲 Sobre o APK

O APK é gerado automaticamente pelo
[GitHub Action](.github/workflows/build-apk.yml): ele pega o projeto original
no commit base, aplica `stoat-mod.patch`, compila, assina e publica o arquivo
em **[Releases](../../releases)** (o artifact também fica disponível na aba
*Actions* da última execução).

> **Assinatura:** o Action usa o keystore fixo em
> `signing/mod-keystore.jks.b64`, então todas as builds têm a **mesma chave** e
> instalam como atualização umas das outras.

## 📜 Licença

[GNU AGPL-3.0](LICENCE) — herdada do projeto original
([stoatchat/for-android](https://github.com/stoatchat/for-android)).
Todos os avisos de copyright originais permanecem nos arquivos de origem.

---

<sub>Modificação não oficial · modified with AI by
<a href="https://github.com/polvolunarck">polvolunarck</a> · não afiliado ao
projeto Stoat.</sub>
