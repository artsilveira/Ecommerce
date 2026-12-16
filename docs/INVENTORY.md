# Gestão administrativa de estoque

Revisão: 15/12/2026. API, interface, testes e configuração da instância local concluídos. Leitura de stock_movements concedida ao papel ecommerce_app; listagem de variações utiliza as permissões de catálogo existentes.

## Escopo

Consulta de estoque por SKU, busca por nome/SKU, paginação, alerta de disponível inferior a três unidades, histórico e ajustes físicos com motivo e responsável. Inclui produtos, categorias e variações inativos para conferência operacional. Não altera a publicação no catálogo.

Este incremento implementa ajustes de entrada/saída, identificados como ADJUSTMENT. Alteração de preços, reposição vinculada a fornecedor, reembolso e devolução com inspeção permanecem fora desta operação. Venda de balcão está em [COUNTER-SALES.md](COUNTER-SALES.md). Ajuste não cria pedido, pagamento ou movimento SALE.

A aplicação utiliza product_variants e stock_movements existentes, sem DDL ou migrações de inicialização.

## API e autorização

Todas as rotas exigem ADMIN ativo, revalidado a cada requisição por SessionGuard. Cliente autenticado recebe 403 ADMIN_REQUIRED; ausência de sessão recebe 401. POST exige origem permitida, cookie HttpOnly e X-CSRF-Token. Respostas JSON UTF-8 e Cache-Control: no-store.

| Método e rota | Resultado |
| --- | --- |
| GET /api/admin/inventory | Página de variações com quantidades e disponibilidade |
| GET /api/admin/inventory/{variantId} | Variação e até 50 movimentações mais recentes |
| POST /api/admin/inventory/{variantId}/adjustments | Ajuste físico e auditoria atômicos |
| GET /api/admin/inventory/{variantId}/adjustments/by-key/{uuid} | Recuperação do ajuste do operador |

Listagem: page inteiro positivo, padrão 1; q de 1 a 160 caracteres após strip; lowStock true ou false, padrão false. Parâmetros desconhecidos, repetidos ou vazios são rejeitados. Busca por trecho sem distinção entre maiúsculas/minúsculas, com acentos significativos; % e _ são literais. Filtros vinculados por JDBC antes da paginação. Ordenação por ID da variação, 20 itens, busca de 21 para hasNext e cálculo de offset em long.

Item: variantId, productId, productName, sku, finish, productActive, variantActive, categoryActive, stockQuantity, reservedQuantity, availableQuantity e lowStock. Disponível = físico - reservado; lowStock considera disponível < 3, inclusive zero e itens fora do catálogo ativo.

Detalhe: item, history e hasMoreHistory. Cada evento inclui id, orderId/performedBy opcionais, nome atual do responsável, movementType, stockDelta, reservedDelta, motivo e data UTC. Histórico decrescente por ID, limitado a 50 eventos; informa a existência de registros anteriores. A leitura usa snapshot REPEATABLE READ.

## Contrato de ajuste

Cabeçalho Idempotency-Key com um único UUID canônico. Corpo JSON estrito de até 8 KiB:

```json
{
  "stockDelta": -2,
  "reason": "Duas unidades avariadas na conferência física."
}
```

stockDelta deve ser número inteiro entre -1000000 e 1000000, diferente de zero. Não aceita string numérica, fração, notação científica ou arredondamento. reason obrigatório, de 1 a 500 unidades UTF-16 após strip, sem controles ou substitutos isolados. Campos adicionais, incluindo performedBy, reservedDelta, stockQuantity e movementType, são rejeitados.

Delta positivo adiciona unidades; negativo remove. É aplicado ao saldo atual sob bloqueio, não substitui o estoque por uma quantidade absoluta exibida anteriormente. O responsável deriva da sessão. Reserva permanece inalterada.

## Transação e concorrência

A operação bloqueia a chave com advisory lock, procura repetição e bloqueia a variação com SELECT FOR UPDATE. Calcula a quantidade final em long antes de converter para integer. Não permite físico inferior ao reservado nem superior a 2147483647.

UPDATE de stock_quantity e INSERT em stock_movements ocorrem na mesma transação. O evento tem movement_type ADJUSTMENT, stock_delta informado, reserved_delta zero, order_id nulo, responsável, motivo, UUID e timestamp padrão. Falha de auditoria reverte o saldo físico.

A disputa com checkout/pagamento/cancelamento utiliza o bloqueio da mesma linha de product_variants. Unidades reservadas permanecem protegidas; duas saídas com chaves diferentes só são aprovadas quando há disponibilidade para ambas.

Mesma chave, operador, variação, delta e motivo normalizado: HTTP 200, replayed true, sem nova movimentação. Nova operação: 201, replayed false. Conteúdo/operador/variação diferentes ou chave de outro tipo de movimento: 409 ADJUSTMENT_IDEMPOTENCY_CONFLICT. Recuperação verifica operador, variação e tipo ADJUSTMENT e retorna o detalhe atual, sem expor UUIDs de outros eventos.

## Interface

Rotas #admin/inventory e #admin/inventory/{variantId}, acessadas por Consultar estoque no painel de pedidos. Busca, estoque baixo, quantidades físicas/reservadas/disponíveis, condição de catálogo e movimentações com data America/Sao_Paulo.

Formulário exige direção, quantidade e motivo; informa que a operação soma/subtrai do saldo atual. Bloqueia envio repetido. Uma confirmação incerta mantém chave e conteúdo imutável em sessionStorage por operador/variação, inclusive após recarga. A tela recupera por chave antes de reenviar o mesmo conteúdo. Não permite iniciar um ajuste diferente enquanto houver confirmação incerta.

Rejeição definitiva por reserva ou limite libera a confirmação e atualiza a consulta. Erros de rede/servidor preservam o conteúdo; o operador pode recuperar ou repetir a confirmação idempotente. Revogação de perfil remove os dados administrativos após revalidação da sessão.

## Permissões e configuração

[INVENTORY-GRANTS.sql](INVENTORY-GRANTS.sql) concede apenas SELECT em stock_movements ao papel ecommerce_app. UPDATE de stock_quantity, INSERT das colunas de auditoria e uso da sequência já integram os privilégios de pagamento/checkout. Não há nova permissão de exclusão, alteração de perfis ou DDL.

Permissão aplicada pelo pgAdmin em casa_das_molduras em 15/12/2026 com conexão de proprietário. A consulta has_table_privilege confirmou SELECT para ecommerce_app. Credenciais de proprietário não integram o runtime.

## Erros

| Código | HTTP | Condição |
| --- | --- | --- |
| INVALID_INVENTORY_QUERY | 400 | Busca, filtros ou página fora do contrato |
| INVALID_VARIANT_ID | 400 | ID não inteiro positivo |
| INVALID_STOCK_ADJUSTMENT | 400 | Corpo, delta ou motivo inválido |
| INVALID_IDEMPOTENCY_KEY | 400 | Chave ausente, repetida ou inválida |
| ADMIN_REQUIRED | 403 | Perfil sem autorização |
| VARIANT_NOT_FOUND | 404 | Variação inexistente |
| ADJUSTMENT_NOT_FOUND | 404 | Operação sem correspondência para operador/variação |
| STOCK_RESERVED | 409 | Saída excede a quantidade disponível |
| STOCK_LIMIT | 409 | Resultado acima do limite integer |
| ADJUSTMENT_IDEMPOTENCY_CONFLICT | 409 | Reutilização divergente de confirmação |
| PAYLOAD_TOO_LARGE | 413 | Mais de 8 KiB |
| UNSUPPORTED_MEDIA_TYPE | 415 | Conteúdo diferente de application/json |

## Validação

Execução em 15/12/2026:

- Suíte Java geral: 310 testes aprovados; um teste de catálogo abortado por ausência de credenciais. Inclui 37 casos novos de transporte/modelos de estoque.
- Suíte frontend: 43 testes aprovados com um worker Chrome headless; sete novos casos de estoque, incluindo proteção de perfil, filtros/paginação, saída, clique duplo, resposta perdida, recarga com confirmação pendente, reservas e revogação. Layout de 360 pixels sem transbordamento.
- Build Java e TypeScript/Vite aprovados.
- Quatro testes JDBC adicionais aprovados em PostgreSQL 18 descartável: saídas concorrentes; disputa com checkout pela última unidade; idempotência concorrente; proteção de reservas; overflow; rollback por falha de FK na auditoria; reconciliação físico/reservas com movimentos; filtros, itens inativos, paginação e limite do histórico.
- Banco casa_das_molduras: backend reiniciado; listagem autenticada retornou oito variações, total físico de 80 unidades e zero reservas. Busca por MARESIA retornou uma variação. Sessão de verificação encerrada. Após aplicação do GRANT, API e interface retornaram três eventos persistidos da variação MARESIA-A3-NATURAL, com 12 unidades físicas e zero reservas. Formulário administrativo e layout de 360 pixels validados; conta CUSTOMER recebeu 403 na listagem e no histórico. Sessões de verificação encerradas e navegador headless fechado. Nenhum ajuste executado.

O teste InventoryRepositoryIntegrationTest é opt-in e requer fixture descartável das tabelas de catálogo, users, orders, order_items, stock_movements e order_history. Não é executado contra as credenciais DB_URL da aplicação. Utiliza exclusivamente localhost:55439/postgres com proprietário inventory_test_owner e papel limitado ecommerce_app. Ativação: INVENTORY_TEST_ALLOW_WRITES=isolated; execução por seleção da classe. A fixture deve conter as restrições de estoque/movimentos e os privilégios descritos no contrato. Instâncias descartáveis devem ser encerradas após a validação.
