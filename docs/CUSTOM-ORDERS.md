# Aprovação de propostas e encomendas

Revisão: 15/12/2026. API, interface e testes concluídos. Ativação na instância casa_das_molduras pendente: executar [CUSTOM-ORDERS-SETUP.sql](CUSTOM-ORDERS-SETUP.sql) pelo pgAdmin com conexão de proprietário antes de reiniciar Application.

## Escopo

Cliente aprova a versão vigente da proposta do próprio orçamento, escolhe retirada ou entrega e cria uma única encomenda com total, sinal e saldo confirmados (PRD RF10, RN19, RN28, RN30 e RN31). Cliente e administração consultam encomendas e histórico.

Não inclui pagamento simulado do sinal ou do saldo, início de produção, liberação, entrega ou cancelamento. A encomenda nasce em AWAITING_DEPOSIT e permanece nesse estado até o incremento de pagamentos de encomenda. Encomendas não reservam nem baixam variações prontas; insumos são conferidos administrativamente.

A aprovação da proposta registra a aprovação das especificações da versão aprovada. O prazo de produção começa com a confirmação do sinal, evento posterior à aprovação.

## Persistência e permissões

Estruturas novas, criadas por [CUSTOM-ORDERS-SETUP.sql](CUSTOM-ORDERS-SETUP.sql) em uma transação:

custom_orders: id identity PK; quote_id e quote_revision_id com FK composta para quote_revisions(quote_id, id); user_id FK users.id; status padrão AWAITING_DEPOSIT; fulfillment_method, recipient_name, delivery_zone e delivery_address com as mesmas regras de orders; snapshots production_price, production_days e deposit_percentage da revisão aprovada; shipping_fee, total, deposit_amount e balance_amount; idempotency_key UUID; request_hash; created_at.

Restrições: UNIQUE(quote_id) e UNIQUE(quote_revision_id) garantem no máximo uma encomenda por orçamento; UNIQUE(user_id, idempotency_key); total = production_price + shipping_fee; deposit_amount + balance_amount = total; sinal positivo e saldo não negativo; retirada sem zona/endereço e taxa zero; entrega com zona CENTRAL ou NEIGHBORHOODS e endereço não vazio. Situações previstas: AWAITING_DEPOSIT, IN_PRODUCTION, AWAITING_BALANCE, READY_FOR_PICKUP, READY_FOR_DELIVERY, OUT_FOR_DELIVERY, COMPLETED e CANCELLED.

custom_order_history: id identity PK; custom_order_id FK; performed_by opcional; previous_status opcional; new_status; reason não vazio; operation_key UUID UNIQUE; created_at. Estado inicial sem previous_status exige AWAITING_DEPOSIT; demais registros exigem mudança de situação.

ecommerce_app recebe SELECT nas duas tabelas, INSERT apenas nas colunas de criação e USAGE nas sequências custom_orders_id_seq e custom_order_history_id_seq. status não é inserível pelo papel de runtime. Não há UPDATE, DELETE ou DDL. A atualização de quotes.status para APPROVED reutiliza o privilégio de [PROPOSALS-GRANTS.sql](PROPOSALS-GRANTS.sql). Pré-condição: UNIQUE(quote_id, id) em quote_revisions, confirmado na inspeção de 15/12/2026; se ausente, o script falha sem alterar o banco.

## API

| Método e rota | Resultado |
| --- | --- |
| POST /api/quotes/{id}/approval/review | Revisão de total, sinal e saldo, sem gravação |
| POST /api/quotes/{id}/approval | Aprovação e criação da encomenda |
| GET /api/quotes/{id}/custom-order | Encomenda do orçamento do próprio cliente |
| GET /api/custom-orders?page=n | Encomendas do cliente |
| GET /api/custom-orders/{id} | Detalhe e histórico do cliente |
| GET /api/custom-orders/by-key/{uuid} | Recuperação de aprovação por chave |
| GET /api/admin/custom-orders?page=n&status=S | Fila administrativa |
| GET /api/admin/custom-orders/{id} | Detalhe administrativo com cliente e responsáveis |
| GET /api/admin/quotes/{id}/custom-order | Encomenda de um orçamento |

Todas as rotas exigem sessão e retornam Cache-Control no-store. POST exige origem permitida e X-CSRF-Token. Administração exige ADMIN ativo em cada requisição; a administração não aprova propostas. Cliente recebe 404 para orçamento ou encomenda de outro proprietário.

Corpo estrito de até 16 KiB:

```json
{
  "revisionNumber": 2,
  "fulfillmentMethod": "DELIVERY",
  "recipientName": "Bruno",
  "deliveryZone": "CENTRAL",
  "deliveryAddress": "Rua das Flores, 10"
}
```

revisionNumber é a versão exibida ao cliente (inteiro positivo). Retirada exige deliveryZone e deliveryAddress nulos. Nome até 150 e endereço até 1000 unidades UTF-16 após strip, sem controles; o endereço aceita quebras de linha com CRLF normalizado. A aprovação acrescenta reviewHash (64 caracteres hexadecimais minúsculos) retornado pela revisão e exige o cabeçalho Idempotency-Key com UUID. Campos desconhecidos ou repetidos, como total, userId ou depositAmount, recebem 400.

Listagens aceitam page de 1 a 2147483647 (tamanho 20, ordem por ID decrescente, consulta de 21 registros para hasNext); a administração aceita também status do conjunto previsto.

## Cálculo

A revisão lê a última versão da proposta e as taxas de entrega vigentes (SHIPPING_CENTRAL e SHIPPING_NEIGHBORHOODS, mesmas do checkout). Total = preço de produção + taxa de recebimento. Sinal = total × percentual da revisão ÷ 100, arredondado para centavos com HALF_UP; saldo = total − sinal. Exemplos: R$ 206,50 com retirada geram sinal e saldo de R$ 103,25; R$ 73,21 com entrega no Centro geram total R$ 88,21, sinal R$ 44,11 e saldo R$ 44,10.

reviewHash resume cliente, orçamento, revisão, escolhas de recebimento, preço, prazo, taxa, percentual e validade. Se qualquer condição mudar entre a revisão e a aprovação, a aprovação recebe 409 APPROVAL_CHANGED e a interface solicita nova revisão.

## Aprovação, concorrência e recuperação

A aprovação adquire bloqueio consultivo da chave do cliente e consulta a chave. Mesma chave e mesmo conteúdo retornam a encomenda existente com 200 e replayed true; mesma chave com outro conteúdo recebe 409 IDEMPOTENCY_CONFLICT.

Em seguida bloqueia o orçamento com SELECT FOR UPDATE e revalida: orçamento do cliente em RESPONDED, última versão igual a revisionNumber e valid_until posterior ao relógio do banco. A gravação da encomenda, a mudança do orçamento para APPROVED e o histórico inicial ocorrem em uma transação; falha em qualquer etapa desfaz as demais. Aprovações concorrentes com chaves diferentes resultam em uma encomenda e 409 QUOTE_ALREADY_APPROVED para as demais. As restrições UNIQUE do banco são a proteção final.

A interface guarda chave, escolhas e reviewHash em sessionStorage por cliente/orçamento antes do envio. Falha de rede consulta a chave; após recarga, "Recuperar aprovação" reenvia exatamente a mesma confirmação. Erros definitivos limpam a confirmação local e atualizam o orçamento.

## Interface

Detalhe #quote/{id}: com proposta vigente, o cliente informa destinatário e recebimento, revisa total, sinal e saldo e aprova. Versão anterior, validade encerrada ou orçamento em outra situação não exibem o formulário. Orçamento aprovado exibe a encomenda vinculada, também no detalhe administrativo.

Rotas #custom-orders, #custom-order/{id}, #admin/custom-orders e #admin/custom-order/{id}. Acesso por Minha conta → Minhas encomendas e Administração → Consultar encomendas. O detalhe apresenta especificações aprovadas, recebimento, valores e histórico; a versão administrativa inclui cliente e responsável de cada evento.

## Erros principais

- 400 INVALID_APPROVAL, INVALID_IDEMPOTENCY_KEY, INVALID_QUOTE_ID, INVALID_CUSTOM_ORDER_ID, INVALID_CUSTOM_ORDER_QUERY, ORDER_LIMIT_EXCEEDED.
- 401 UNAUTHORIZED; 403 FORBIDDEN/ADMIN_REQUIRED.
- 404 QUOTE_NOT_FOUND, CUSTOM_ORDER_NOT_FOUND.
- 409 PROPOSAL_REVISION_CHANGED: versão diferente da vigente.
- 409 PROPOSAL_EXPIRED: validade encerrada ou orçamento EXPIRED.
- 409 QUOTE_ALREADY_APPROVED: orçamento já possui encomenda.
- 409 QUOTE_NOT_APPROVABLE: orçamento sem proposta, em análise ou cancelado.
- 409 APPROVAL_CHANGED; 409 IDEMPOTENCY_CONFLICT.
- 413 PAYLOAD_TOO_LARGE; 415 UNSUPPORTED_MEDIA_TYPE; 500 genérico sem detalhes SQL.

## Validação

Execução em 15/12/2026, em ambiente de desenvolvimento com JDK 21 (compilação com release 21 por indisponibilidade do JDK 27 nesse ambiente):

- Suíte Java: 366 testes, nenhuma falha, um teste de catálogo abortado por ausência de credenciais. 17 testes HTTP novos de encomendas: escopo da sessão, CSRF/origem, papel ADMIN, chave e hash obrigatórios, corpo estrito, consultas inválidas, ocultação de SQL e arredondamento do sinal.
- Sete testes JDBC de encomendas aprovados em PostgreSQL 16 descartável com CUSTOM-ORDERS-SETUP.sql aplicado: criação única com sinal/saldo e histórico, replay e conflito de chave, taxa de entrega antes do sinal, seis aprovações concorrentes gerando uma encomenda, versão desatualizada, validade encerrada, orçamento alheio/sem proposta/cancelado, mudança de taxa entre revisão e aprovação, rollback conjunto com falha injetada e ausência de UPDATE/DELETE para o papel de runtime.
- Suíte frontend: 61 testes Playwright aprovados, cinco novos de aprovação e encomendas, incluindo clique duplo, perda de resposta com recarga, proposta vencida no servidor e layout de 360 pixels.

Pendente na instância local: executar o script, reiniciar Application e validar a jornada com o orçamento nº 1.

Teste JDBC opt-in: CUSTOM_ORDER_TEST_ALLOW_WRITES=isolated, classe CustomOrderRepositoryIntegrationTest. Utiliza exclusivamente 127.0.0.1:55443/postgres, proprietário custom_order_test_owner e papel limitado ecommerce_app. Cluster novo e descartável deve receber quotes-fixture.sql, QUOTES-SETUP.sql, proposals-fixture.sql, PROPOSALS-GRANTS.sql e CUSTOM-ORDERS-SETUP.sql, nessa ordem. Não executar no banco da loja.
