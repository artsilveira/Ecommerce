# Pagamento com Mercado Pago

Com PAYMENT_MODE=MERCADO_PAGO o cliente paga os pedidos da loja e o sinal e o saldo das encomendas pelo Checkout Pro: o site cria uma preferência de pagamento e leva o cliente para a página do Mercado Pago, onde ele paga com Pix, cartão ou saldo. Dados de cartão não passam pelo site. O pedido só é confirmado quando o backend consulta o pagamento na API do Mercado Pago com o próprio Access Token e encontra o status approved; o navegador nunca informa o resultado.

Boleto fica de fora (excluded_payment_types ticket e atm), porque leva dias e a reserva dura minutos. A preferência expira junto com a reserva do pedido.

Cancelamento pela loja com reembolso continua registrando o reembolso só no sistema; o estorno no Mercado Pago é feito no painel dele.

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

O pagamento não é registrado, e o log mostra um erro com o número dele para estorno manual no painel do Mercado Pago, quando:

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

Cada pagamento vira no máximo uma linha em custom_order_payments (provider MERCADO_PAGO, provider_payment_id único). O sinal aprovado inicia a produção e o saldo aprovado libera a encomenda, na mesma transação e com o mesmo histórico do pagamento simulado. O pagamento não é registrado, e o log mostra um erro para estorno manual, quando o valor é diferente da parcela ou quando a encomenda não está mais aguardando aquela parcela (cancelada, ou parcela já paga por outro pagamento).

GET /api/payments/settings informa ao site qual modo está ativo ({"provider":"MERCADO_PAGO"} ou SIMULATED).

## Banco

db/004-pagamento-mercado-pago.sql adiciona provider e provider_payment_id em payment_attempts, a forma de pagamento WALLET (saldo do Mercado Pago) e as permissões de INSERT dessas colunas. db/005-encomendas-mercado-pago.sql faz o mesmo em custom_order_payments.

## Teste no PC

1. Aplicar db/004 e db/005 no banco da loja como proprietário.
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
