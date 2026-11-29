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
| [`app/build.gradle.kts`](app/build.gradle.kts) | Dependência `org.unifiedpush.android:connector:3.3.6` |
| [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml) | Declara somente o serviço `UnifiedPushService` (o keep-alive foi removido) |
| [`app/src/main/java/chat/stoat/c2dm/UnifiedPushService.kt`](app/src/main/java/chat/stoat/c2dm/UnifiedPushService.kt) | **Novo**: recebe o Web Push do distribuidor (ntfy), registra o endpoint no Stoat com a chave VAPID do servidor e mostra a notificação estilo Discord com o app fechado |
| [`core/api/src/commonMain/kotlin/chat/stoat/api/StoatAPI.kt`](core/api/src/commonMain/kotlin/chat/stoat/api/StoatAPI.kt) | `pauseRealtime()` fecha o websocket e para os pings; `resumeRealtime()` reconecta; pedidos de reconexão são ignorados enquanto pausado |
| [`core/api/src/androidMain/kotlin/chat/stoat/api/realtime/RealtimeConnectionMonitor.kt`](core/api/src/androidMain/kotlin/chat/stoat/api/realtime/RealtimeConnectionMonitor.kt) | 15s depois que o app sai de primeiro plano, pausa o realtime; ao voltar, cancela o timer e retoma |
| [`app/src/main/java/chat/stoat/c2dm/HandlerService.kt`](app/src/main/java/chat/stoat/c2dm/HandlerService.kt) | Push robusto: não descarta mensagem por falta de `image`/`body`, monta a notificação fora da main thread, `onNewToken` à prova de falha, filtro por nível de notificação, `postMessageNotification()` compartilhada |
| [`app/src/main/java/chat/stoat/screens/chat/ChatRouterScreen.kt`](app/src/main/java/chat/stoat/screens/chat/ChatRouterScreen.kt) | `fetchToken()` + `subscribePush()` no login e em toda abertura do chat; `fcmToken` só após subscribe OK; **notificação local** via websocket com filtro por servidor |
| [`app/src/main/java/chat/stoat/screens/settings/NotificationsSettingsScreen.kt`](app/src/main/java/chat/stoat/screens/settings/NotificationsSettingsScreen.kt) | Toggle que explica por que o push está desligado, botão para escolher o distribuidor UnifiedPush + **correção do texto sobreposto** (`Column` no `supportingContent`) |
| [`app/src/main/java/chat/stoat/screens/settings/SettingsScreen.kt`](app/src/main/java/chat/stoat/screens/settings/SettingsScreen.kt) e [`MainActivity.kt`](app/src/main/java/chat/stoat/activities/MainActivity.kt) | Limpeza do logout sem serviço em primeiro plano |
| [`core/api/src/commonMain/kotlin/chat/stoat/api/settings/NotificationSettingsProvider.kt`](core/api/src/commonMain/kotlin/chat/stoat/api/settings/NotificationSettingsProvider.kt) | `NotificationLevel` (`all` / `mention` / `none` / `muted`), `shouldNotify()` e `setServerLevel()` (salvo nas configurações sincronizadas da conta) |
| [`app/src/main/java/chat/stoat/sheets/ServerContextSheet.kt`](app/src/main/java/chat/stoat/sheets/ServerContextSheet.kt) | Seletor **Todas as mensagens / Apenas @menções / Nada** no menu de contexto do servidor |
| [`shared/src/commonMain/composeResources/values/strings.xml`](shared/src/commonMain/composeResources/values/strings.xml) e [`values-pt-rBR/strings.xml`](shared/src/commonMain/composeResources/values-pt-rBR/strings.xml) | Textos novos (erro de push, níveis de notificação); textos do keep-alive removidos |

Também está aqui o **patch completo** dessas alterações:
**[`stoat-mod.patch`](stoat-mod.patch)** (diff contra o original).

## 🔧 Como aplicar no projeto original

```bash
git clone https://github.com/stoatchat/for-android.git
cd for-android
git apply /caminho/para/stoat-mod.patch        # se reclamar: git apply --3way stoat-mod.patch
```

Aplique sempre o patch: ele contém inclusive a exclusão do antigo
`RealtimeKeepAliveService.kt`.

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

## 🔔 Sobre as notificações

O `google-services.json` do projeto original é um **placeholder**: o Firebase
não registra o aparelho e, mesmo com outro projeto Firebase, o servidor do
Stoat envia pushes com as **credenciais dele**. Por isso:

- com o app aberto, as notificações são geradas **localmente** a partir dos
  frames do websocket;
- **não há mais serviço em primeiro plano**: 15 segundos depois que você sai do
  app, o websocket é fechado de propósito. Assim o servidor te considera
  offline e passa a enviar o push via UnifiedPush/ntfy;
- no celular, abra **Configurações → Apps → Stoat → Bateria → Sem restrições**
  e faça o mesmo pelo **ntfy** (senão o Doze corta a entrega).

### 📵 Notificações com o app totalmente fechado (UnifiedPush / ntfy)

Para receber mensagens mesmo quando o Stoat não está rodando, use um
**distribuidor UnifiedPush**. O recomendado é o **ntfy**:

1. Instale o **ntfy** (F-Droid ou Play Store) e abra o app uma vez.
2. No Stoat: **Configurações → Notificações → Notificações com o app fechado
   (ntfy)** e selecione o ntfy quando o Android perguntar o distribuidor.
3. Volte ao Stoat e ative **Push Notifications** (o app registra o endpoint
   Web Push no servidor do Stoat usando a chave VAPID dele).
4. No Android, liberte bateria sem restrições para **Stoat** **e para o ntfy**.

O `UnifiedPushService` descriptografa o payload que o `pushd` do Stoat envia
(autor, texto, avatar, canal e ID da mensagem) e usa a mesma notificação
**MessagingStyle** com responder/marcar como lida e link direto para o canal.
Os níveis por servidor (`all` / `mention` / `none` / `muted`) também são
respeitados nesse caminho.

> Quando há um distribuidor instalado, o app **não inscreve o token FCM** —
> isso evita que a inscrição Web Push seja substituída no servidor.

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
- **Sem keep-alive**: o websocket é desconectado 15s após sair do app e
  reconectado ao voltar, para o servidor usar o Web Push.
- **UnifiedPush/ntfy**: endpoint Web Push inscrito no Stoat com a chave VAPID
  oficial; notificação estilo Discord mesmo com o app fechado.
- **Níveis de notificação por servidor** aplicados tanto ao websocket quanto
  ao push, com seletor no menu do servidor.
- **Texto sobreposto corrigido** nas configurações de notificação.

## 📲 Sobre o APK

O APK é gerado automaticamente pelo
[GitHub Action](.github/workflows/build-apk.yml): ele pega o projeto original
no commit base, aplica `stoat-mod.patch`, compila, assina e publica o arquivo
em **[Releases](../../releases)** (o artifact também fica disponível na aba
*Actions* da última execução).

> **Assinatura:** sem segredos configurados o Action gera uma chave
> autoassinada nova a cada build — nesse caso **desinstale o APK anterior**
> antes de instalar (o Android não aceita atualizar com outra assinatura).
> Para manter a mesma assinatura entre builds, adicione os *Secrets* do repo:
> `MOD_KEYSTORE_BASE64` (keystore em base64), `MOD_KEYSTORE_PASSWORD` e
> `MOD_KEYSTORE_ALIAS`.

## 📜 Licença

[GNU AGPL-3.0](LICENCE) — herdada do projeto original
([stoatchat/for-android](https://github.com/stoatchat/for-android)).
Todos os avisos de copyright originais permanecem nos arquivos de origem.

---

<sub>Modificação não oficial · modified with AI by
<a href="https://github.com/polvolunarck">polvolunarck</a> · não afiliado ao
projeto Stoat.</sub>
