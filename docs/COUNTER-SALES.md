# Vendas de balcão

Revisão: 16/12/2026. API, interface e testes concluídos. Ativação local: executar [COUNTER-SALES-SETUP.sql](COUNTER-SALES-SETUP.sql) no pgAdmin como proprietário e reiniciar Application.

## Escopo

Registro, pelo ADMIN, de vendas feitas presencialmente na loja (PRD RF12 e RN17). A venda baixa o estoque físico na mesma transação, respeita as reservas dos pedidos online e guarda os itens com nome, SKU, medidas e preço do momento. O pagamento é recebido na loja e apenas registrado: dinheiro, Pix ou cartão. Não inclui cancelamento ou devolução de venda de balcão; correções usam o ajuste de estoque de [INVENTORY.md](INVENTORY.md).

## Persistência e permissões

Não havia tabela de venda de balcão na instância (inspeção de 16/12/2026). [COUNTER-SALES-SETUP.sql](COUNTER-SALES-SETUP.sql), em uma transação:

- cria counter_sales: responsável, nome do cliente opcional, forma de pagamento CASH, PIX ou CARD, total positivo, observação opcional, idempotency_key UNIQUE, request_hash e created_at;
- cria counter_sale_items: snapshot da variação, quantidade e preço positivos, line_total calculado e UNIQUE(counter_sale_id, product_variant_id);
- acrescenta stock_movements.counter_sale_id e o tipo COUNTER_SALE, com estoque negativo, reserva zero e vínculo obrigatório com a venda;
- concede a ecommerce_app SELECT nas duas tabelas, INSERT por coluna, INSERT de stock_movements.counter_sale_id e USAGE nas sequências.

Não há UPDATE nem DELETE em counter_sales ou counter_sale_items. O script deve ser executado uma única vez.

## API

Todas as rotas exigem ADMIN ativo. O registro exige origem permitida, cookie de sessão, X-CSRF-Token e Idempotency-Key.

| Método e rota | Resultado |
| --- | --- |
| GET /api/admin/counter-sales?page | Página de 20 vendas, mais recentes primeiro |
| POST /api/admin/counter-sales | Registra a venda: items (variantId, quantity), paymentMethod, customerName, notes e expectedTotal |
| GET /api/admin/counter-sales/{id} | Venda com itens e disponibilidade atual de cada variação |
| GET /api/admin/counter-sales/by-key/{uuid} | Recupera a venda do mesmo operador pela chave |

## Regras

- De 1 a 50 variações sem repetição, quantidades inteiras de 1 a 1000.
- Disponível = estoque físico menos reservado. Unidades reservadas para pedidos online não podem ser vendidas.
- O preço vem do cadastro da variação. Se o total calculado diferir de expectedTotal, a venda é recusada com o total atual (RN07).
- Cada item gera um movimento COUNTER_SALE com motivo "Venda de balcão #id.", responsável e data (RN17).
- Variações com menos de três unidades disponíveis depois da venda aparecem com alerta.

As variações são bloqueadas em ordem de ID. Mesma chave e mesmo conteúdo retornam a venda existente; conteúdo diferente ou outro operador recebem 409.

## Interface

Pedidos da loja → Vendas de balcão (#admin/counter-sales): lista e Registrar venda de balcão (#admin/counter-sales/new) com busca por produto ou SKU, quantidades, forma de pagamento, cliente e observação opcionais e total. A confirmação fica guardada em sessionStorage até a resposta; falha de rede consulta a rota by-key. Preço ou estoque alterado descarta a confirmação e atualiza os itens. Detalhe em #admin/counter-sales/{id}.

## Erros principais

- 400 INVALID_COUNTER_SALE, INVALID_COUNTER_SALE_QUERY, INVALID_IDEMPOTENCY_KEY, COUNTER_SALE_LIMIT_EXCEEDED.
- 404 COUNTER_SALE_NOT_FOUND, VARIANT_NOT_FOUND.
- 409 INSUFFICIENT_STOCK, COUNTER_SALE_PRICE_CHANGED, COUNTER_SALE_IDEMPOTENCY_CONFLICT.

## Validação

Execução em 16/12/2026 com JDK 21:

- Suíte Java: 453 testes, nenhuma falha, um teste de catálogo abortado por ausência de credenciais.
- Quatro testes JDBC em PostgreSQL 16 descartável (banco catalog_test com o script aplicado): baixa única com snapshot e movimentos, repetição e conflito de chave, reservas preservadas, preço alterado sem gravação, quatro vendas simultâneas da última unidade com uma aprovada e proteção das tabelas e do tipo de movimento.
- Suíte frontend: 80 testes Playwright, cinco novos de balcão. Tela de registro em 360 pixels sem rolagem horizontal.

Teste JDBC opt-in: mesma configuração de [CATALOG-ADMIN.md](CATALOG-ADMIN.md), aplicando em seguida COUNTER-SALES-SETUP.sql.
