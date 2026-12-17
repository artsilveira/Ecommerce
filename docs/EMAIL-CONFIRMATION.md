# Confirmação de email

Revisão: 17/12/2026.

## Como funciona

- O cadastro continua igual e responde na hora. Em seguida o backend cria um link de confirmação e envia por email, em segundo plano (mesmo transporte da redefinição de senha, veja [EMAIL.md](EMAIL.md)).
- O link vale 48 horas e só pode ser usado uma vez. Pedir um novo link invalida os anteriores. No máximo 3 links por conta por hora.
- Sem confirmar, a pessoa entra na conta, vê pedidos, orçamentos e o atendimento, mas não fecha pedido nem pede orçamento: POST /api/orders e POST /api/quotes respondem 403 EMAIL_NOT_VERIFIED. Administradores não são afetados.
- Contas que já existiam quando o script 008 foi aplicado ficam confirmadas.
- Links vencidos há mais de 30 dias são apagados pela mesma rotina diária das sessões.
- A resposta "Email já cadastrado" do cadastro continua (SEC-04 da auditoria).

## Banco

[db/008-confirmacao-de-email.sql](../db/008-confirmacao-de-email.sql): coluna users.email_verified_at e tabela email_verification_tokens (só o hash SHA-256 do link fica no banco).

## API

| Método e rota | Sessão | Resultado |
| --- | --- | --- |
| POST /api/auth/email-verification/confirm `{"token"}` | não | 200 `{"confirmed":true}`; link inválido, usado ou vencido: 400 INVALID_CONFIRMATION_TOKEN. Mesmo limite por IP da redefinição de senha |
| POST /api/auth/email-verification/resend, sem corpo | sim, com CSRF | 202 `{"email"}`; 409 EMAIL_ALREADY_VERIFIED; 429 TOO_MANY_CONFIRMATION_EMAILS |

GET /api/auth/me, o login e o cadastro passam a trazer `emailVerified` no usuário.

## Configuração

| Variável | Padrão | Uso |
| --- | --- | --- |
| EMAIL_CONFIRMATION_URL | http://127.0.0.1:5173/#confirm-email/ | Início do link; o código é acrescentado ao fim |

## Interface

- Minha conta, checkout e pedido de orçamento mostram "Confirme seu email" com os botões Reenviar link e Já confirmei.
- #confirm-email/{código}: confirma, tira o código do endereço e mostra o resultado.

## Testes

- EmailVerificationRepositoryIntegrationTest (banco email_verification_test): uso único, limite por hora, conta desativada, link vencido, confirmações simultâneas e permissões do papel da aplicação.
- EmailVerificationHandlerTest, e casos de email não confirmado em OrderHandlerTest e QuoteHandlerTest.
- frontend/tests/email-confirmation.spec.ts, e o e2e compra.spec.ts confirma a conta pelo link do email gravado na pasta outbox.
