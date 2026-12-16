# Pagamentos simulados

Este documento trata do modo SIMULATED. O pagamento real está em [MERCADO-PAGO.md](MERCADO-PAGO.md).

## Escopo e ambiente

Pix e cartão à vista exclusivamente simulados, com seleção explícita de aprovação ou recusa na interface. O adaptador SimulatedPaymentGateway não acessa bancos, adquirentes, APIs de cobrança, dados de cartão ou QR de pagamento. O valor é sempre o total integral registrado no pedido.

Pagamento aprovado confirma o pedido, baixa estoque físico e libera a reserva na mesma transação. Pagamento recusado registra tentativa, mantém o pedido aguardando pagamento e preserva a reserva com o prazo original. Cancelamento de pedido confirmado não integra o cancelamento direto do cliente; o cancelamento pela loja com reembolso simulado e as solicitações de atendimento estão em [SUPPORT-REQUESTS.md](SUPPORT-REQUESTS.md).

## Preparação operacional

Permissões adicionais em [PAYMENT-GRANTS.sql](PAYMENT-GRANTS.sql), complementares a CHECKOUT-GRANTS.sql: SELECT e INSERT limitado em payment_attempts, uso da sequência de tentativas e UPDATE de stock_quantity em product_variants. Sem alteração de estrutura, exclusão de histórico ou mudança de preços.

Permissões aplicadas pelo pgAdmin no banco casa_das_molduras em 14/12/2026. Application reiniciado no IntelliJ e leitura autenticada do histórico de pagamentos validada na instância existente.

## Contrato HTTP

| Método e rota | Resultado |
| --- | --- |
| GET /api/orders/{id}/payments | Histórico de tentativas do próprio pedido, ID decrescente; vazio retorna [] |
| POST /api/orders/{id}/payments/simulate | Executa uma tentativa simulada; 201 na criação e 200 no replay |
| GET /api/orders/{id}/payments/by-key/{uuid} | Recupera tentativa pela chave do próprio pedido |

Todas as rotas exigem sessão válida, conta ativa e verificação de propriedade do pedido. POST exige Origin permitido quando informado, X-CSRF-Token válido e um único cabeçalho Idempotency-Key com UUID canônico. Respostas JSON UTF-8 com Cache-Control: no-store. Parâmetros na URL são rejeitados.

Corpo estrito de até 8 KiB:

```json
{
  "paymentMethod": "PIX",
  "outcome": "APPROVED"
}
```

paymentMethod aceita PIX ou CARD; outcome aceita APPROVED ou DECLINED. Campos desconhecidos, duplicados, ausentes, nulos, tipos incorretos, UTF-8 malformado ou JSON adicional são rejeitados. amount, userId, status, dados bancários e campos de cartão não integram o contrato.

Resposta da simulação/recuperação:

- payment: id, orderId, paymentMethod, status, amount, failureCode quando recusado e createdAt.
- order: snapshot atualizado do pedido.
- replayed: identifica recuperação/repetição de tentativa existente.

O histórico retorna apenas os objetos payment. Não expõe request_hash nem a chave de idempotência. Recusa simulada é uma tentativa válida com status DECLINED e failureCode SIMULATED_DECLINE; não é falha HTTP da operação.

## Integridade e concorrência

A transação bloqueia primeiro orders por ID e cliente com SELECT FOR UPDATE. Esse bloqueio serializa aprovações, recusas, cancelamento e expiração do mesmo pedido. A chave é escopada por (order_id, idempotency_key), conforme restrição UNIQUE existente. request_hash SHA-256 vincula versão do simulador, cliente, pedido, método e resultado solicitado.

Repetição equivalente retorna a tentativa persistida e o estado atual do pedido sem executar novamente o adaptador, inserir movimentos ou baixar estoque. Conteúdo divergente com a mesma chave retorna PAYMENT_IDEMPOTENCY_CONFLICT. Chave nova em pedido já confirmado, cancelado ou concluído retorna ORDER_NOT_PAYABLE. O índice único parcial idx_payment_attempts_one_approval impede mais de uma tentativa APPROVED por pedido.

A tentativa usa orders.total, preservando preço e frete do checkout, independentemente de alterações posteriores no catálogo. Na aprovação, as variações do pedido são bloqueadas por ID crescente. Cada atualização reduz stock_quantity e reserved_quantity pela quantidade do snapshot, com condições que exigem saldo suficiente. São registrados movimentos SALE com os dois deltas negativos, estado CONFIRMED e histórico PENDING_PAYMENT → CONFIRMED.

Tentativa, baixa de todos os itens, movimentos, estado e histórico são confirmados juntos. Falha em qualquer etapa reverte toda a tentativa, incluindo baixas parciais. Categorias/produtos desativados após a reserva não reescrevem o pedido; o pagamento utiliza os itens já reservados e seus snapshots.

## Prazo da reserva

O processamento consulta a expiração persistida e o relógio do PostgreSQL. A verificação ocorre após adquirir o bloqueio do pedido e novamente após o adaptador e os bloqueios de estoque, antes de gravar pagamento ou baixa. Uma espera por bloqueio não permite aprovar fora do prazo.

Prazo encerrado libera a reserva, registra EXPIRED e retorna ORDER_EXPIRED sem tentativa de pagamento. A manutenção periódica de reservas permanece ativa. Tentativas recusadas não renovam reservation_expires_at. Replay de tentativa já gravada continua consultável mesmo após alteração posterior do estado do pedido.

## Interface e recuperação

O painel Pagamento simulado integra os detalhes do pedido. Formulário disponível apenas em PENDING_PAYMENT; métodos Pix ou cartão à vista e resultados Aprovar/Recusar. Não há campos de cartão, conta bancária ou CPF. Aprovação e recusa possuem mensagens distintas e histórico de tentativas com método, valor e data.

Uma chave UUID por cliente/pedido é mantida em sessionStorage até uma resposta conclusiva. Nenhuma credencial ou informação bancária é persistida. A chave sobrevive à recarga após erro e é removida após resposta conhecida, permitindo nova tentativa com chave diferente após recusa.

Resposta perdida ou conflito pode ser recuperado pelo endpoint by-key, sem repetir uma baixa. Falhas mantêm a chave para repetição segura. Controles de pagamento e cancelamento são bloqueados durante a operação da interface. Estado atualizado substitui consultas anteriores para impedir que uma resposta atrasada recoloque o pedido como pendente.

## Erros principais

| HTTP / código | Situação |
| --- | --- |
| 400 INVALID_PAYMENT | Método, resultado ou corpo inválido |
| 400 INVALID_IDEMPOTENCY_KEY | Chave ausente, repetida ou fora do formato UUID |
| 401 UNAUTHORIZED | Sessão inválida ou conta inativa |
| 403 FORBIDDEN | Origem ou CSRF inválido |
| 404 ORDER_NOT_FOUND | Pedido ausente ou de outro cliente |
| 404 PAYMENT_NOT_FOUND | Chave sem tentativa no próprio pedido |
| 409 PAYMENT_IDEMPOTENCY_CONFLICT | Chave reutilizada com outro conteúdo |
| 409 ORDER_EXPIRED | Reserva encerrada |
| 409 ORDER_NOT_PAYABLE | Estado do pedido impede nova tentativa |
| 413 PAYLOAD_TOO_LARGE | Corpo superior a 8 KiB |
| 415 UNSUPPORTED_MEDIA_TYPE | Content-Type diferente de application/json |
| 500 INTERNAL_SERVER_ERROR | Infraestrutura/adaptador indisponível, sem detalhes internos na resposta |

## Validação

- Suíte Java: 244 testes aprovados; um teste de integração de catálogo abortado por ausência de credenciais no processo de testes. Novos casos verificam contrato, privacidade, CSRF, rejeição de preço/usuário/dados de cartão no corpo, recusa, replay e erros.
- Suíte frontend: 28 testes aprovados com um único worker, incluindo sete casos de pagamento. Aprovação, recusa seguida de nova tentativa, resposta perdida, chave após recarga, expiração, armazenamento bloqueado, pedido cancelado e apresentação móvel.
- PostgreSQL temporário isolado, com restrições e índices derivados dos metadados reais e o papel limitado ecommerce_app: recusa mantém reserva/prazo, replay concorrente não repete adaptador, aprovação baixa uma única vez, segunda aprovação concorrente é rejeitada e falha após baixa parcial reverte a tentativa inteira. Disputa entre pagamento e cancelamento tem um único vencedor. Vencimento antes/durante o adaptador e após espera por bloqueio de estoque impede aprovação. Movimentos reconciliados com estoque físico e reservado.
- Instância temporária encerrada após testes. Na instância casa_das_molduras, apenas permissões e leitura do histórico foram verificadas nesta entrega; nenhum pedido foi pago ou estoque consumido pela validação.

O adaptador atual é determinístico e local. Integração com um provedor externo exige contrato próprio de processamento assíncrono, confirmação de eventos e reconciliação; não deve substituir a simulação por uma chamada de rede dentro desta transação.
