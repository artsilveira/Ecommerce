# Autenticação e sessões

## Contrato HTTP

| Método e rota | Resultado |
| --- | --- |
| POST /api/auth/login | Verifica credenciais e cria sessão; HTTP 200 |
| GET /api/auth/me | Retorna usuário da sessão; HTTP 200 |
| POST /api/auth/logout | Revoga a sessão e expira o cookie; HTTP 204 |
| POST /api/auth/password-reset/request e /confirm | Recuperação de senha por email; contrato em [PASSWORD-RESET.md](PASSWORD-RESET.md) |

Login exige application/json em UTF-8, com exatamente email e password como strings. Limite de 16 KiB; campos desconhecidos, duplicados, nulos, JSON inválido e conteúdo adicional retornam 400. Tipo de conteúdo diferente retorna 415; excesso de corpo retorna 413. Email é normalizado com strip e minúsculas; senha mantém seu conteúdo e aceita de 1 a 128 pontos de código para verificação. A política de novos cadastros permanece de 15 a 128.

Email inexistente, senha incorreta e conta inativa recebem a mesma resposta 401 UNAUTHORIZED. Conta inexistente passa por verificação Argon2 contra hash de referência para reduzir diferenças grosseiras de custo de hashing. Erros de infraestrutura retornam 500 sem detalhes de SQL ou credenciais. Parâmetros não vazios na URL retornam 400. Métodos incorretos retornam 405 com Allow; sufixos de caminho não suportados retornam 404.

Login e me retornam um objeto com user (id, name, email e role) e csrfToken. Não retornam senha, hash, token de sessão ou identificadores internos da sessão. Todas as respostas de autenticação usam Cache-Control: no-store.

## Sessão

Token opaco com 32 bytes de SecureRandom, codificado em Base64 URL-safe sem padding. Cookie casa_session com HttpOnly, SameSite=Strict, Path=/ e Max-Age=28800. O banco armazena somente SHA-256 hexadecimal do token em token_hash. Prazo absoluto de oito horas, sem renovação deslizante.

Novo login gera token novo e revoga o token anterior recebido no cookie. Revogação anterior e inserção da nova sessão são transacionais; a inserção verifica novamente a conta ativa. Login recusado não revoga a sessão existente.

Cada consulta autenticada verifica no PostgreSQL o hash, revoked_at nulo, expires_at posterior ao horário atual do banco e usuário ativo. Reinicialização do processo não invalida as sessões persistidas ainda válidas. Histórico de sessões não é apagado automaticamente.

## Proteção de requisições

Logout exige X-CSRF-Token. O valor é um HMAC-SHA-256 com chave secreta específica da sessão (o token aleatório original), contexto fixo casadasmolduras:csrf:v1 e saída Base64 URL-safe. É retornado em login/me e comparado em tempo constante. Não contém o token de sessão e não permite recuperá-lo. Ausência ou divergência retorna 403 sem revogar a sessão.

Origin presente deve corresponder exatamente a APP_ORIGIN; Sec-Fetch-Site: cross-site é rejeitado. Requisições de ferramentas CLI sem esses cabeçalhos são aceitas, mantendo a exigência de cookie e CSRF no logout. Não há CORS habilitado. O frontend local deverá usar proxy de desenvolvimento para a API na mesma origem.

Cookie ausente, malformado, desconhecido, expirado ou revogado retorna 401 em rotas protegidas. Cookies de sessão duplicados são rejeitados. Logout de uma sessão já indisponível retorna 401. Usuário inativo perde acesso mesmo com sessão ainda não expirada.

## Configuração

| Variável | Padrão | Uso |
| --- | --- | --- |
| APP_ORIGIN | http://127.0.0.1:8080 | Origem exata aceita em Origin |
| COOKIE_SECURE | false para HTTP; true para HTTPS | Adiciona atributo Secure ao cookie |

COOKIE_SECURE aceita apenas true ou false. Origem HTTPS exige true. Para teste local, utilizar o mesmo host 127.0.0.1 nas requisições. Alteração para localhost exige APP_ORIGIN correspondente quando o navegador envia Origin. O servidor continua vinculado ao loopback; esta configuração não publica a API.

Credenciais JDBC continuam em DB_URL, DB_USER e DB_PASSWORD. Permissões estão em DATABASE-ACCESS.md. Não há alterações de schema executadas pela aplicação.

## Teste manual no PowerShell

Aplicar os GRANT de login/sessões pelo pgAdmin, reiniciar Application e utilizar a conta sintética cadastrada anteriormente.

```powershell
$body = @{
    email = 'cliente@exemplo.test'
    password = 'Uma frase longa de teste!'
} | ConvertTo-Json

$login = Invoke-RestMethod -Method Post `
    -Uri 'http://127.0.0.1:8080/api/auth/login' `
    -ContentType 'application/json; charset=utf-8' `
    -Body ([System.Text.Encoding]::UTF8.GetBytes($body)) `
    -SessionVariable lojaSession

$login.user

$me = Invoke-RestMethod `
    -Uri 'http://127.0.0.1:8080/api/auth/me' `
    -WebSession $lojaSession

$me.user

Invoke-RestMethod -Method Post `
    -Uri 'http://127.0.0.1:8080/api/auth/logout' `
    -Headers @{ 'X-CSRF-Token' = $me.csrfToken } `
    -WebSession $lojaSession
```

Login e me devem retornar os mesmos dados públicos de usuário; logout retorna 204 sem corpo. Nova consulta a me com a mesma sessão deve retornar 401. Repetição de login com senha incorreta deve retornar 401 e não criar sessão.

## Validação e evolução

Testes automatizados usam repositórios controlados e hashing real: login, erro genérico de credenciais, rotação, revogação, expiração, conta inativa, atributos de cookie, CSRF, origem, corpo e contrato HTTP. Não alteram o PostgreSQL.

A sessão dura no máximo 8 horas e termina antes se ficar parada: 30 minutos para administradores e 2 horas para clientes. Cada uso renova o prazo; a coluna sessions.last_seen_at é atualizada no máximo uma vez por minuto (db/003-sessao-por-inatividade.sql). Cadastro e redefinição de senha recusam com 400 WEAK_PASSWORD senhas da lista em src/main/resources/senhas-comuns.txt (senhas vazadas com 15 ou mais caracteres, da lista xato-net de 1 milhão do SecLists, licença MIT), senhas com menos de 5 caracteres diferentes, senhas feitas de um trecho repetido (senha123senha123) ou de uma sequência (1234567890abcdef), senhas que contêm o nome da loja e, no cadastro, senhas montadas sobre o email ou o nome. Limites atuais: sem MFA ou verificação de email. Tentativas de login, cadastro e redefinição são limitadas em memória por endereço e, no login, por email, com resposta 429 e Retry-After; os valores estão no README. Sessões vencidas há mais de 30 dias são apagadas diariamente. A recuperação de senha por email revoga todas as sessões da conta ao definir a nova senha. O desenho de publicação com HTTPS está em [PRODUCAO.md](PRODUCAO.md).

Referências: [OWASP Session Management](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html) e [OWASP CSRF Prevention](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html).
