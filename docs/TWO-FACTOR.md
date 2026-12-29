# Verificação em duas etapas no painel

Contas ADMIN podem exigir, além da senha, o código de 6 números de um aplicativo autenticador (Google Authenticator, Microsoft Authenticator ou outro compatível com TOTP, RFC 6238: SHA-1, 6 dígitos, 30 segundos).

## Como ligar

1. Entrar com a conta do painel e abrir Minha conta.
2. Em Verificação em duas etapas, clicar em Ligar verificação em duas etapas.
3. No aplicativo do celular, adicionar uma conta lendo o código QR (ou digitando a chave mostrada abaixo dele).
4. Digitar o código que aparece no aplicativo e clicar em Confirmar e ligar.

Para desligar, a mesma seção pede o código atual do aplicativo.

## Login

Com a verificação ligada, `POST /api/auth/login` com email e senha corretos não cria sessão: responde `{"twoFactorRequired": true, "challenge": "..."}`. O navegador então envia `POST /api/auth/login/verify` com `{"challenge", "code"}` e só aí recebe o cookie de sessão.

- O desafio vale 5 minutos e aceita até 5 códigos errados; depois disso é preciso digitar email e senha de novo.
- O código vale para a janela atual de 30 segundos e uma antes ou depois, para tolerar relógio do celular um pouco adiantado ou atrasado.
- Cada código só pode ser usado uma vez (users.totp_last_step).
- Os desafios ficam na memória do backend; um reinício pede email e senha de novo.

## Rotas

| Rota                              | Uso                                                                                                             |
| --------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| GET /api/auth/two-factor          | `{"enabled"}` da conta ADMIN logada                                                                             |
| POST /api/auth/two-factor/setup   | Gera uma chave nova e devolve `{"secret", "uri"}` (otpauth://) para o código QR; só com a verificação desligada |
| POST /api/auth/two-factor/enable  | `{"code"}`: liga, se o código for da chave gerada                                                               |
| POST /api/auth/two-factor/disable | `{"code"}`: desliga e apaga a chave                                                                             |

As três rotas POST exigem sessão ADMIN, origem do site e X-CSRF-Token, e têm o mesmo limite de tentativas por IP da redefinição de senha.

## Celular perdido

Sem o celular não há como entrar no painel. O dono do banco desliga a verificação daquela conta no Query Tool do pgAdmin, conectado como proprietário:

```sql
UPDATE users SET totp_secret = NULL, totp_enabled_at = NULL, totp_last_step = NULL WHERE email = 'email-da-conta';
```

Depois disso, entrar só com a senha e ligar de novo com o celular novo.

## Banco

[db/010-verificacao-em-duas-etapas.sql](../db/010-verificacao-em-duas-etapas.sql) adiciona users.totp_secret, totp_enabled_at e totp_last_step, com SELECT e UPDATE nessas colunas para ecommerce_app.
