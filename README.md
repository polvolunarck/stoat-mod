# ⚠️ stoat-mod — modificações no Stoat Android (reorganizado)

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
- Relay de push (sem serviço permanente, opcional): `relay/` é um Cloudflare Worker cego (Web Push → FCM) para qualquer conta — cada aparelho gera as chaves Web Push localmente, registra o próprio endpoint na própria sessão do Stoat (`/push/subscribe`) e descriptografa no aparelho (RFC 8291); o relay guarda só o pacote fechado por minutos e acorda o app via FCM com um id, sem senha/sessão/conteúdo de ninguém. No app: Configurações → Notificações → Relay de push (colar a URL do Worker e "Salvar e registrar"); o serviço permanente só deixa de ser o padrão com relay configurado **e** registro confirmado, e dá para voltar a ele na mesma tela ("Manter serviço permanente mesmo assim" / "Desativar relay"). Sem relay configurado, o comportamento atual fica intacto. Deploy e prova em modo captura: ver `relay/README.md` (testes locais: `npm test` em `relay/`).
  - Checklist para colocar no ar (contas do dono do mod): (1) Firebase gratuito: criar projeto, adicionar app Android `chat.revolt.mod`, baixar `google-services.json` e gerar a chave de service account; (2) Cloudflare: criar o KV (`wrangler kv namespace create RELAY_KV`), copiar `relay/wrangler.toml.example` para `wrangler.toml` com o id, `wrangler secret put FCM_SERVICE_ACCOUNT` com o JSON da service account (sem esse secret o relay roda em **modo captura**: guarda o pacote e registra a chegada, mas não acorda o app — é assim que se prova a entrega do servidor oficial antes de confiar no caminho completo), `wrangler deploy` e conferir `GET /healthz`; (3) no app, salvar a URL do Worker e registrar. Segredos nunca neste repo.
  - Limite atual do build: o workflow usa `google-services.json.example` do upstream (com o package trocado), então **token FCM real não sai dele** — o registro no relay só confirma depois que o build passar a injetar o `google-services.json` real via secret do GitHub Actions, mudança de workflow planejada para a fase do deploy (com o Firebase criado). Até lá, sem relay confirmado o app continua no serviço permanente, como hoje. Force-stop do Android continua bloqueando FCM até reabrir o app.
