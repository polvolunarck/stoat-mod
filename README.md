# ⚠️ stoat-mod — modificações no Stoat Android (reorganizado)


> **stoat-mod é um fork não oficial do Stoat para Android**, feito a partir do app aberto do Stoat, sem afiliação oficial. Funciona para qualquer pessoa/conta ao instalar; versão mais nova: https://github.com/polvolunarck/stoat-mod/releases/latest
Este repositório contém **apenas as modificações** do app oficial [stoatchat/for-android](https://github.com/stoatchat/for-android), mantidas de forma fácil de atualizar.

## Estrutura

- `overlay/`: arquivos **novos** adicionados pelo mod (no mesmo caminho relativo do projeto `for-android`).
- `patches/hooks.patch`: diff **apenas dos arquivos modificados** em relação ao upstream testado (ícones ficam no `overlay/`).
- `UPSTREAM_TESTED`: commit do `stoatchat/for-android` que a última aplicação foi testada/gerada.
- `scripts/apply.sh <pasta-for-android>`: copia `overlay/` sobre o clone e aplica `patches/hooks.patch` com `--3way`. Em conflito, lista os arquivos e falha.
- `scripts/refresh.sh <pasta-for-android> <base-commit>`: regenera `overlay/`, `patches/hooks.patch` e `UPSTREAM_TESTED` a partir do estado atual do repo clonado.
- `signing/`: keystore para assinaturas fixas do mod.
- `relay/`: Cloudflare Worker do relay de push (opcional; ver `relay/README.md`).

## Aplicar em um clone limpo do upstream

```bash
git clone https://github.com/stoatchat/for-android.git
cd for-android
# exemplo: checkout do commit em UPSTREAM_TESTED
git checkout "$(cat /caminho/para/stoat-mod/UPSTREAM_TESTED)"
bash /caminho/para/stoat-mod/scripts/apply.sh .
```

## Build (GitHub Actions)

- Workflow: `.github/workflows/build-apk.yml`
- Gatilhos: `workflow_dispatch` (opcional `upstream_ref`, padrão `dev`), `push` em `main`, e **agendado diariamente** (`cron "17 6 * * *"`).
- O build faz checkout do upstream (`dev` por padrão), aplica o mod via `scripts/apply.sh`, prepara `google-services.json` e `stoatbuild.properties`, compila `assembleRelease` e assina com a keystore em `signing/`.
- Se o agendamento detectar que já existe uma Release cujo corpo menciona o mesmo `Base: stoatchat/for-android@<short>`, pula.
- **Plano B (quando falhar):** o workflow tenta registrar erros (`e:`, `error:`, `Unresolved reference`) nos logs; em caso de falha, corrija em um clone do `for-android`, rode `scripts/refresh.sh`, comite e empurre para novo commit/branch e rode o workflow novamente.

## Notas

- Textos do mod ficam em `values/mod_strings.xml` / `values-pt-rBR/mod_strings.xml` (não nos `strings.xml` originais).
- O Firebase/push do upstream não é usado pelo fluxo do mod (notificações via websocket + serviço em primeiro plano).
- Notificação com o app fechado: o `RealtimeKeepAliveService` é `START_STICKY`, agenda reinício ao fechar pelos Recentes, religa após reboot/atualização do APK e tenta restabelecer a sessão com backoff até a rede voltar. Para funcionar bem, permita as notificações e deixe o uso de bateria do app **sem restrição** (Configurações → Notificações no app explica). Limites do Android: force-stop nas configurações impede qualquer serviço até reabrir o app, e fabricantes agressivos ainda podem matar o serviço; sem Firebase próprio não é push com processo morto por tempo indefinido.
- Economia em background: com o app fechado, frames que não afetam notificação (digitando, reações, voz, membros etc.) são descartados antes de decodificar, o ping só sai após 30s de silêncio, o watchdog roda a cada 5 min e o Ready não reescreve o banco a cada reconexão. Ao reabrir, a reconexão restaura o estado completo. Mesmo assim, websocket permanente custa mais bateria que push via Firebase.
- Otimização máxima (build seguinte ao #53): cold start em background usa sessão leve só-notificação (sem hidratar banco, sem unreads, só a chave `notifications` das settings; a UI faz o login completo ao abrir), Ready/Message/UserUpdate têm parse mínimo em background, mensagem de canal silenciado é descartada no socket antes de acordar o serviço, nenhum handler essencial escreve no banco em background, notificação não baixa avatar/ícone em background (só cache local ou letra), rajada alerta uma vez e atualiza em silêncio, e há contadores da sessão em Configurações → Notificações. O ping continua em 30s de silêncio: sem evidência do timeout do servidor, espaçar arriscaria a notificação. Push de verdade exigiria Firebase próprio (conta/chave do dono do mod) ou um distribuidor UnifiedPush instalado; nenhum dos dois é exigido pelo caminho atual.
- Caixa de menções (tipo a do Discord): cartão **Menções** na Overview com selo de não lidas, lista recente primeiro (avatar, autor, servidor/canal, tempo relativo, prévia), toque abre o canal e pula pra mensagem, e dá pra marcar todas como lidas. Conta menção direta, @everyone, @online, cargo seu (quando o membro está em cache) e resposta com menção. Fonte: menções não lidas do servidor (`ChannelUnread.mentions`, buscadas por ID só ao abrir a tela, com limite) + histórico local registrado no aparelho a partir desta versão (máx. 200, só menção relevante escreve; canal silenciado aparece na lista, mas não conta no selo nem notifica). Limite: a API não tem endpoint global de menções antigas já lidas e varrer todos os canais custaria caro, então histórico antigo já lido **não** é importado; a lista cresce daqui pra frente.
- Não compile pesado no celular; use GitHub Actions.
- Relay de push (sem serviço permanente, **já vem pronto**): funciona para qualquer pessoa que instalar o APK, com qualquer conta: instalar e logar basta — a URL do relay do mod (`https://stoat-mod-push-relay.hhgshsh29.workers.dev`) vem embutida como padrão e o registro é automático ao logar/abrir o app e quando o token FCM renova, para qualquer conta — inclusive ao trocar de conta no mesmo aparelho: a confirmação vale por conta e a inscrição é refeita na sessão nova sozinha. `relay/` é um Cloudflare Worker cego (Web Push → FCM): cada aparelho gera as chaves Web Push localmente, registra o próprio endpoint na própria sessão do Stoat (`/push/subscribe`) e descriptografa no aparelho (o pushd oficial usa hoje o `aesgcm` antigo do draft-ietf-webpush-encryption — salt/chave efêmera nos headers `Encryption`/`Crypto-Key`, que o relay preserva — e o app também aceita `aes128gcm`/RFC 8291 e os payloads completo antigo e enxuto novo); o relay guarda só o pacote fechado por minutos e acorda o app via FCM com um id, sem senha/sessão/conteúdo de ninguém. Em Configurações → Notificações → Relay de push dá para ver o estado num cartão colorido (verde = ativo, vermelho = desativado/não confirmado, âmbar = registrando/aguardando permissão, sempre com o texto do estado), trocar a URL (relay próprio; em branco volta ao padrão), desativar (respeitado: não reativa sozinho) ou manter o serviço permanente mesmo assim. O serviço permanente só deixa de ser o padrão com registro confirmado; se o registro falhar, ele continua como reserva e a tela mostra o estado. Sem permissão de notificações, o estado mostra que está aguardando permissão. Mensagem direta notifica salvo silêncio explícito da própria DM (sem exigir menção); dedupe só marca depois de postar de verdade e o ack do relay só sai com postagem real ou descarte intencional comprovado — falha mantém o pacote para tentar de novo. A tela do relay mostra o último pacote (hora + resultado/motivo, sem conteúdo). Latência: FCM prioridade alta, wake imediato ao guardar o pacote (log de captura depois, via waitUntil), busca imediata ao acordar e foto sem segurar a notificação (cache/fallback imediato, atualização posterior); o debounce de ~1–3 s do servidor do Stoat antes de mandar o push está fora do nosso controle. Deploy/prova em modo captura: ver `relay/README.md` (testes locais: `npm test` em `relay/`).
  - Infra do dono do mod (já no ar): projeto Firebase com app Android `chat.revolt.mod`, Worker + KV na Cloudflare com secret `FCM_SERVICE_ACCOUNT`, e build injetando o `google-services.json` real via secret `GOOGLE_SERVICES_JSON` do GitHub Actions (sem o secret, fallback para o `.example` e o app segue no serviço permanente). Segredos nunca neste repo. Force-stop do Android continua bloqueando FCM até reabrir o app.
