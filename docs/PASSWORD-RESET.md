# Recuperação de senha

Revisão: 16/12/2026. API, interface e testes concluídos. Ativação local: executar [PASSWORD-RESET-SETUP.sql](PASSWORD-RESET-SETUP.sql) no pgAdmin como proprietário e reiniciar Application.

## Escopo

Cliente ou administrador que esqueceu a senha informa o email da conta e recebe um link de uso único para criar uma nova senha. O envio de email é simulado: cada mensagem é gravada como arquivo .eml em uma pasta local, sem servidor SMTP. Não há troca de senha com a sessão aberta nem confirmação de email no cadastro.

## Persistência e permissões

[PASSWORD-RESET-SETUP.sql](PASSWORD-RESET-SETUP.sql), em uma transação:

- cria password_reset_tokens: usuário, token_hash SHA-256 único em hexadecimal, requested_at, expires_at, used_at e invalidated_at, com no máximo um encerramento por token;
- cria índice por usuário e data do pedido;
- concede a ecommerce_app SELECT nas colunas da tabela, INSERT de user_id, token_hash e expires_at, UPDATE de used_at e invalidated_at e USAGE na sequência;
- concede UPDATE somente em users.password_hash.

O banco guarda apenas o hash do token. Não há DELETE; o histórico de pedidos de redefinição permanece. O script deve ser executado uma única vez.

## API

| Método e rota | Resultado |
| --- | --- |
| POST /api/auth/password-reset/request | Corpo {"email"}. Sempre 202 com a mesma mensagem |
| POST /api/auth/password-reset/confirm | Corpo {"token", "password"}. 200 com a senha alterada |

Mesmas regras das demais rotas de autenticação: JSON UTF-8 estrito de até 16 KiB, sem campos extras ou repetidos, sem parâmetros na URL, Origin igual a APP_ORIGIN quando informado, Sec-Fetch-Site cross-site recusado e Cache-Control: no-store.

## Regras

- A resposta do pedido é idêntica para conta existente, inexistente ou inativa. A consulta, a gravação e o envio rodam em uma thread virtual separada, sem atrasar a resposta, para que o tempo de resposta não revele se o email existe.
- Token aleatório de 32 bytes em Base64 URL-safe, válido por 30 minutos e de uso único. Um novo pedido invalida os links anteriores ainda pendentes.
- Limite de três pedidos por conta a cada hora. Pedidos acima do limite recebem a mesma resposta e não geram email.
- A nova senha segue a política do cadastro: de 15 a 128 caracteres, não apenas espaços, gravada com Argon2id.
- Na confirmação, em uma transação: o token e a conta são bloqueados, a senha é trocada, o token é marcado como usado, os demais links pendentes são invalidados e todas as sessões da conta são revogadas. O cookie de sessão do navegador é removido.
- Token inexistente, vencido, já usado, invalidado, malformado ou de conta inativa recebe a mesma resposta 400 INVALID_RESET_TOKEN. Senha fora da política recebe 400 INVALID_PASSWORD e não consome o token.
- O token nunca é registrado em log nem devolvido pela API. Falhas de banco ou de gravação do email são registradas apenas com SQLState ou tipo da exceção.

## Email simulado

| Variável | Padrão | Uso |
| --- | --- | --- |
| MAIL_OUTBOX_DIR | outbox | Pasta onde os arquivos .eml são gravados, relativa ao diretório de execução |
| MAIL_FROM | Casa das Molduras &lt;nao-responda@casadasmolduras.example&gt; | Remetente |
| PASSWORD_RESET_URL | http://127.0.0.1:5173/#reset-password/ | Início do link; o token é acrescentado ao fim |

Cada arquivo tem cabeçalhos From, To, Subject codificado em UTF-8, Date e corpo em texto simples com o link. A pasta outbox/ está no .gitignore. Para usar um servidor de email real, basta outra implementação da interface Mailer.

## Interface

Link Esqueci minha senha na tela de login (#forgot-password), com mensagem neutra após o envio. O link do email abre #reset-password/{token}; o token é retirado do endereço logo ao abrir a página. Nova senha com confirmação e opção de mostrar, validação local da política e orientação para pedir outro link quando o token é recusado.

## Erros principais

- 400 INVALID_PASSWORD_RESET, INVALID_RESET_TOKEN, INVALID_PASSWORD, INVALID_QUERY.
- 403 FORBIDDEN para origem inválida.
- 405, 413 e 415 conforme o contrato de autenticação.

## Validação

- JUnit: PasswordResetHandlerTest com repositórios controlados e hashing real (resposta neutra, limite por hora, invalidação de links anteriores, uso único, expiração, política de senha, revogação de sessões, protocolo HTTP e falhas sem detalhes), OutboxMailerTest e PasswordResetSettingsTest.
- JDBC opt-in: PasswordResetRepositoryIntegrationTest no banco descartável password_reset_test, com password-reset-fixture.sql e PASSWORD-RESET-SETUP.sql e PASSWORD_RESET_TEST_ALLOW_WRITES=isolated. Verifica prazo de 30 minutos gravado pelo banco, invalidação de links anteriores, limite por hora, conta inativa, troca única com revogação das sessões, disputa entre confirmações simultâneas e as permissões do papel ecommerce_app.
- Playwright: password-reset.spec.ts com API simulada, incluindo largura de 360 px.
