# Atendimento, cancelamento e reembolso simulado

Revisão: 15/12/2026. API, interface e testes concluídos. Ativação local: executar [SUPPORT-REQUESTS-SETUP.sql](SUPPORT-REQUESTS-SETUP.sql) no pgAdmin como proprietário e reiniciar Application.

## Escopo

Pós-venda do PRD (RF14, RN24 e RN25): cancelamento de pedido pago antes da preparação, cancelamento de encomenda antes do sinal, solicitações de atendimento vinculadas a pedido ou encomenda, análise administrativa, decisão registrada e reembolso. Com pagamento simulado o reembolso também é simulado; pagamento feito pelo Mercado Pago é estornado automaticamente, como descrito em [MERCADO-PAGO.md](MERCADO-PAGO.md#estornos).

## Persistência e permissões

support_requests e refunds já existiam na instância, sem registros, conforme inspeção de 15/12/2026.

support_requests: id identity; user_id; order_id ou custom_order_id, nunca os dois; request_type EXCHANGE, DAMAGE, CANCELLATION, CHANGE ou OTHER; description; status OPEN, UNDER_REVIEW, RESOLVED ou REJECTED; resolution, resolved_by e resolved_at obrigatórios somente nas situações encerradas; created_at.

refunds: id identity; payment_attempt_id ou custom_order_payment_id, nunca os dois; support_request_id opcional; amount positivo; status APPROVED ou DECLINED; failure_code somente na recusa; performed_by; reason; idempotency_key UNIQUE; request_hash; created_at.

[SUPPORT-REQUESTS-SETUP.sql](SUPPORT-REQUESTS-SETUP.sql), em uma transação:

- acrescenta a support_requests idempotency_key, request_hash, decision_key e decision_hash;
- cria índices únicos para a chave do cliente, a chave da decisão, uma solicitação em andamento por pedido ou encomenda e um reembolso aprovado por pagamento;
- concede a ecommerce_app SELECT nas duas tabelas, INSERT por coluna, UPDATE apenas nas colunas de análise e decisão de support_requests e USAGE nas sequências;
- revoga o INSERT em custom_orders.deposit_amount e balance_amount, colunas calculadas pelo banco.

Não há UPDATE nem DELETE em refunds.

## Regras

Cliente cancela diretamente apenas antes do pagamento: pedidos em PENDING_PAYMENT e encomendas em AWAITING_DEPOSIT. A administração também pode cancelar a encomenda nessa situação pelas etapas da encomenda.

Pedido CONFIRMED, pago e ainda não preparado, pode ser cancelado pela administração. A operação registra o reembolso do pagamento aprovado, devolve as peças ao estoque com movimento RETURN, muda o pedido para CANCELLED e grava o motivo no histórico, tudo em uma transação.

Solicitações aceitas por situação:

| Assunto | Pedido | Encomenda |
| --- | --- | --- |
| Cancelamento | Confirmado até pronto | Em produção até pronta |
| Avaria | Em entrega ou concluído | Em entrega ou concluída |
| Troca | Concluído, até 30 dias | Não se aplica |
| Alteração | Não se aplica | Em produção ou aguardando saldo |
| Outro assunto | Pago | Qualquer situação exceto cancelada |

Cada pedido ou encomenda tem no máximo uma solicitação em andamento. A decisão pode resolver ou recusar. Ao resolver, a administração pode reembolsar os pagamentos aprovados ainda não reembolsados. Se o item não estiver concluído, o reembolso também o cancela e registra o motivo no histórico. A reposição de estoque é opcional, exige reembolso, vale só para pedidos e nunca para avaria: peças avariadas não voltam automaticamente ao estoque vendável. Refação e substituição ficam registradas na resolução.

## API

| Método e rota | Resultado |
| --- | --- |
| POST /api/support-requests | Abertura de solicitação |
| GET /api/support-requests?page=n | Solicitações do cliente |
| GET /api/support-requests/{id} | Detalhe do cliente |
| GET /api/support-requests/by-key/{uuid} | Recuperação por chave |
| GET /api/admin/support-requests?page=n&status=S | Fila administrativa |
| GET /api/admin/support-requests/{id} | Detalhe com cliente e responsável |
| POST /api/admin/support-requests/{id}/review | Início da análise |
| POST /api/admin/support-requests/{id}/decision | Decisão |
| GET /api/admin/support-requests/{id}/decision/by-key/{uuid} | Recuperação da decisão |
| POST /api/admin/orders/{id}/cancellation | Cancelamento de pedido pago |
| GET /api/orders/{id}/refunds | Reembolsos do pedido do cliente |
| POST /api/custom-orders/{id}/cancel | Cancelamento da encomenda antes do sinal |

POST exige sessão, origem permitida e X-CSRF-Token. Abertura, decisão e cancelamento de pedido pago exigem Idempotency-Key com UUID. Corpos estritos:

```json
{ "orderId": 9, "customOrderId": null, "requestType": "DAMAGE", "description": "Vidro trincado na entrega." }
```

```json
{ "expectedStatus": "UNDER_REVIEW", "decision": "RESOLVED", "resolution": "Reembolso integral.", "refund": true, "restock": false }
```

```json
{ "expectedStatus": "CONFIRMED", "reason": "Cliente desistiu antes da preparação." }
```

Descrição e resolução aceitam até 2000 caracteres com quebras de linha; o motivo do cancelamento, até 500 em uma linha. O detalhe administrativo do pedido e o detalhe da encomenda passam a incluir refunds; para o cliente, os reembolsos do pedido vêm de GET /api/orders/{id}/refunds.

## Concorrência e recuperação

Abertura bloqueia o pedido ou a encomenda e confere a solicitação em andamento; o índice único parcial é a proteção final. Decisão e cancelamento bloqueiam a chave, a solicitação e o item, conferem a situação esperada e gravam reembolso, estoque, situação e histórico em uma transação. Mesma chave e mesmo conteúdo retornam o resultado existente; conteúdo diferente recebe 409. O índice de um reembolso aprovado por pagamento impede reembolso duplicado.

A interface guarda a chave em sessionStorage. Falha de rede consulta a rota by-key; situação alterada recarrega o detalhe.

## Interface

Cliente: Minha conta → Atendimento (#support), nova solicitação (#support/new, ou pelos links dos detalhes de pedido e encomenda) e detalhe (#support/{id}) com resolução e reembolsos. Encomenda em Aguardando sinal mostra Cancelar encomenda antes do sinal, com confirmação.

Administração: Solicitações de atendimento (#admin/support), detalhe com Iniciar análise e Registrar decisão. Pedido confirmado mostra Cancelar pedido pago. Pedidos e encomendas listam os reembolsos.

## Erros principais

- 400 INVALID_SUPPORT_REQUEST, INVALID_SUPPORT_DECISION, INVALID_ORDER_CANCELLATION, INVALID_IDEMPOTENCY_KEY.
- 404 SUPPORT_REQUEST_NOT_FOUND, ORDER_NOT_FOUND, CUSTOM_ORDER_NOT_FOUND, DECISION_NOT_FOUND.
- 409 SUPPORT_REQUEST_NOT_ALLOWED: assunto não aceito na situação atual, com o motivo.
- 409 SUPPORT_REQUEST_ALREADY_OPEN; SUPPORT_REQUEST_STATUS_CHANGED; SUPPORT_REQUEST_CLOSED.
- 409 NOTHING_TO_REFUND; RESTOCK_NOT_ALLOWED; ORDER_NOT_CANCELLABLE; CUSTOM_ORDER_NOT_CANCELLABLE.
- 409 IDEMPOTENCY_CONFLICT, DECISION_IDEMPOTENCY_CONFLICT, CANCELLATION_IDEMPOTENCY_CONFLICT.

## Validação

Execução em 15/12/2026 com JDK 21:

- Suíte Java: 403 testes, nenhuma falha, um teste de catálogo abortado por ausência de credenciais.
- Seis testes JDBC em PostgreSQL 16 descartável, em banco criado pelos scripts de db/: cancelamento pago com reembolso e reposição únicos, regras de elegibilidade e prazo de troca, avaria sem reposição, cancelamento durante a preparação, encomenda antes e depois do sinal e seis decisões concorrentes gerando um reembolso.
- Suíte frontend: 69 testes Playwright, seis novos de atendimento, cancelamento e reembolso.

Teste JDBC opt-in: bancos descartáveis criados a partir dos scripts numerados, conforme [db/README.md](../db/README.md).
