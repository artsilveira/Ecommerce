# Estrutura do banco

Os scripts desta pasta recriam a estrutura do banco casa_das_molduras do zero: tabelas, restrições, índices e permissões do papel ecommerce_app. Não contêm dados.

| Script | Conteúdo |
| --- | --- |
| 001-esquema-inicial.sql | Estrutura do banco em 16/12/2026, extraída com pg_dump do banco da loja |
| 002-controle-de-versao.sql | Tabela schema_version, que registra os scripts já aplicados |
| 003-sessao-por-inatividade.sql | Coluna sessions.last_seen_at, usada para encerrar sessões paradas |
| 004-pagamento-mercado-pago.sql | Colunas payment_attempts.provider e provider_payment_id e a forma de pagamento WALLET (saldo do Mercado Pago) |
| 005-encomendas-mercado-pago.sql | As mesmas colunas e a forma WALLET em custom_order_payments, para sinal e saldo pagos pelo Mercado Pago |
| 006-estorno-mercado-pago.sql | Reembolso pendente (PENDING) com tentativas, para o estorno automático pelo Mercado Pago |
| 007-alertas-de-pagamento.sql | Tabela payment_alerts: pagamentos e estornos do Mercado Pago que precisam de uma ação da loja |
| 008-confirmacao-de-email.sql | Coluna users.email_verified_at (contas existentes ficam confirmadas) e tabela email_verification_tokens com os links de confirmação |
| 009-avisos-para-a-loja.sql | Tabela store_notifications: emails para a loja sobre pedidos pagos, sinal e saldo de encomendas, orçamentos e atendimentos (o que já existia fica marcado como avisado) |
| 010-verificacao-em-duas-etapas.sql | Colunas users.totp_secret, totp_enabled_at e totp_last_step para o código do aplicativo autenticador no login do painel |

Os scripts antigos de docs/*.sql já estão incluídos em 001-esquema-inicial.sql e ficam só como histórico.

## Banco da loja

O banco da loja já tinha toda a estrutura de 001. Nele basta executar 002-controle-de-versao.sql uma vez, no Query Tool do pgAdmin conectado como proprietário. Depois disso, a versão atual pode ser consultada com:

```sql
SELECT version, description, applied_at FROM schema_version ORDER BY version;
```

## Banco novo

1. Criar o papel da aplicação: `CREATE ROLE ecommerce_app LOGIN PASSWORD '...';`
2. Criar o banco: `CREATE DATABASE casa_das_molduras;`
3. Executar os scripts em ordem numérica, conectado ao banco novo como proprietário.

## Próximas mudanças

Toda mudança de estrutura ou de permissão vira um script novo com o próximo número, por exemplo 003-descricao-curta.sql. O script fica entre BEGIN e COMMIT e termina registrando a própria versão:

```sql
INSERT INTO schema_version (version, description) VALUES (3, 'descricao curta');
```

Um script já aplicado no banco da loja não é editado; uma correção vai em um script novo.

## Bancos de teste

Os testes JDBC usam bancos descartáveis criados por criar-bancos-de-teste.sh, que aplica estes mesmos scripts. O script cria os papéis ecommerce_app e test_owner quando não existem, apaga e recria somente os bancos de teste listados nele.

```bash
PGHOST=127.0.0.1 PGPORT=55443 PGUSER=postgres db/criar-bancos-de-teste.sh
cd backend
TEST_DB_ALLOW_WRITES=isolated mvn test
```

TEST_DB_HOST e TEST_DB_PORT indicam onde os testes se conectam (padrão 127.0.0.1:55443). Os papéis de teste entram sem senha, então o servidor precisa ser descartável e aceitar conexões locais com trust. Nunca apontar para o banco da loja.
