# Checkout e pedidos

## Escopo

Revisão autenticada, retirada gratuita ou entrega local, criação transacional de pedido, reserva de estoque por 30 minutos, consulta dos próprios pedidos, cancelamento antes do pagamento e expiração das reservas. Confirmação de pedido não representa pagamento aprovado. Pagamento simulado implementado separadamente conforme [PAYMENTS.md](PAYMENTS.md).

O backend utiliza as tabelas existentes orders, order_items, stock_movements e order_history. Não executa DDL, criação de schema ou migrações. Metadados de colunas e restrições foram inspecionados no PostgreSQL pelo pgAdmin.

## Preparação do ambiente existente

1. No Query Tool de casa_das_molduras, conectado como proprietário, executar o conteúdo de [CHECKOUT-GRANTS.sql](CHECKOUT-GRANTS.sql).
2. Reiniciar Application no IntelliJ, preservando DB_URL, DB_USER e DB_PASSWORD já configuradas.
3. Manter o frontend em http://127.0.0.1:5173. Adicionar produtos ao carrinho e selecionar Ir para o checkout.

Os GRANT são repetíveis, concedem privilégios por operação/coluna e uso das sequências das quatro tabelas. Não concedem criação de objetos, exclusão de dados, atualização de preço ou alteração de estoque físico. Permissões aplicadas na instância casa_das_molduras pelo pgAdmin e backend reiniciado em 14/12/2026.

## API

Todas as respostas usam JSON UTF-8 e Cache-Control: no-store. Parâmetros de consulta não são aceitos nesta versão. POST autenticado exige cookie casa_session, origem permitida e cabeçalho X-CSRF-Token associado à sessão.

| Método e rota | Contrato |
| --- | --- |
| GET /api/checkout/options | Público. pickupFee, centralFee e neighborhoodsFee |
| POST /api/checkout/review | Revalida catálogo/estoque e calcula valores. Sem criar pedido ou reserva |
| POST /api/orders | Confirma a revisão com Idempotency-Key UUID; 201 na criação, 200 na repetição equivalente |
| GET /api/orders | Até 20 pedidos mais recentes do cliente, em ordem decrescente de ID |
| GET /api/orders/{id} | Snapshot do próprio pedido |
| GET /api/orders/by-key/{uuid} | Recupera o próprio pedido pela chave de confirmação |
| POST /api/orders/{id}/cancel | Sem corpo. Cancela pedido PENDING_PAYMENT e libera a reserva; repetição de CANCELLED não libera novamente |

Corpo da revisão:

```json
{
  "items": [{ "variantId": 1, "quantity": 2 }],
  "fulfillmentMethod": "PICKUP",
  "recipientName": "Cliente de Teste",
  "deliveryZone": null,
  "deliveryAddress": null
}
```

Para entrega, fulfillmentMethod é DELIVERY, deliveryZone é CENTRAL ou NEIGHBORHOODS e deliveryAddress é obrigatório. Zona OUTSIDE não permite entrega. Retirada exige endereço e zona nulos ou ausentes.

Revisão retorna items com snapshots comerciais, fulfillmentMethod, recipientName, deliveryZone/deliveryAddress quando aplicáveis, subtotal, shippingFee, total e reviewHash. Confirmação envia o mesmo corpo com reviewHash adicional e cabeçalho Idempotency-Key. Nenhum preço, total, taxa, status ou userId fornecido pelo cliente é aceito como campo de entrada.

Resposta de pedido inclui id, status, createdAt e reservationExpiresAt em ISO-8601 UTC, dados de recebimento, totais e snapshots dos itens. A interface apresenta datas no fuso America/Sao_Paulo.

## Validação e cálculo

JSON estrito, sem campos desconhecidos ou repetidos, com UTF-8 válido e corpo de até 32 KiB. De 1 a 100 variações únicas, IDs positivos no intervalo long e quantidades inteiras de 1 a 99, sem notação decimal/exponencial. Itens são normalizados por ID de variação.

Destinatário: texto de 1 a 150 unidades UTF-16 após strip, sem controles ou substitutos isolados. Endereço: de 1 a 1000 unidades UTF-16 após strip, com quebra de linha permitida. Não há consulta externa de CEP ou validação geográfica automática; a zona é selecionada explicitamente no cenário local.

Categoria, produto e variação precisam estar ativos. Disponibilidade exige stock_quantity - reserved_quantity >= quantity para todos os itens. Preços vêm exclusivamente das variações no PostgreSQL. Cada lineTotal é unitPrice × quantity; subtotal é a soma das linhas e total = subtotal + shippingFee, com BigDecimal em duas casas decimais. Limite técnico do total: R$ 9.999.999.999,99.

Retirada: taxa zero. Centro: R$ 15,00. Bairros: R$ 25,00. Variáveis opcionais SHIPPING_CENTRAL e SHIPPING_NEIGHBORHOODS permitem configurar taxas com até duas casas decimais, de zero a 99.999,99. Mudanças afetam novas revisões; pedidos existentes preservam os valores registrados.

## Consistência e idempotência

reviewHash é SHA-256 de representação canônica do cliente autenticado, itens normalizados, destinatário, recebimento, snapshots comerciais e taxa calculada. Não é credencial nem autorização de compra. Durante a criação, o servidor recalcula a revisão com as variações bloqueadas. Divergência de preço, especificação ou taxa exige nova revisão. A disponibilidade é revalidada separadamente e não integra o hash para permitir alterações de estoque ainda suficientes à compra.

A chave UUID é escopada pelo user_id, protegida pela restrição UNIQUE(user_id, idempotency_key). Um advisory lock transacional serializa confirmações da mesma chave. O request_hash vincula a chave ao conteúdo normalizado e à revisão. Repetição equivalente retorna o pedido existente sem criar itens, reservas ou históricos adicionais; conteúdo divergente retorna IDEMPOTENCY_CONFLICT.

Uma transação abrange pedido, snapshots, incremento de reserved_quantity, movimentos RESERVATION e primeiro histórico PENDING_PAYMENT. As variações são bloqueadas por ID crescente com SELECT FOR UPDATE; atualização condicional também verifica disponibilidade. Falha em qualquer etapa reverte todas as gravações da criação. Não ocorre baixa de stock_quantity nesta etapa.

Cada cliente pode ter no máximo 3 pedidos PENDING_PAYMENT ao mesmo tempo. Um quarto pedido retorna 409 PENDING_ORDERS_LIMIT; a repetição de uma confirmação já criada continua retornando o pedido existente. A contagem usa um advisory lock por cliente na mesma transação da criação, então confirmações simultâneas não ultrapassam o limite.

A revisão não reserva estoque. A concorrência entre clientes é decidida na transação de confirmação. Mudanças no catálogo não reescrevem snapshots de pedidos existentes.

## Cancelamento e expiração

Cancelamento consulta o pedido pelo ID e pelo cliente autenticado, bloqueia a linha e permite apenas PENDING_PAYMENT ou repetição de CANCELLED. A liberação bloqueia variações por ID crescente, reduz reserved_quantity, registra RESERVATION_RELEASE, atualiza o status e acrescenta histórico em uma transação.

Pedidos vencidos são processados ao iniciar o servidor, a cada 30 segundos e antes de operações de criação/consulta/cancelamento. O ciclo verifica até 100 pedidos por execução, com uma transação por pedido. FOR UPDATE SKIP LOCKED permite múltiplas instâncias sem processar simultaneamente a mesma expiração. EXPIRED não produz liberação repetida. Reservas inconsistentes causam rollback, sem correção silenciosa.

O servidor usa uma virtual thread por requisição e um agendador separado para expiração. Falha de banco no agendador é registrada sem interromper a API. Reinicialização não zera estoque nem reservas; o processamento consulta os prazos persistidos.

## Interface

Rotas #checkout, #orders e #order/{id}. Cadastro/login iniciados pelo checkout retornam à revisão e preservam o carrinho. A revisão é invalidada quando recebimento, destinatário, endereço, cliente ou itens são alterados. Somente uma confirmação pode estar em andamento pela interface.

O navegador mantém uma chave UUID em sessionStorage, separada por cliente, para reutilizar a confirmação após falha ou recarga. Nenhum endereço, senha ou token de sessão é gravado nessa chave. A criação requer que esse armazenamento temporário esteja disponível. Resposta de confirmação perdida ou conflito de chave pode ser recuperado por GET /api/orders/by-key/{uuid}.

Após receber um pedido confirmado pelo servidor, a interface retira do carrinho apenas as quantidades incluídas naquele pedido. Falhas preservam os itens. Frete e valores apresentados na revisão vêm do servidor. Nenhum dado real de cartão é solicitado.

## Erros

| HTTP / código | Situação |
| --- | --- |
| 400 INVALID_CHECKOUT | Corpo, itens ou recebimento inválidos |
| 400 INVALID_IDEMPOTENCY_KEY | UUID ausente, repetido ou inválido |
| 400 ORDER_LIMIT_EXCEEDED | Total superior ao limite |
| 401 UNAUTHORIZED | Sessão ausente, expirada, revogada ou conta inativa |
| 403 FORBIDDEN | Origem ou CSRF inválido |
| 404 ORDER_NOT_FOUND | Pedido inexistente ou pertencente a outro cliente |
| 409 ITEM_UNAVAILABLE | Categoria, produto ou variação indisponível |
| 409 INSUFFICIENT_STOCK | Disponibilidade insuficiente |
| 409 CHECKOUT_CHANGED | Revisão desatualizada |
| 409 IDEMPOTENCY_CONFLICT | Chave reutilizada com conteúdo diferente |
| 409 ORDER_NOT_CANCELLABLE | Estado impede cancelamento direto |
| 413 PAYLOAD_TOO_LARGE | Corpo acima de 32 KiB |
| 415 UNSUPPORTED_MEDIA_TYPE | Content-Type diferente de application/json |
| 500 INTERNAL_SERVER_ERROR | Falha de infraestrutura; resposta sem detalhes SQL |

## Evidências de validação

- Suíte Java: 226 testes aprovados; um teste de integração de catálogo abortado por ausência de credenciais no processo de testes.
- Suíte de navegador: 21 testes aprovados, incluindo seis fluxos de checkout; build TypeScript/Vite aprovado e inspeção visual em desktop/celular.
- PostgreSQL 18 temporário e isolado: estruturas transacionais derivadas dos metadados inspecionados, com restrições de integridade e o mesmo script de privilégios do papel ecommerce_app. Verificados replay concorrente, isolamento por cliente, snapshots, revisão desatualizada, rollback de falha injetada após gravação parcial, disputa por estoque, cancelamento/expiração idempotentes e reconciliação dos movimentos com as reservas.
- A instância temporária foi encerrada após os testes. O banco casa_das_molduras não recebeu pedidos, mudanças de estoque ou permissões por essa validação. Na instância existente, foram validadas opções de entrega, revisão autenticada e consulta dos próprios pedidos após aplicação das permissões e reinício. Teste integrado executado em 14/12/2026 com a conta de demonstração: pedido #1 criado com HTTP 201; repetição da confirmação retornou HTTP 200 e o mesmo ID; disponibilidade da variação passou de 12 para 11 unidades. Cancelamento e sua repetição retornaram CANCELLED, com disponibilidade restaurada para 12. Total registrado: R$ 69,90. Pedido e históricos preservados; nenhuma cobrança realizada.
- Teste JDBC repetível: CheckoutRepositoryIntegrationTest cobre disputa pela última unidade, recusa sem alterar o prazo, aprovação única, expiração com liberação da reserva, recuperação por nova instância após reinício, preservação de itens após desativação do catálogo e isolamento entre clientes. Opt-in: criar o banco checkout_test no cluster descartável, aplicar checkout-fixture.sql, CHECKOUT-GRANTS.sql e PAYMENT-GRANTS.sql e definir CHECKOUT_TEST_ALLOW_WRITES=isolated.
