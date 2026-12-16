# Banco de dados — especificação técnica

Versão: 1.1  
Revisão: 19/10/2026  
SGBD: PostgreSQL  
Banco: casa_das_molduras  
Schema: public

## 1. Administração e convenções

Provisionamento manual pelo pgAdmin 4, por interface ou SQL no Query Tool. A aplicação Java utiliza JDBC para acesso ao banco existente e não executa criação automática de schema na inicialização. A estrutura completa, com tabelas, restrições, índices e permissões, está versionada em scripts numerados na pasta db/, conforme [db/README.md](db/README.md).

Tabelas em inglês, no plural, e campos em snake_case. Identificadores de entidade: bigint gerado como identity e chave primária. Valores monetários: numeric com duas casas decimais. Exclusão de registros referenciados é restrita; produtos e categorias suportam desativação lógica.

Esta especificação descreve o contrato de dados do catálogo. Não constitui uma inspeção em tempo real da instância PostgreSQL nem comprova a implantação das estruturas planejadas.

## 2. Dicionário de dados

### categories

| Campo | Tipo | Nulo | Restrição/padrão |
| --- | --- | --- | --- |
| id | bigint | Não | GENERATED ALWAYS AS IDENTITY; PK |
| name | varchar(100) | Não | Nome da categoria |
| slug | varchar(120) | Não | UNIQUE |
| is_active | boolean | Não | DEFAULT true |

### products

| Campo | Tipo | Nulo | Restrição/padrão |
| --- | --- | --- | --- |
| id | bigint | Não | GENERATED ALWAYS AS IDENTITY; PK |
| category_id | bigint | Não | FK categories.id; ON DELETE RESTRICT |
| name | varchar(160) | Não | Nome comercial |
| slug | varchar(180) | Não | UNIQUE |
| description | text | Não | Descrição comercial |
| material | varchar(120) | Não | Composição principal |
| is_featured | boolean | Não | DEFAULT false |
| is_active | boolean | Não | DEFAULT false |

O padrão is_active=false permite cadastro em rascunho. O conjunto de demonstração exige ativação explícita dos produtos após provisionamento das variações válidas.

### product_variants

| Campo | Tipo | Nulo | Restrição/padrão |
| --- | --- | --- | --- |
| id | bigint | Não | GENERATED ALWAYS AS IDENTITY; PK |
| product_id | bigint | Não | FK products.id; ON DELETE RESTRICT |
| sku | varchar(80) | Não | UNIQUE |
| width_cm | numeric(8,2) | Não | CHECK > 0 |
| height_cm | numeric(8,2) | Não | CHECK > 0 |
| measurement_reference | varchar(20) | Não | CHECK IN ('INTERNAL', 'EXTERNAL') |
| finish | varchar(120) | Não | Acabamento/cor |
| price | numeric(12,2) | Não | CHECK > 0 |
| stock_quantity | integer | Não | DEFAULT 0; CHECK >= 0 |
| reserved_quantity | integer | Não | DEFAULT 0; CHECK >= 0 e <= stock_quantity |
| is_active | boolean | Não | DEFAULT true |

Disponibilidade = stock_quantity - reserved_quantity. O resultado é calculado, sem coluna persistida adicional. Preço e estoque pertencem à variação, permitindo configurações comerciais diferentes para um mesmo produto.

### product_images

| Campo | Tipo | Nulo | Restrição/padrão |
| --- | --- | --- | --- |
| id | bigint | Não | GENERATED ALWAYS AS IDENTITY; PK |
| product_id | bigint | Não | FK products.id; ON DELETE RESTRICT |
| image_url | text | Não | URL ou caminho público de recurso existente |
| alt_text | varchar(250) | Não | Descrição acessível |
| display_order | integer | Não | CHECK >= 0; UNIQUE com product_id |

Arquivos binários não integram esta tabela. image_asset_planned, presente na especificação operacional, é uma referência de produção de mídia e não um campo do schema.

## 3. Relacionamentos e índices

- categories 1:N products.
- products 1:N product_variants.
- products 1:N product_images.
- Índice planejado em products.category_id.
- Índice planejado em product_variants.product_id.
- Restrição UNIQUE(product_id, display_order) em product_images também atende consultas por produto.

Ordem de provisionamento: categories → products → product_variants → product_images. As chaves naturais slug e sku identificam registros nas cargas de dados; IDs não devem ser presumidos como constantes entre ambientes.

## 4. Integridade e responsabilidades

O banco valida chaves, unicidade, obrigatoriedade e limites numéricos. O backend valida publicação, autorização, existência de variação comprável e situação da categoria.

Reserva, baixa e liberação de estoque exigem transações com controle de concorrência. O estoque físico não pode ser reduzido abaixo das reservas. Movimentações posteriores ao provisionamento devem registrar origem, quantidade, motivo, responsável e data.

Mudanças no catálogo não alteram snapshots de itens de pedidos. Atualizações do mesmo item preservam identificadores; produtos distintos geram novos registros.

## 5. Conjunto inicial de dados

Fonte: DADOS-LOJA-DEMONSTRACAO.txt.

Três categorias e oito produtos com uma variação inicial por produto. Quantidades de reserva iniciais iguais a zero e estoque físico conforme especificação. Produtos e variações ativos; destaques definidos pelo campo is_featured.

As cargas não são executadas automaticamente. Reexecução deve evitar duplicações por slug/SKU sem sobrescrever estoque consumido, reservas ou histórico. Datas, preços, estados e configurações de pedidos existentes não são recalculados a partir de novos valores do catálogo.

## 6. Validação do catálogo

| Caso | Resultado esperado |
| --- | --- |
| Inserção de categoria e produto válido | Registros persistidos e relacionamento válido |
| Slug ou SKU repetido | Rejeição por unicidade |
| category_id ou product_id inexistente | Rejeição por chave estrangeira |
| Preço ou dimensão não positiva | Rejeição por CHECK |
| Reserva negativa ou superior ao estoque físico | Rejeição por CHECK |
| Exclusão de categoria com produto associado | Rejeição por restrição referencial |
| Produto com duas variações | Preços e quantidades independentes |
| Reinicialização do cliente de administração | Dados preservados no servidor |

Validações transacionais de concorrência dependem da implementação dos serviços de pedidos, além das restrições do catálogo.

## 7. Identidade e cadastro

### users

| Campo | Tipo | Nulo | Restrição/padrão |
| --- | --- | --- | --- |
| id | bigint | Não | GENERATED ALWAYS AS IDENTITY; PK |
| name | varchar(150) | Não | Nome não vazio após trim |
| email | varchar(254) | Não | Email não vazio após trim |
| password_hash | text | Não | Hash não vazio; Argon2id codificado no cadastro |
| role | varchar(20) | Não | DEFAULT CUSTOMER; CHECK IN ('CUSTOMER', 'ADMIN') |
| is_active | boolean | Não | DEFAULT true |
| created_at | timestamptz | Não | DEFAULT CURRENT_TIMESTAMP |

Índice users_email_unique: UNIQUE em lower(trim(email)). A criação de cliente usa INSERT com ON CONFLICT nessa expressão e RETURNING id, name, email, role. A decisão de unicidade é atômica no PostgreSQL. O backend normaliza nome/email e aplica a política de senha antes do hashing.

Permissões por coluna para ecommerce_app estão em docs/DATABASE-ACCESS.md. O papel não pode inserir role ou is_active pela operação de cadastro. O incremento de login acrescenta leitura de password_hash e is_active conforme docs/DATABASE-ACCESS.md. Cadastro não cria sessão automaticamente.

### sessions

| Campo | Tipo | Nulo | Restrição/padrão |
| --- | --- | --- | --- |
| id | bigint | Não | Identity; PK |
| user_id | bigint | Não | FK users.id; ON DELETE RESTRICT |
| token_hash | varchar(64) | Não | UNIQUE; SHA-256 do token opaco |
| created_at | timestamptz | Não | DEFAULT CURRENT_TIMESTAMP |
| expires_at | timestamptz | Não | CHECK > created_at |
| revoked_at | timestamptz | Sim | CHECK nulo ou >= created_at |

Índices em user_id e expires_at, além dos índices únicos de PK e token_hash. Login insere sessão válida por oito horas. Rotação e logout preenchem revoked_at; leitura autenticada exige conta ativa e sessão não revogada/não expirada. Token original não é persistido. Operações de rotação utilizam uma única transação.

## 8. Domínios transacionais

- Identidade: users e sessions; email único, hash de senha, perfil e expiração/revogação de sessão.
- Compra: orders e order_items; cliente, modalidade, endereço, zona, taxa, total, idempotência, prazo de reserva e snapshots dos itens.
- Pagamento: payment_attempts e refunds; identificação da operação, resultado e prevenção de processamento duplicado.
- Auditoria: stock_movements e order_history.
- Personalização: quotes, quote_revisions e custom_orders; especificações, validade, aprovação, custos, sinal, saldo e produção.
- Atendimento: support_requests; vínculo com pedido, motivo, análise e resolução.

O detalhamento e a validação dessas estruturas acompanham os incrementos de implementação. O contrato de cadastro de users está definido na seção anterior. Encomendas não consomem variações prontas. Taxa de entrega integra o total confirmado antes do cálculo do sinal. Histórico financeiro e operacional deve ser preservado.

## 9. Configuração e operação

Conexão local configurada por host, porta, nome do banco e credenciais externas ao código-fonte. A aplicação utiliza papel com permissões limitadas; provisionamento utiliza credencial administrativa separada.

Backups são administrados pelo pgAdmin e devem possuir procedimento de restauração validado antes da operação com dados persistentes relevantes. Senhas e tokens não integram a documentação ou o conjunto público de demonstração.

## 10. Contrato transacional de pedidos

Estruturas inspecionadas no PostgreSQL existente. Nenhuma migração automática integra a implementação. Detalhamento operacional: docs/CHECKOUT.md.

orders: id identity PK; user_id FK users.id; status varchar(30) DEFAULT PENDING_PAYMENT; fulfillment_method varchar(20); recipient_name varchar(150); delivery_address text nullable; delivery_zone varchar(30) nullable; subtotal numeric; shipping_fee numeric DEFAULT 0; total numeric; idempotency_key UUID; request_hash varchar(64); created_at timestamptz DEFAULT CURRENT_TIMESTAMP; reservation_expires_at timestamptz DEFAULT CURRENT_TIMESTAMP + interval '30 minutes'. UNIQUE(user_id, idempotency_key); total = subtotal + shipping_fee; retirada exige endereço/zona nulos e taxa zero; entrega exige endereço não vazio e zona CENTRAL ou NEIGHBORHOODS.

order_items: id identity PK; order_id FK orders.id; product_variant_id FK product_variants.id; snapshots product_name varchar(160), sku varchar(80), material varchar(120), finish varchar(120), width_cm, height_cm, measurement_reference varchar(20); quantity positiva; unit_price positivo; line_total. UNIQUE(order_id, product_variant_id). A aplicação não insere line_total e calcula o valor da resposta a partir de quantity × unit_price.

stock_movements: id identity PK; product_variant_id FK; order_id e performed_by opcionais; movement_type varchar(30); stock_delta e reserved_delta inteiros; reason obrigatório e não vazio; operation_key UUID UNIQUE; created_at timestamptz DEFAULT CURRENT_TIMESTAMP. Reserva: RESERVATION, stock_delta=0 e reserved_delta>0. Liberação: RESERVATION_RELEASE, stock_delta=0 e reserved_delta<0. Histórico não é excluído ao cancelar ou expirar.

order_history: id identity PK; order_id FK; performed_by opcional; previous_status varchar(30) opcional; new_status varchar(30); reason obrigatório e não vazio; operation_key UUID UNIQUE; created_at timestamptz DEFAULT CURRENT_TIMESTAMP. Estado inicial sem previous_status exige PENDING_PAYMENT; demais transições exigem alteração de status.

Criação registra snapshots, reserva e histórico em uma transação. Cancelamento e expiração alteram reserva e histórico atomicamente, com bloqueio do pedido e variações. Permissões por operação/coluna em docs/CHECKOUT-GRANTS.sql. Permissões aplicadas manualmente pelo pgAdmin na instância existente em 14/12/2026.

## 11. Tentativas de pagamento

payment_attempts: id bigint identity PK; order_id bigint FK orders.id; payment_method varchar(20) restrito a PIX/CARD; status varchar(20) restrito a APPROVED/DECLINED; amount numeric(12,2) positivo; idempotency_key UUID; request_hash varchar(64); failure_code varchar(50) opcional; created_at timestamptz DEFAULT CURRENT_TIMESTAMP.

UNIQUE(order_id, idempotency_key). Índice parcial único idx_payment_attempts_one_approval sobre order_id quando status=APPROVED. Índice idx_payment_attempts_order_created_at sobre (order_id, created_at DESC). Aprovação exige failure_code nulo; recusa exige código não vazio.

O valor é derivado de orders.total. Aprovação inclui tentativa, movimento SALE, baixa física, liberação de reserva e estado CONFIRMED na mesma transação. Recusa não muda estado ou prazo da reserva. O processamento bloqueia orders e variações, sem migração de schema. Permissões aplicadas por docs/PAYMENT-GRANTS.sql; contrato completo em docs/PAYMENTS.md.

## 12. Operação administrativa de pedidos

O perfil ADMIN em users.role autoriza consultas e transições operacionais. Nenhuma tabela nova é necessária. Cada transição registra responsável da sessão, estado anterior/novo, motivo, data e chave UUID em order_history. orders e order_history são atualizados atomicamente; uma falha no histórico reverte o status. operation_key é usado para detectar repetição por operador/pedido/conteúdo. As etapas exigem pagamento aprovado, respeitam a modalidade e não alteram estoque físico ou reservado. Permissão de leitura adicional em docs/ADMIN-ORDERS-GRANTS.sql; contrato em docs/ADMIN-ORDERS.md.

## 13. Ajustes administrativos de estoque

Sem alteração de estrutura. Ajustes usam stock_movements com tipo ADJUSTMENT, stock_delta não zero, reserved_delta zero, order_id nulo, performed_by da sessão e operation_key UUID único. Atualização física e auditoria são atômicas, com bloqueio da variação, preservação das reservas e proteção contra repetição. Histórico utiliza SELECT adicional conforme docs/INVENTORY-GRANTS.sql, aplicado na instância local em 15/12/2026. Contrato em docs/INVENTORY.md.

## 14. Solicitações de orçamento

quotes existente: id identity PK, user_id FK users.id, product_type FRAME/ARTWORK/MIRROR, medidas positivas, measurement_reference INTERNAL/EXTERNAL, desired_finish não vazio, requires_printing boolean, notes text, status padrão RECEIVED, cancellation_reason opcional e created_at. Espelho não admite impressão; cancelamento exige motivo. Colunas/restrições inspecionadas no pgAdmin em 15/12/2026.

Adição aplicada na instância local em 15/12/2026: idempotency_key UUID nullable e UNIQUE(user_id,idempotency_key), preservando registros legados. Novas solicitações exigem chave na API. Nenhuma alteração em quote_revisions/custom_orders. Provisionamento manual em docs/QUOTES-SETUP.sql; contrato em docs/QUOTES.md.

## 15. Propostas comerciais versionadas

quote_revisions existente: identity PK, quote_id FK, created_by FK, revision_number positivo e UNIQUE(quote_id,revision_number), especificações/custos textuais, production_price positivo, production_days positivo, deposit_percentage entre zero exclusivo e 100, created_at e valid_until posterior à criação. Publicação grava revisão e status RESPONDED atomicamente; histórico é imutável. Não há alteração de estrutura neste incremento. Privilégios de runtime aplicados em 15/12/2026 conforme docs/PROPOSALS-GRANTS.sql; contrato em docs/PROPOSALS.md.

## 16. Encomendas

custom_orders e custom_order_history existentes na instância local (inspeção de 15/12/2026, sem registros). custom_orders: identity PK; quote_id UNIQUE; FK composta (quote_id, quote_revision_id) para quote_revisions(quote_id, id); status padrão AWAITING_DEPOSIT com coerência entre situação e recebimento; regras de recebimento de orders; snapshots de preço, prazo e percentual de sinal; shipping_fee; total = production_price + shipping_fee; deposit_amount e balance_amount; accepted_at; production_started_at opcional. Cliente derivado de quotes.user_id.

docs/CUSTOM-ORDERS-SETUP.sql, a aplicar manualmente pelo pgAdmin, acrescenta idempotency_key UUID UNIQUE, request_hash, a verificação deposit_amount + balance_amount = total e índices, além de SELECT, INSERT por coluna e USAGE das sequências para ecommerce_app, sem UPDATE/DELETE. Aprovação grava encomenda, histórico inicial e quotes.status APPROVED atomicamente. Encomendas não movimentam product_variants nem stock_movements. Contrato em docs/CUSTOM-ORDERS.md.

## 17. Pagamentos de encomendas

custom_order_payments existente na instância local (inspeção de 15/12/2026): identity PK; FK para custom_orders; installment_type DEPOSIT/BALANCE; payment_method PIX/CARD; status APPROVED/DECLINED; amount positivo; UNIQUE(custom_order_id, idempotency_key); request_hash; failure_code somente na recusa; created_at. docs/CUSTOM-ORDER-PAYMENTS-SETUP.sql cria o índice único parcial de uma aprovação por parcela e o índice por encomenda e concede SELECT, INSERT por coluna, USAGE da sequência e UPDATE apenas de custom_orders.status e production_started_at. Contrato em docs/CUSTOM-ORDER-PAYMENTS.md.

## 18. Atendimento e reembolsos

support_requests e refunds existentes na instância local (inspeção de 15/12/2026, sem registros). docs/SUPPORT-REQUESTS-SETUP.sql acrescenta a support_requests idempotency_key, request_hash, decision_key e decision_hash; cria índices únicos de chave, de uma solicitação em andamento por pedido ou encomenda e de um reembolso aprovado por pagamento; concede SELECT, INSERT por coluna, UPDATE das colunas de decisão e USAGE das sequências; revoga INSERT em custom_orders.deposit_amount e balance_amount. Reposição após reembolso usa stock_movements RETURN. Contrato em docs/SUPPORT-REQUESTS.md.

## 19. Administração do catálogo

categories, products, product_variants e product_images existentes na instância local (inspeção de 16/12/2026), sem gatilhos. docs/CATALOG-ADMIN-GRANTS.sql concede INSERT e UPDATE por coluna nos dados comerciais, INSERT de variação sem quantidades, UPDATE de display_order e DELETE em product_images e USAGE das sequências. SKU e quantidades não são alterados pelo cadastro; estoque inicial usa stock_movements INITIAL_STOCK. Contrato em docs/CATALOG-ADMIN.md.

## 20. Vendas de balcão

docs/COUNTER-SALES-SETUP.sql cria counter_sales e counter_sale_items, acrescenta stock_movements.counter_sale_id e o tipo COUNTER_SALE (estoque negativo, reserva zero, vínculo obrigatório) e concede SELECT, INSERT por coluna e USAGE das sequências, sem UPDATE ou DELETE. Itens guardam snapshot da variação e line_total calculado. Contrato em docs/COUNTER-SALES.md.
