# Pagamento do sinal, do saldo e etapas da encomenda

Revisão: 15/12/2026. API, interface e testes concluídos. Ativação local: executar [CUSTOM-ORDER-PAYMENTS-SETUP.sql](CUSTOM-ORDER-PAYMENTS-SETUP.sql) no pgAdmin como proprietário e reiniciar Application.

## Escopo

Cliente paga por simulação o sinal e o saldo da própria encomenda (PRD RF10 e RF11). A aprovação do sinal inicia a produção e fixa a data de início; a administração registra as etapas seguintes com motivo, até a conclusão. Não inclui cobrança real. Cancelamento e reembolso estão em [SUPPORT-REQUESTS.md](SUPPORT-REQUESTS.md).

Etapas:

| Situação | Próxima etapa | Quem avança |
| --- | --- | --- |
| AWAITING_DEPOSIT | IN_PRODUCTION, ou CANCELLED | Sinal aprovado, ou cancelamento pelo cliente ou pela administração |
| IN_PRODUCTION | AWAITING_BALANCE, ou READY_FOR_PICKUP/READY_FOR_DELIVERY quando o saldo é zero | Administração |
| AWAITING_BALANCE | READY_FOR_PICKUP ou READY_FOR_DELIVERY, conforme o recebimento | Saldo aprovado |
| READY_FOR_PICKUP | COMPLETED | Administração |
| READY_FOR_DELIVERY | OUT_FOR_DELIVERY | Administração |
| OUT_FOR_DELIVERY | COMPLETED | Administração |

A previsão de conclusão soma production_days dias úteis (segunda a sexta) à data de início da produção no fuso America/Sao_Paulo.

## Persistência e permissões

custom_order_payments já existia na instância, conforme inspeção de 15/12/2026: id identity PK; custom_order_id FK; installment_type DEPOSIT/BALANCE; payment_method PIX/CARD; status APPROVED/DECLINED; amount positivo; idempotency_key e request_hash obrigatórios, UNIQUE (custom_order_id, idempotency_key); failure_code obrigatório somente na recusa; created_at.

[CUSTOM-ORDER-PAYMENTS-SETUP.sql](CUSTOM-ORDER-PAYMENTS-SETUP.sql) não recria a tabela. Em uma transação, cria o índice único parcial de uma aprovação por parcela, o índice de consulta por encomenda e concede a ecommerce_app SELECT, INSERT apenas nas colunas de registro, USAGE na sequência e UPDATE somente em custom_orders.status e custom_orders.production_started_at. Não há DELETE nem UPDATE nos pagamentos.

## API

| Método e rota | Resultado |
| --- | --- |
| GET /api/custom-orders/{id}/payments | Tentativas da encomenda do cliente |
| POST /api/custom-orders/{id}/payments/simulate | Pagamento simulado da parcela em aberto |
| GET /api/custom-orders/{id}/payments/by-key/{uuid} | Recuperação do pagamento por chave |
| POST /api/admin/custom-orders/{id}/transitions | Registro da próxima etapa |
| GET /api/admin/custom-orders/{id}/transitions/by-key/{uuid} | Recuperação da etapa por chave |

POST exige sessão, origem permitida, X-CSRF-Token e Idempotency-Key com UUID. O pagamento usa o mesmo corpo do pagamento de pedidos, {"paymentMethod": "PIX", "outcome": "APPROVED"}. A etapa aceita somente {"expectedStatus", "newStatus", "reason"}, com motivo de até 500 caracteres e corpo de até 8 KiB.

Com PAYMENT_MODE=MERCADO_PAGO a rota simulate responde 404 e o cliente paga pelo Mercado Pago; ver [MERCADO-PAGO.md](MERCADO-PAGO.md#encomendas).

A parcela é definida pelo servidor a partir da situação: AWAITING_DEPOSIT cobra deposit_amount e AWAITING_BALANCE cobra balance_amount. O valor nunca vem do cliente.

## Concorrência e recuperação

Pagamento e etapa bloqueiam a encomenda com SELECT FOR UPDATE. Mesma chave e mesmo conteúdo retornam o registro existente com replayed true; conteúdo diferente recebe 409. O índice único parcial impede duas aprovações da mesma parcela. Etapas conferem expectedStatus e exigem sinal aprovado, e saldo aprovado quando houver saldo, antes de liberar ou concluir.

A interface guarda a chave em sessionStorage por cliente e encomenda. Falha de rede ou conflito de chave consulta a rota by-key; situação alterada recarrega a encomenda e mostra o aviso.

## Interface

Detalhe #custom-order/{id}: em Aguardando sinal ou Aguardando saldo, o cliente escolhe Pix ou cartão e o resultado da simulação. Após o sinal, o detalhe mostra o início da produção e a previsão de conclusão. Detalhe #admin/custom-order/{id}: formulário Operação da encomenda com a próxima etapa permitida e o motivo. Ambos listam as tentativas de pagamento.

## Erros principais

- 400 INVALID_PAYMENT, INVALID_IDEMPOTENCY_KEY, INVALID_CUSTOM_ORDER_TRANSITION.
- 404 CUSTOM_ORDER_NOT_FOUND, PAYMENT_NOT_FOUND, TRANSITION_NOT_FOUND.
- 409 CUSTOM_ORDER_NOT_PAYABLE: nenhuma parcela em aberto.
- 409 CUSTOM_ORDER_STATUS_CHANGED: situação diferente de expectedStatus.
- 409 INVALID_CUSTOM_ORDER_TRANSITION: etapa fora da sequência.
- 409 CUSTOM_ORDER_PAYMENT_REQUIRED: parcela obrigatória sem aprovação.
- 409 PAYMENT_IDEMPOTENCY_CONFLICT, TRANSITION_IDEMPOTENCY_CONFLICT.

## Validação

Execução em 15/12/2026 com JDK 21:

- Suíte Java: 380 testes, nenhuma falha, um teste de catálogo abortado por ausência de credenciais.
- Onze testes JDBC em PostgreSQL 16 descartável, em banco criado pelos scripts de db/: jornada de retirada com sinal, saldo e conclusão; entrega com sinal integral sem saldo; etapas auditadas e idempotentes; pagamentos concorrentes do sinal aprovando uma única vez.
- Suíte frontend: 63 testes Playwright aprovados, dois novos de pagamento do sinal e do saldo, recusa simulada, registro de etapa e conflito de situação.

Teste JDBC opt-in: mesma configuração de [CUSTOM-ORDERS.md](CUSTOM-ORDERS.md), aplicando CUSTOM-ORDER-PAYMENTS-SETUP.sql após CUSTOM-ORDERS-SETUP.sql.
