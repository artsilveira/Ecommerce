# Pagamento com Mercado Pago

Com PAYMENT_MODE=MERCADO_PAGO o cliente paga os pedidos da loja e o sinal e o saldo das encomendas pelo Checkout Pro: o site cria uma preferência de pagamento e leva o cliente para a página do Mercado Pago, onde ele paga com Pix, cartão ou saldo. Dados de cartão não passam pelo site. O pedido só é confirmado quando o backend consulta o pagamento na API do Mercado Pago com o próprio Access Token e encontra o status approved; o navegador nunca informa o resultado.

Boleto fica de fora (excluded_payment_types ticket e atm), porque leva dias e a reserva dura minutos. A preferência expira junto com a reserva do pedido.

Reembolso de um pagamento feito pelo Mercado Pago (cancelamento pela loja ou decisão de uma solicitação de atendimento) vira estorno automático; ver Estornos abaixo.

## Variáveis

| Variável | Uso |
| --- | --- |
| PAYMENT_MODE | MERCADO_PAGO liga a integração. O padrão continua SIMULATED, que só funciona com endereço local |
| MERCADOPAGO_ACCESS_TOKEN | Access Token da aplicação. No PC, o de teste; no servidor, o de produção. Nunca vai para o Git |
| SITE_URL | Endereço que o cliente abre no navegador, usado para a volta do Mercado Pago. Padrão: APP_ORIGIN. No PC com Vite: http://127.0.0.1:5173 |
| MERCADOPAGO_WEBHOOK_SECRET | Assinatura secreta das notificações. Obrigatória quando SITE_URL não é local |
| MERCADOPAGO_API_URL | Padrão https://api.mercadopago.com. Só muda em testes |

## Como o pagamento é confirmado

1. POST /api/orders/{id}/payments/checkout (sessão, CSRF, corpo vazio) confere que o pedido é do cliente, está aguardando pagamento e dentro do prazo, cria a preferência com external_reference pedido-{id}, o total do pedido e a volta para SITE_URL/pagamento/{id}. Responde 201 com checkoutUrl.
2. Na volta, o site abre o pedido e chama POST /api/orders/{id}/payments/sync, que busca na API os pagamentos com aquela referência e registra os que estão approved, rejected ou cancelled. pending e in_process (Pix ainda não pago, análise) não geram tentativa; o botão "Já paguei, atualizar status" consulta de novo.
3. Com o site publicado, o Mercado Pago também avisa em POST /api/payments/mercadopago/webhook. O backend confere a assinatura x-signature (HMAC-SHA256 de id, request-id e ts com MERCADOPAGO_WEBHOOK_SECRET), consulta o pagamento pelo id na API e registra do mesmo jeito. Sem assinatura válida responde 401; se a API do Mercado Pago falhar responde 502 para o Mercado Pago tentar de novo.

Cada pagamento do Mercado Pago vira no máximo uma linha em payment_attempts (provider MERCADO_PAGO, provider_payment_id único), então notificações repetidas e consultas na volta não duplicam nada. A aprovação usa a mesma transação do pagamento simulado: confirma o pedido, baixa o estoque, registra os movimentos SALE e o histórico.

Um pagamento aprovado não é registrado, e vira um alerta de pagamento para a loja estornar pelo painel do Mercado Pago (ver Alertas de pagamento), quando:

- o valor é diferente do total do pedido;
- o pedido já foi cancelado ou expirou;
- o pedido já tem outro pagamento aprovado.

## Encomendas

A parcela em aberto é paga do mesmo jeito, com uma referência por parcela: encomenda-{id}-sinal e encomenda-{id}-saldo. O servidor decide a parcela pela situação da encomenda (Aguardando sinal ou Aguardando saldo) e o valor vem de deposit_amount ou balance_amount, nunca do navegador. A preferência vale 24 horas.

| Método e rota | Resultado |
| --- | --- |
| POST /api/custom-orders/{id}/payments/checkout | Cria a preferência da parcela em aberto e responde 201 com checkoutUrl |
| POST /api/custom-orders/{id}/payments/sync | Consulta na API os pagamentos das duas referências e devolve a encomenda |

As duas exigem sessão, CSRF e corpo vazio; encomenda de outro cliente recebe 404 e encomenda sem parcela em aberto recebe 409 CUSTOM_ORDER_NOT_PAYABLE. A volta do Mercado Pago é SITE_URL/pagamento/encomenda/{id}. Nesse modo a rota de pagamento simulado da encomenda responde 404.

Cada pagamento vira no máximo uma linha em custom_order_payments (provider MERCADO_PAGO, provider_payment_id único). O sinal aprovado inicia a produção e o saldo aprovado libera a encomenda, na mesma transação e com o mesmo histórico do pagamento simulado. Um pagamento aprovado não é registrado, e vira um alerta de pagamento, quando o valor é diferente da parcela ou quando a encomenda não está mais aguardando aquela parcela (cancelada, ou parcela já paga por outro pagamento).

## Estornos

O cancelamento grava o reembolso como PENDING na mesma transação que cancela o pedido ou a encomenda (e devolve as peças ao estoque, quando é o caso). O reembolso só passa a APPROVED quando o Mercado Pago confirma o estorno; uma falha na API nunca marca o reembolso como feito.

A cada 15 segundos o backend pega os reembolsos pendentes que já podem ser tentados, um por vez com SELECT ... FOR UPDATE SKIP LOCKED, e chama POST /v1/payments/{id}/refunds com o valor e X-Idempotency-Key igual à chave do reembolso. Repetir a chamada com a mesma chave não estorna duas vezes.

| Resposta do Mercado Pago | Resultado |
| --- | --- |
| approved | APPROVED, com o número do estorno |
| in_process ou authorized | Continua PENDING; a próxima tentativa consulta o estorno pelo número |
| rejected ou cancelled | DECLINED |
| Erro 400, 404, 409 ou 422 | Consulta o pagamento: se já está refunded (estorno feito no painel), APPROVED; senão DECLINED |
| Falha de rede, 401, 429 ou 5xx | Continua PENDING, com o erro em last_error |

Cada nova tentativa espera o dobro da anterior, começando em 1 minuto e parando em 6 horas. DECLINED abre um alerta de pagamento: nesse caso o estorno é feito pelo painel do Mercado Pago. Cliente e loja veem o reembolso como Em processamento, Concluído ou Recusado.

Os estornos só rodam com PAYMENT_MODE=MERCADO_PAGO. Pagamentos simulados continuam com reembolso simulado, aprovado na hora.

## Alertas de pagamento

Tudo que precisa de uma ação da loja fica em payment_alerts e aparece em Administração → Alertas de pagamento (#admin/payment-alerts). A lista de pedidos da administração avisa quantos estão pendentes. O log continua com uma linha SEVERE na criação de cada alerta.

| Tipo | Quando |
| --- | --- |
| AMOUNT_MISMATCH | Pagamento aprovado com valor diferente do pedido ou da parcela |
| ORDER_CLOSED | Pagamento aprovado depois do cancelamento ou da expiração |
| DUPLICATE_PAYMENT | Pedido ou parcela já pagos por outro pagamento |
| UNSUPPORTED_PAYMENT | Pagamento aprovado em outra moeda ou com forma que a loja não registra |
| PAYMENT_REVERSED | Pagamento registrado como aprovado ficou refunded ou charged_back no Mercado Pago sem reembolso da loja |
| REFUND_DECLINED | Estorno automático recusado |

Cada combinação de tipo, pagamento e reembolso gera um alerta só, então notificações repetidas não duplicam. Um pagamento que já gerou alerta nunca é registrado depois, mesmo que a encomenda chegue à parcela que ele pagaria. A loja resolve pelo painel do Mercado Pago e marca o alerta como resolvido com uma descrição do que foi feito (POST /api/admin/payment-alerts/{id}/resolve, 1 a 500 caracteres). GET /api/admin/payment-alerts?status=OPEN ou RESOLVED lista os 100 mais recentes. As duas rotas exigem ADMIN; o POST exige CSRF.

GET /api/payments/settings informa ao site qual modo está ativo ({"provider":"MERCADO_PAGO"} ou SIMULATED).

## Banco

db/004-pagamento-mercado-pago.sql adiciona provider e provider_payment_id em payment_attempts, a forma de pagamento WALLET (saldo do Mercado Pago) e as permissões de INSERT dessas colunas. db/005-encomendas-mercado-pago.sql faz o mesmo em custom_order_payments. db/006-estorno-mercado-pago.sql adiciona em refunds a situação PENDING e as colunas provider, provider_refund_id, attempts, last_error, next_attempt_at e updated_at, troca os índices de um reembolso aprovado por pagamento para contar também os pendentes e dá a ecommerce_app UPDATE só nessas colunas de processamento. db/007-alertas-de-pagamento.sql cria payment_alerts, com UPDATE só nas colunas de resolução.

## Teste no PC

1. Aplicar db/004 a db/007 no banco da loja como proprietário.
2. No IntelliJ, em Run > Edit Configurations > Environment variables: PAYMENT_MODE=MERCADO_PAGO, MERCADOPAGO_ACCESS_TOKEN com o Access Token de teste e SITE_URL=http://127.0.0.1:5173. Reiniciar Application.
3. Em Suas integrações > Contas de teste, criar uma conta de teste do tipo Comprador (país Brasil) e anotar o User ID.
4. Numa janela anônima, fazer um pedido com retirada e clicar em "Pagar com Mercado Pago".
5. Pagar com cartão sem entrar em conta: Mastercard 5480 8328 0103 3311, CVV 123, validade 11/30, nome do titular APRO, CPF 12345678909 e, no e-mail, o do comprador de teste (test_user_<User ID>@testuser.com). Com um e-mail ou uma conta real o Mercado Pago recusa com "Uma das partes com as quais você está tentando efetuar o pagamento é de teste". Com o nome OTHE o pagamento é recusado.
6. Voltar para a loja (no PC não há volta automática; abrir SITE_URL/pagamento/{id}). O pedido aparece confirmado.

Para uma encomenda, o caminho é o mesmo a partir do detalhe dela, com "Pagar sinal com Mercado Pago"; a volta no PC é SITE_URL/pagamento/encomenda/{id}.

Validado assim em 16/12/2026: pedido #9 pago com o cartão de teste e confirmado na volta, com a tentativa gravada como MERCADO_PAGO.

No PC não há notificação (o Mercado Pago não alcança 127.0.0.1); a confirmação vem da consulta na volta ou do botão "Já paguei, atualizar status".

## Publicação

Em Suas integrações > aplicação > Webhooks > Configurar notificações, informar https://dominio/api/payments/mercadopago/webhook no modo produção, marcar o evento Pagamentos, salvar e copiar a assinatura secreta para MERCADOPAGO_WEBHOOK_SECRET. Trocar o Access Token pelo de produção. A preferência já pede volta automática e notificação quando SITE_URL usa HTTPS.
