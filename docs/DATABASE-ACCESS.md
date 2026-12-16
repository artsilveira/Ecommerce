# Configuração do papel PostgreSQL da aplicação

Banco: casa_das_molduras. Papel de runtime: ecommerce_app. Provisionamento administrativo pelo pgAdmin 4, conectado com o proprietário das estruturas.

## Cadastro de clientes

A API insere apenas name, email e password_hash. role recebe o padrão CUSTOMER e is_active recebe true. O papel de runtime não recebe permissão para inserir role nem criar estruturas.

Executar manualmente no Query Tool do banco casa_das_molduras:

```sql
GRANT INSERT (name, email, password_hash)
    ON TABLE public.users TO ecommerce_app;

GRANT SELECT (id, name, email, role)
    ON TABLE public.users TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.users_id_seq
    TO ecommerce_app;
```

Pré-condições: coluna id com identity; padrão de role igual a CUSTOMER; índice único users_email_unique sobre lower(trim(email)). O nome da sequência pode ser consultado com:

```sql
SELECT pg_get_serial_sequence('public.users', 'id');
```

Os comandos GRANT são repetíveis. Não concedem atualização, exclusão, leitura de password_hash ou privilégios administrativos. Permissões adicionais de login e sessão estão definidas na seção seguinte. Estes comandos não são executados pela aplicação.

## Login e sessões

Executar como proprietário no Query Tool de casa_das_molduras:

```sql
GRANT SELECT (password_hash, is_active)
    ON TABLE public.users TO ecommerce_app;

GRANT SELECT (user_id, token_hash, expires_at, revoked_at)
    ON TABLE public.sessions TO ecommerce_app;

GRANT INSERT (user_id, token_hash, expires_at)
    ON TABLE public.sessions TO ecommerce_app;

GRANT UPDATE (revoked_at)
    ON TABLE public.sessions TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.sessions_id_seq
    TO ecommerce_app;
```

A leitura do hash de senha fica restrita ao backend para verificação das credenciais. A aplicação grava somente o hash do token de sessão, não o token original. Os comandos complementam as permissões do cadastro e não concedem exclusão, alteração de perfil ou criação de objetos.

Pré-condições de sessions: id identity, user_id FK users.id, token_hash varchar(64) UNIQUE, created_at DEFAULT CURRENT_TIMESTAMP, expires_at obrigatório e posterior a created_at, revoked_at nulo ou posterior a created_at. Nome da sequência verificável com pg_get_serial_sequence('public.sessions', 'id').

## Checkout e pedidos

Permissões adicionais no arquivo [CHECKOUT-GRANTS.sql](CHECKOUT-GRANTS.sql). Execução manual como proprietário no Query Tool de casa_das_molduras, antes de reiniciar Application. Contrato transacional e validações em [CHECKOUT.md](CHECKOUT.md). O script não cria nem altera a estrutura das tabelas.

## Pagamentos simulados

Privilégios adicionais em [PAYMENT-GRANTS.sql](PAYMENT-GRANTS.sql), aplicados pelo pgAdmin em 14/12/2026. Contrato e garantias transacionais em [PAYMENTS.md](PAYMENTS.md). Não há alteração de estrutura.

## Administração de pedidos

Permissão adicional em [ADMIN-ORDERS-GRANTS.sql](ADMIN-ORDERS-GRANTS.sql): SELECT em public.order_history para ecommerce_app. Permissão aplicada na instância local em 15/12/2026. Não concede promoção de usuários ou alteração de perfis. Conta ADMIN dedicada provisionada por conexão administrativa; credenciais locais em .env.admin.local, excluído do Git. Detalhes em [ADMIN-ORDERS.md](ADMIN-ORDERS.md).

## Gestão de estoque

Permissão adicional de SELECT em public.stock_movements para ecommerce_app, definida em [INVENTORY-GRANTS.sql](INVENTORY-GRANTS.sql), aplicada na instância local em 15/12/2026 e confirmada por has_table_privilege. Ajustes reutilizam UPDATE de stock_quantity e INSERT/seq de auditoria já concedidos pelo checkout/pagamento. Nenhuma permissão de UPDATE em reservas é acrescentada. Contrato em [INVENTORY.md](INVENTORY.md).

## Solicitações de orçamento

Provisionamento aplicado na instância local em 15/12/2026 pelo pgAdmin conforme [QUOTES-SETUP.sql](QUOTES-SETUP.sql). Inclui chave UUID com unicidade por cliente, SELECT em quotes, INSERT apenas nos campos de solicitação/user_id/chave e USAGE da sequência quotes_id_seq para ecommerce_app. Não concede UPDATE, DELETE ou escrita em revisões. Contrato em [QUOTES.md](QUOTES.md).

## Propostas comerciais

Privilégios aplicados na instância local em 15/12/2026 pelo pgAdmin conforme [PROPOSALS-GRANTS.sql](PROPOSALS-GRANTS.sql): SELECT e INSERT nas colunas de quote_revisions, USAGE em quote_revisions_id_seq e UPDATE de quotes.status para ecommerce_app. Não concede atualização/exclusão de revisões nem DDL. Contrato em [PROPOSALS.md](PROPOSALS.md).

## Aprovação e encomendas

Estrutura e privilégios em [CUSTOM-ORDERS-SETUP.sql](CUSTOM-ORDERS-SETUP.sql): completa as tabelas existentes custom_orders e custom_order_history (chave de idempotência, hash e verificação de sinal/saldo) e concede a ecommerce_app SELECT, INSERT apenas nas colunas de criação e USAGE nas sequências. Execução manual como proprietário no Query Tool de casa_das_molduras, antes de reiniciar Application. Não concede UPDATE, DELETE ou DDL. Contrato em [CUSTOM-ORDERS.md](CUSTOM-ORDERS.md).

## Pagamentos de encomendas

Índices e privilégios em [CUSTOM-ORDER-PAYMENTS-SETUP.sql](CUSTOM-ORDER-PAYMENTS-SETUP.sql), sobre a tabela existente custom_order_payments: SELECT, INSERT apenas nas colunas de registro, USAGE na sequência e UPDATE somente em custom_orders.status e custom_orders.production_started_at. Execução manual como proprietário no Query Tool de casa_das_molduras, depois de CUSTOM-ORDERS-SETUP.sql e antes de reiniciar Application. Contrato em [CUSTOM-ORDER-PAYMENTS.md](CUSTOM-ORDER-PAYMENTS.md).

## Atendimento e reembolsos

Colunas, índices e privilégios em [SUPPORT-REQUESTS-SETUP.sql](SUPPORT-REQUESTS-SETUP.sql), sobre as tabelas existentes support_requests e refunds: SELECT, INSERT por coluna, UPDATE apenas nas colunas de análise e decisão e USAGE nas sequências. Sem UPDATE ou DELETE em refunds. Execução manual como proprietário no Query Tool de casa_das_molduras, antes de reiniciar Application. Contrato em [SUPPORT-REQUESTS.md](SUPPORT-REQUESTS.md).

## Administração do catálogo

Privilégios em [CATALOG-ADMIN-GRANTS.sql](CATALOG-ADMIN-GRANTS.sql): INSERT e UPDATE por coluna em categories, products e product_variants, sem SKU, quantidades ou DELETE; INSERT, UPDATE de display_order e DELETE em product_images; USAGE nas sequências. Execução manual como proprietário no Query Tool de casa_das_molduras, antes de reiniciar Application. Contrato em [CATALOG-ADMIN.md](CATALOG-ADMIN.md).

## Vendas de balcão

Tabelas, tipo de movimento e privilégios em [COUNTER-SALES-SETUP.sql](COUNTER-SALES-SETUP.sql): SELECT e INSERT por coluna em counter_sales e counter_sale_items, INSERT de stock_movements.counter_sale_id e USAGE nas sequências. Sem UPDATE ou DELETE nas vendas. Execução manual única como proprietário no Query Tool de casa_das_molduras, antes de reiniciar Application. Contrato em [COUNTER-SALES.md](COUNTER-SALES.md).
