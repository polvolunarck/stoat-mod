# stoat-mod push relay

Relay cego Web Push → FCM para notificação sem o app executando em
segundo plano, para qualquer conta: cada aparelho registra o próprio
endpoint na própria sessão do Stoat. O relay guarda só o pacote
criptografado por minutos e acorda o app via FCM com um id; a
descriptografia é no aparelho. Sem senha/sessão de ninguém aqui.

**Codificação do pushd oficial:** hoje ele usa o `aesgcm` antigo
(draft-ietf-webpush-encryption), não o `aes128gcm` (RFC 8291) — salt e
chave efêmera vêm nos headers `Encryption`/`Crypto-Key`, então o relay
guarda e devolve esses headers junto do pacote (são públicos; o
`Authorization` VAPID nunca é guardado). O app descriptografa os dois
formatos e aceita o payload completo antigo e o enxuto novo. Pacote
`aesgcm` guardado antes dessa correção, sem os headers, não é
recuperável e expira pelo TTL.

Storage: Workers KV (TTL nativo por pacote, sem schema; D1 não é
necessário). Testes locais sem conta Cloudflare: `npm test`
(storage e FCM mockados, 13 testes incl. vetores RFC 8291 §5 e draft-04 §5).

## Deploy (conta do usuário)

1. Firebase: criar projeto gratuito, adicionar app Android
   `chat.revolt.mod`, baixar `google-services.json` (vai no build do
   app, não neste repo), gerar chave de service account
   (Configurações do projeto → Contas de serviço → Gerar nova chave).
2. Cloudflare: `wrangler kv namespace create RELAY_KV`, copiar
   `wrangler.toml.example` para `wrangler.toml` com o id retornado.
3. `wrangler secret put FCM_SERVICE_ACCOUNT` e colar o JSON da
   service account. Sem esse secret o relay roda em **modo captura**
   (guarda o pacote e registra a chegada, mas não acorda o app).
4. `wrangler deploy`. Conferir `GET /healthz` →
   `{"ok":true,"fcm":"configured","captureOnly":false}`.
5. No app: Configurações → Notificações → Relay de push: colar a URL
   do Worker (`https://…workers.dev`) e "Salvar e registrar".
   O serviço permanente só desliga quando o estado virar "Ativo".

## Prova em modo captura (conta do próprio usuário, no app)

Serve para provar a entrega do pushd oficial a endpoint arbitrário
antes de confiar no caminho completo:

1. Subir o Worker **sem** o secret do Firebase (ou com
   `CAPTURE_ONLY=1`): `/healthz` mostra `captureOnly:true`.
2. No app logado na conta do usuário, salvar a URL do relay e
   registrar (estado "configurado, aguardando confirmação" pode virar
   "Ativo" — a confirmação é registro+subscribe, não o wake).
3. Fechar o app e garantir a conta **offline** (sem cliente aberto em
   lugar nenhum; usuário online suprime o push no servidor) e o
   serviço permanente desligado/preferência desligada, senão o
   websocket entrega e o push é suprimido.
4. Gatilho: outra conta/bot menciona o usuário num canal comum ou
   manda DM. Aguardar ~10 s (debounce do servidor ~1–3 s).
5. Conferir a chegada: no app, reabrir (ele busca e descriptografa o
   pacote guardado mesmo sem wake) ou consultar
   `GET /v1/status/<deviceId>` com header `x-device-secret`
   (segredo fica no aparelho; para a prova, o log de captura mostra
   hora, tamanho e headers não sensíveis — corpo nunca é exposto).
   Chegada registrada + notificação ao reabrir = entrega provada.
6. Depois: pôr o secret do Firebase, redeploy, repetir com o app
   fechado — a notificação tem que chegar sem abrir o app.

Limites: force-stop do Android bloqueia FCM até reabrir o app.
Sem Firebase/Worker criados, nada disto entra no ar só com código.
