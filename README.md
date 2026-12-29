# Casa das Molduras

Ecommerce de molduras, quadros e espelhos com backend Java sem framework web, persistência PostgreSQL e frontend React, TypeScript e Tailwind CSS.

## Implementação atual

- Projeto Maven com Java 25 e driver PostgreSQL JDBC 42.7.15.
- Configuração de conexão por variáveis de ambiente.
- POST /api/auth/register com validação e hashing Argon2id.
- Login, usuário autenticado e logout com sessão PostgreSQL, cookie HttpOnly e CSRF.
- Recuperação de senha por link de uso único enviado por email (SMTP real, como Gmail, ou arquivo local).
- Confirmação do email no cadastro: sem confirmar, a conta não fecha pedido nem pede orçamento.
- Modelo e repositório de categorias ativas.
- Servidor HTTP local com GET /health, que responde OK quando o banco está acessível e 503 quando não está.
- GET /api/categories com categorias ativas em JSON e tratamento de erros HTTP.
- GET /api/products com busca, categoria, preço, medidas, acabamento, ordenação e paginação.
- GET /api/products/{id} com descrição, variações e imagens.
- Cadastro administrativo de categorias, produtos, variações e imagens em /api/admin/catalog.
- Vendas de balcão em /api/admin/counter-sales.
- Página institucional, contatos configuráveis e FAQ em /api/store.

O endpoint de saúde verifica a resposta do servidor HTTP. Frontend, autenticação, carrinho, checkout, pagamento simulado e operação administrativa de pedidos estão implementados. Gestão de estoque com consulta, histórico e ajustes auditados implementada e configurada na instância local; contrato em docs/INVENTORY.md.

## Estrutura

- backend/: projeto Java e configuração Maven.
- PRD.md: requisitos de produto e critérios de aceite.
- BANCO-DE-DADOS.md: especificação de persistência.
- DADOS-LOJA-DEMONSTRACAO.txt: catálogo e parâmetros operacionais de demonstração.

## Execução local

Requisitos: JDK 25 ou mais recente, Maven 3.9 ou Maven integrado do IntelliJ IDEA e PostgreSQL com o banco casa_das_molduras provisionado manualmente pelo pgAdmin 4.

Abrir backend/pom.xml como projeto Maven e sincronizar as dependências. Configurar as variáveis na execução de Application:

| Variável | Finalidade |
| --- | --- |
| DB_URL | URL JDBC, por exemplo jdbc:postgresql://localhost:5432/casa_das_molduras |
| DB_USER | Papel de aplicação ecommerce_app |
| DB_PASSWORD | Senha definida localmente para o papel de aplicação |
| DB_POOL_SIZE | Opcional. Máximo de conexões abertas com o banco, de 1 a 50 (padrão 10) |

As conexões ficam num pool HikariCP: são abertas uma vez e reaproveitadas. Quando todas estão em uso, a requisição espera até 10 segundos por uma livre em vez de abrir outra.

Executar br.com.casadasmolduras.Application para iniciar o servidor em http://127.0.0.1:8080. APP_HOST e APP_PORT mudam o endereço e a porta; ao trocar a porta, APP_ORIGIN precisa acompanhar. GET /health retorna OK com o banco acessível e 503 DATABASE_UNAVAILABLE caso contrário. GET /api/categories consulta o PostgreSQL e exige as variáveis de conexão na execução de Application.

Pagamento: PAYMENT_MODE=SIMULATED (o padrão) deixa o cliente escolher aprovar ou recusar, por isso o servidor só inicia nesse modo com APP_HOST e APP_ORIGIN locais (localhost, 127.x.x.x ou ::1). PAYMENT_MODE=MERCADO_PAGO usa o Checkout Pro do Mercado Pago, com a confirmação feita pelo servidor; configuração e teste em [docs/MERCADO-PAGO.md](docs/MERCADO-PAGO.md). Cada requisição tem até 30 segundos para chegar inteira e cada resposta até 60 segundos para sair; os valores podem ser trocados com -Dsun.net.httpserver.maxReqTime e -Dsun.net.httpserver.maxRspTime.

O desenho para publicar a loja (JAR único, proxy reverso com HTTPS, cabeçalhos de segurança e serviço do backend) está em docs/PRODUCAO.md, com os arquivos em deploy/.

Credenciais são externas ao código. Configurações locais de execução da IDE não integram o repositório. Estrutura e dados do PostgreSQL não são criados automaticamente pela aplicação; o commit do código não constitui backup do banco.

## API de categorias

GET /api/categories retorna HTTP 200 e uma lista JSON com id, name e slug das categorias ativas, ordenadas por id. Catálogo sem categorias ativas retorna []. Acesso público, sem autenticação. A rota ainda não possui filtros ou paginação.

Métodos diferentes de GET recebem HTTP 405 com Allow: GET. Sufixos de caminho como /api/categories/123 recebem HTTP 404. Falha de banco ou configuração retorna HTTP 500 com mensagem genérica; detalhes ficam no log do servidor. Respostas da rota usam application/json; charset=UTF-8.

Serialização JSON: Gson 2.15.0. Após alterar pom.xml, recarregar o projeto Maven no IntelliJ e reiniciar Application. A configuração de execução precisa conter DB_URL, DB_USER e DB_PASSWORD; variáveis de outra configuração não são herdadas automaticamente.

## API de produtos

GET /api/products retorna HTTP 200 com items, page, pageSize e hasNext. Acesso público. Página inicial: 1; tamanho fixo: 12 produtos. GET /api/products?page=2 acessa a página seguinte. Página posterior ao catálogo retorna items: [] e hasNext: false. Não há contagem total nesta versão.

Cada item contém id, name, slug, category (id, name e slug), startingPrice, available e featured. startingPrice é o menor preço entre as variações ativas que atendem aos filtros de medidas/acabamento, inclusive esgotadas; available indica se alguma dessas variações possui estoque físico superior ao reservado. Sem filtros de variação, todas as variações ativas participam. O preço é serializado a partir de BigDecimal. Disponibilidade da listagem é informativa e deve ser revalidada no checkout.

Produtos, categorias e variações inativos não participam da consulta. Produtos sem variações ativas não são listados; produtos com variações ativas esgotadas permanecem visíveis com available: false. Agrupamento por produto impede duplicação por variação; ordenação utiliza ID como critério principal ou desempate, mantendo a paginação determinística em um catálogo estável. A consulta busca até 13 registros para identificar a próxima página, retornando no máximo 12.

Parâmetros opcionais: page (inteiro de 1 a 2147483647, padrão 1), category (slug da categoria), q (busca por nome), sort (ordenação), minPrice e maxPrice (limites de preço), widthCm, heightCm e finish (seleção de variações). Slugs possuem de 1 a 120 caracteres, letras minúsculas ASCII e números, com hífens simples entre segmentos. Exemplos: molduras, quadros, espelhos e molduras-decorativas. A correspondência com categories.slug é exata. Parâmetros podem aparecer em qualquer ordem e são decodificados como UTF-8 antes da validação.

Exemplos: /api/products?category=molduras e /api/products?page=2&category=quadros. Categoria válida inexistente ou inativa retorna página vazia com HTTP 200; o filtro é aplicado no SQL antes da paginação. Sem category, a listagem permanece sem filtro. O slug é vinculado por PreparedStatement, sem interpolação de entrada no SQL.

Busca textual: q contém de 1 a 160 caracteres após remoção de espaços nas extremidades. Correspondência por trecho do nome, sem distinção entre maiúsculas e minúsculas. Acentos são significativos; não há extensão unaccent ou busca aproximada. Espaços internos são preservados. Ausência de q mantém a listagem sem busca; q vazio ou composto apenas por espaços retorna 400.

Exemplos: /api/products?q=espelho e /api/products?category=molduras&q=essencial&page=1. Categoria e nome são combinados com AND antes da paginação. Sem resultados retorna items: [] e HTTP 200. A consulta usa POSITION e parâmetros JDBC; % e _ são caracteres literais, não curingas. Termos nunca são concatenados ao SQL.

Ordenação: sort aceita id (padrão), price_asc e price_desc. Preço de ordenação corresponde a startingPrice, o menor preço das variações ativas selecionadas pelos filtros, inclusive esgotadas. Produtos com o mesmo preço são ordenados por ID crescente em ambas as direções. A ordenação é aplicada pelo PostgreSQL antes de LIMIT/OFFSET. Exemplos: /api/products?sort=price_asc e /api/products?category=molduras&q=essencial&sort=price_desc&page=1. Valores de ordenação são convertidos para enum e mapeados para trechos SQL fixos; entrada arbitrária não integra ORDER BY.

Faixa de preço: minPrice e maxPrice são opcionais e inclusivos. Aplicam-se ao startingPrice do produto, não à existência de qualquer variação dentro da faixa. O agrupamento considera as variações ativas que atendem às medidas e ao acabamento selecionados; os limites são aplicados com HAVINe MIN(v.price), antes da ordenação e paginação.

Formato monetário: de 0 a 9999999999.99, com até dez dígitos inteiros e duas casas decimais, usando ponto. Exemplos válidos: 50, 50.0 e 50.00. Valores negativos, vírgula, notação científica, espaços ou mais de duas casas retornam 400. Quando ambos são informados, minPrice deve ser menor ou igual a maxPrice. Ausência de um limite deixa esse lado aberto. Cálculo e vinculação JDBC usam BigDecimal.

Exemplos: /api/products?minPrice=50&maxPrice=100 e /api/products?category=molduras&q=essencial&maxPrice=80&sort=price_asc. Filtros são validados pelo record ProductFilter, compartilhado entre handler e repositório. Uma faixa sem resultados retorna items: [] e HTTP 200.

Filtros de variação: widthCm e heightCm são opcionais e comparam medidas exatas em centímetros. Valores entre 0.01 e 999999.99, com até seis dígitos inteiros e duas casas decimais, usando ponto. Largura e altura não são invertidas automaticamente; a referência INTERNAL/EXTERNAL permanece a cadastrada na variação.

finish compara o acabamento completo sem distinção de maiúsculas/minúsculas, mantendo acentos significativos. Texto de 1 a 120 caracteres após remoção de espaços nas extremidades; espaços internos preservados. Exemplo: finish=Preto%20fosco.

Medidas e acabamento são condições AND sobre a mesma variação ativa antes do agrupamento. Uma combinação sem correspondência retorna página vazia, mesmo quando cada atributo existe em variações diferentes. startingPrice e available descrevem apenas as variações correspondentes. A rota de detalhes continua retornando todas as variações ativas do produto.

Exemplos: /api/products?widthCm=20&heightCm=30&finish=Preto%20fosco e /api/products?category=molduras&widthCm=20&heightCm=30&maxPrice=80&sort=price_asc. Todos os valores são vinculados por PreparedStatement.

Parâmetros desconhecidos, repetidos (inclusive nomes equivalentes após decodificação), vazios ou inválidos retornam HTTP 400 com error: INVALID_QUERY. POST e outros métodos retornam 405 com Allow: GET. Erros de banco/configuração retornam 500 com mensagem genérica.

Reiniciar Application após compilar; DB_URL, DB_USER e DB_PASSWORD devem estar configuradas nessa execução. O papel ecommerce_app utiliza as permissões SELECT já concedidas às tabelas de catálogo.

## Detalhes de produto

GET /api/products/{id} retorna um produto com id, name, slug, description, material, category, featured, variants e images. Variações ativas incluem SKU, medidas, referência de medida, acabamento, preço e availableQuantity (estoque físico menos reserva). Variações esgotadas permanecem na resposta com quantidade zero. Imagens são ordenadas por displayOrder e ID; ausência de imagens retorna [].

ID inválido retorna HTTP 400 com INVALID_PRODUCT_ID. Produto inexistente, inativo, de categoria inativa ou sem variação ativa retorna HTTP 404 com PRODUCT_NOT_FOUND. A rota de detalhes não aceita parâmetros de consulta; parâmetros não vazios retornam 400. Caminhos com segmentos adicionais retornam 404.

## Testes automatizados

Testes JUnit 5 em backend/src/test/java verificam o contrato HTTP com servidor local em porta efêmera e repositório controlado. Cobertura: combinação de busca, categoria, faixa de preço, ordenação e página, caracteres especiais e limites de tamanho, decodificação de parâmetros, rejeição de entradas inválidas/repetidas, lista vazia, métodos HTTP, detalhes de produto e resposta genérica de erro. A suíte não utiliza credenciais nem altera o PostgreSQL; a consulta SQL real requer validação de integração separada.

Formatação automática: o backend segue o palantir-java-format, aplicado pelo Spotless (no diretório backend, mvn spotless:apply, ou na janela Maven do IntelliJ, Plugins → spotless → spotless:apply). O frontend segue o Prettier (no diretório frontend, npm run format). O CI recusa código fora do formato. O Reformat Code padrão do IntelliJ usa outro estilo e não deve ser usado nos arquivos Java.

Integração contínua em .github/workflows/ci.yml: a cada push no master e em cada pull request, o GitHub Actions confere a formatação, sobe um PostgreSQL 18 vazio, cria os bancos de teste pelos scripts de db/, executa mvn test e confere que nenhum teste de banco foi ignorado. O frontend é compilado e passa pelos testes Playwright. Nenhuma credencial ou dado da loja é usado.

Testes de ponta a ponta contra o backend de verdade ficam em frontend/e2e. O CI cria um banco casa_e2e com os scripts de db/ e a loja mínima de frontend/e2e/loja.sql, gera o JAR e roda npm run test:e2e:backend, que sobe o backend na porta 8080 e o Vite na 5173 e cobre cadastro, login, compra com retirada, pagamento e cancelamento. Para rodar no PC, pare o backend do IntelliJ antes: o teste se recusa a usar um servidor que já esteja na porta 8080, para nunca tocar no banco da loja. O banco usado vem de E2E_DB_URL, E2E_DB_USER e E2E_DB_PASSWORD.

Execução pelo Maven: no diretório backend, executar mvn test ou usar a janela Maven do IntelliJ, Lifecycle → test. Após a alteração do pom.xml, recarregar o projeto Maven. Dependências de teste: JUnit Jupiter 6.1.3 e Maven Surefire 3.7.0. As versões de todos os plugins do Maven ficam fixas no pom.xml, e o build recusa JDK anterior ao 25 ou Maven anterior ao 3.9. Logs do Password4j seguem para o java.util.logging pelo slf4j-jdk14.

Teste de integração PostgreSQL: ProductRepositoryIntegrationTest executa apenas consultas SELECT no catálogo existente. Configurar DB_URL, DB_USER e DB_PASSWORD na execução do teste e manter dados estáveis durante a execução. A verificação compara filtros combinados, preço mínimo e disponibilidade com os detalhes das variações e confere ordenação por preço/desempate por ID. Sem credenciais ou catálogo ativo, a execução é marcada como abortada por pré-condição, sem falha. O teste não cria estrutura, não carrega dados e não modifica estoque.

Resultado da conferência dos critérios de aceite do PRD em [docs/VALIDACAO.md](docs/VALIDACAO.md).

## Cadastro de clientes

POST /api/auth/register recebe application/json em UTF-8, com exatamente name, email e password como strings. Campos desconhecidos (incluindo role), repetidos, ausentes, nulos ou de tipos diferentes são rejeitados. Limite do corpo: 16 KiB. JSON é validado em modo estrito, com rejeição de conteúdo adicional e UTF-8 malformado.

name: de 1 a 150 caracteres após remoção de espaços nas extremidades, sem caracteres de controle. email: normalizado por remoção de espaços nas extremidades e conversão para minúsculas; formato ASCII local@dominio, domínio com ponto, até 254 caracteres e parte local até 64. Endereços internacionalizados e partes locais entre aspas não integram este contrato.

password: de 15 a 128 pontos de código Unicode, sem truncamento ou remoção de espaços; sequências compostas apenas por espaços e substitutos Unicode isolados são rejeitados. Sem exigência de classes de caracteres. Esta etapa não inclui verificação de senhas comprometidas, MFA ou recuperação de conta.

Password4j 1.8.4: Argon2id v19 com memória de 19456 KiB, duas iterações, paralelismo 1, saída de 32 bytes e salt aleatório de 16 bytes por senha. O banco recebe o hash codificado com parâmetros e salt. Senha e hash não integram a resposta ou os logs do cadastro. Parâmetros baseados na recomendação de armazenamento de senhas da OWASP: https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html

Resposta 201: id, name, email e role. Cadastro público cria somente CUSTOMER por padrão do banco; não abre sessão automaticamente. Respostas usam Cache-Control: no-store. Email existente, inclusive com diferença de caixa ou espaços, retorna 409 com EMAIL_ALREADY_REGISTERED. A restrição única do PostgreSQL arbitra cadastros concorrentes; não há pré-consulta de disponibilidade.

Erros: 400 INVALID_REGISTRATION para dados/corpo inválidos; 400 INVALID_QUERY para parâmetros na URL; 413 PAYLOAD_TOO_LARGE; 415 UNSUPPORTED_MEDIA_TYPE; 405 METHOD_NOT_ALLOWED com Allow: POST; 500 INTERNAL_SERVER_ERROR para falha de infraestrutura, sem detalhes internos.

Permissões: aplicar os GRANT documentados em docs/DATABASE-ACCESS.md pelo pgAdmin antes de usar o cadastro com ecommerce_app. Recarregar Maven após alterar pom.xml e reiniciar Application com DB_URL, DB_USER e DB_PASSWORD.

Exemplo de requisição no PowerShell, com identidade sintética:

```powershell
$body = @{
    name = 'Cliente de Teste'
    email = 'cliente@exemplo.test'
    password = 'Uma frase longa de teste!'
} | ConvertTo-Json

Invoke-RestMethod -Method Post `
    -Uri 'http://127.0.0.1:8080/api/auth/register' `
    -ContentType 'application/json; charset=utf-8' `
    -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
```

O exemplo efetua uma gravação no banco configurado. Repetição com o mesmo email retorna conflito. O servidor permanece vinculado ao loopback; esta etapa não inclui publicação externa ou integração de login.

## Login, sessão e logout

POST /api/auth/login recebe email e password e retorna user e csrfToken, com cookie HttpOnly de oito horas. GET /api/auth/me consulta a sessão e retorna os dados públicos atuais do usuário. POST /api/auth/logout exige o cookie e X-CSRF-Token e retorna 204 após revogar a sessão.

Configuração, contrato de erros, proteção de origem, atributos de cookie e teste PowerShell completo estão em [docs/AUTHENTICATION.md](docs/AUTHENTICATION.md). Aplicar as permissões de login/sessões de [docs/DATABASE-ACCESS.md](docs/DATABASE-ACCESS.md) pelo pgAdmin antes do teste com ecommerce_app.

## Recuperação de senha

Na tela de login, Esqueci minha senha envia um link válido por 30 minutos e de uso único. A resposta é sempre a mesma, exista ou não a conta, e há limite de três pedidos por hora. Por padrão o email vira um arquivo .eml na pasta outbox/ do diretório de execução; com MAIL_TRANSPORT=smtp é enviado de verdade, por exemplo pelo Gmail com senha de app, conforme [docs/EMAIL.md](docs/EMAIL.md). Ao salvar a nova senha, todas as sessões da conta são encerradas. Ativação local: executar [docs/PASSWORD-RESET-SETUP.sql](docs/PASSWORD-RESET-SETUP.sql) no pgAdmin como proprietário e reiniciar Application. Contrato em [docs/PASSWORD-RESET.md](docs/PASSWORD-RESET.md).


## Confirmação de email

Ao se cadastrar, a pessoa recebe um link válido por 48 horas. Até confirmar, entra na conta normalmente mas não fecha pedido nem pede orçamento, e Minha conta mostra o botão Reenviar link. Contas antigas ficam confirmadas pelo script [db/008-confirmacao-de-email.sql](db/008-confirmacao-de-email.sql). Contrato em [docs/EMAIL-CONFIRMATION.md](docs/EMAIL-CONFIRMATION.md).

## Verificação em duas etapas

Contas ADMIN podem ligar, em Minha conta, a verificação em duas etapas: o login do painel passa a pedir também o código de um aplicativo autenticador do celular. Ativação local: executar [db/010-verificacao-em-duas-etapas.sql](db/010-verificacao-em-duas-etapas.sql) como proprietário. Detalhes e o que fazer se o celular for perdido em [docs/TWO-FACTOR.md](docs/TWO-FACTOR.md).

## Avisos para a loja

Quando um pedido é pago, uma encomenda recebe sinal ou saldo, ou chega um pedido de orçamento ou uma solicitação de atendimento, a loja recebe um email com os detalhes e o link para o painel. Vai para STORE_NOTIFICATION_EMAIL ou, sem ela, para o endereço de MAIL_FROM. Ativação local: executar [db/009-avisos-para-a-loja.sql](db/009-avisos-para-a-loja.sql) como proprietário. Detalhes em [docs/EMAIL.md](docs/EMAIL.md).

## Limites de tentativas e limpeza

Login aceita 30 requisições por endereço a cada 15 minutos, 10 tentativas por email vindas do mesmo endereço e 100 por email no total, também a cada 15 minutos; um login correto zera a contagem daquele email. Endereços IPv6 contam pela rede /64. O código da verificação em duas etapas aceita 10 erros por conta a cada 15 minutos, mesmo que a pessoa entre de novo com a senha. Cadastro aceita 10 requisições por endereço por hora e redefinição de senha, 10 a cada 15 minutos. Cada cliente cria no máximo 10 pedidos por hora (429 TOO_MANY_ORDERS) e 5 pedidos de orçamento a cada 24 horas (429 TOO_MANY_QUOTES). O excesso responde 429 TOO_MANY_ATTEMPTS com Retry-After. No máximo 8 cálculos de senha rodam ao mesmo tempo; quando todos estão ocupados por mais de 5 segundos, a resposta é 503 SERVER_BUSY. Os contadores ficam em memória e recomeçam quando Application reinicia. Atrás de um proxy reverso que acrescenta X-Forwarded-For, defina TRUST_PROXY=true para contar pelo endereço do cliente.

Uma vez por dia, sessões e links de redefinição vencidos há mais de 30 dias são apagados. Ativação local: executar [docs/RETENTION-GRANTS.sql](docs/RETENTION-GRANTS.sql) no pgAdmin como proprietário e reiniciar Application.

## Frontend do catálogo

Interface React com TypeScript e Tailwind CSS em frontend/. Página inicial, catálogo com busca e filtros, paginação, detalhes de produto, cadastro, login, consulta da conta e logout conectados à API Java. Carrinho local persistente com seleção de variações, edição de quantidades e consulta atualizada de preços e estoque. Instruções de execução e validação: [docs/FRONTEND.md](docs/FRONTEND.md).

## Checkout e pedidos

Revisão autenticada com retirada ou entrega local, totais calculados no backend e confirmação idempotente. Criação de pedido e reserva de estoque são atômicas, com snapshots comerciais e auditoria. Consulta dos próprios pedidos, cancelamento antes do pagamento e expiração automática de reservas. Pagamento simulado implementado com Pix/cartão à vista, aprovação ou recusa, tentativas idempotentes e baixa transacional de estoque.

Preparação de permissões, contratos HTTP, fluxo de teste e evidências: [docs/CHECKOUT.md](docs/CHECKOUT.md).

## Pagamentos simulados

POST /api/orders/{id}/payments/simulate registra uma tentativa simulada; GET /api/orders/{id}/payments consulta o histórico do próprio pedido. Aprovação confirma e baixa estoque; recusa preserva reserva e prazo original. Nenhuma cobrança externa ou coleta de dados bancários. Contratos, configuração e validação em [docs/PAYMENTS.md](docs/PAYMENTS.md).

## Administração de pedidos

Painel exclusivo para ADMIN com filtros, paginação, detalhes de recebimento e histórico. Transições de preparação até retirada/entrega e conclusão são validadas no backend, exigem pagamento aprovado e registram motivo e responsável em uma transação idempotente. As etapas não baixam estoque novamente. Contratos, configuração de acesso e evidências em [docs/ADMIN-ORDERS.md](docs/ADMIN-ORDERS.md).

## Gestão de estoque

Consulta administrativa por SKU/produto, filtros de estoque baixo, histórico e ajustes físicos idempotentes. Reduções respeitam reservas; saldo e auditoria são gravados atomicamente. Interface e API restritas a ADMIN. Contratos, testes e permissão adicional de leitura em [docs/INVENTORY.md](docs/INVENTORY.md).

## Solicitações de orçamento

Formulário de personalização, área de acompanhamento do cliente e fila administrativa de leitura implementados. Envios idempotentes, medidas internas/externas e análise manual sinalizada para tamanhos fora do padrão. Provisionamento aplicado na instância local em 15/12/2026 conforme [docs/QUOTES-SETUP.sql](docs/QUOTES-SETUP.sql); envio e consulta validados com API e PostgreSQL reais. Contrato e testes em [docs/QUOTES.md](docs/QUOTES.md). Propostas comerciais estão implementadas conforme o contrato específico; aprovação e encomendas estão descritas em [docs/CUSTOM-ORDERS.md](docs/CUSTOM-ORDERS.md).

## Propostas comerciais

Publicação administrativa de revisões imutáveis com especificações, custos, preço calculado no servidor, prazo e validade; histórico disponível ao cliente. Controle de concorrência por versão e expiração periódica. Código e testes concluídos; permissões aplicadas na instância local em 15/12/2026 conforme [docs/PROPOSALS-GRANTS.sql](docs/PROPOSALS-GRANTS.sql). Publicação e consulta pelo cliente validadas com API e PostgreSQL reais. Contrato e evidências em [docs/PROPOSALS.md](docs/PROPOSALS.md).

## Aprovação de propostas e encomendas

Cliente aprova a versão vigente da proposta, escolhe retirada ou entrega e cria uma única encomenda com total, sinal de 50% arredondado e saldo por diferença, em estado Aguardando sinal. Aprovação vencida ou de versão desatualizada é rejeitada; confirmação idempotente e transação única com a mudança do orçamento para APPROVED. Cliente e administração consultam encomendas e histórico. Provisionamento aplicado na instância local em 15/12/2026 conforme [docs/CUSTOM-ORDERS-SETUP.sql](docs/CUSTOM-ORDERS-SETUP.sql) e jornada validada. Contrato em [docs/CUSTOM-ORDERS.md](docs/CUSTOM-ORDERS.md).

## Pagamento do sinal, do saldo e produção

Cliente paga por simulação o sinal, que inicia a produção e define a previsão de conclusão em dias úteis, e depois o saldo, que libera a encomenda para retirada ou entrega. Administração registra as etapas Em produção, Aguardando saldo, Pronto, Em entrega e Concluído com motivo e histórico. Ativação local: executar [docs/CUSTOM-ORDER-PAYMENTS-SETUP.sql](docs/CUSTOM-ORDER-PAYMENTS-SETUP.sql) no pgAdmin como proprietário e reiniciar Application. Contrato em [docs/CUSTOM-ORDER-PAYMENTS.md](docs/CUSTOM-ORDER-PAYMENTS.md).

## Administração do catálogo

ADMIN cadastra e edita categorias, produtos, variações e imagens. Produto nasce fora do catálogo e vai à venda com ao menos uma variação ativa; nada é excluído, apenas desativado. Estoque inicial da variação gera movimento INITIAL_STOCK. As fotos dos produtos podem ser enviadas do computador ou do celular; o navegador reduz a foto e o backend a grava como JPEG na pasta uploads/products do diretório de execução (ou em UPLOAD_DIR), servida em /uploads/products/. Ativação local: executar [docs/CATALOG-ADMIN-GRANTS.sql](docs/CATALOG-ADMIN-GRANTS.sql) no pgAdmin como proprietário e reiniciar Application. Contrato em [docs/CATALOG-ADMIN.md](docs/CATALOG-ADMIN.md).

## Vendas de balcão

ADMIN registra vendas feitas na loja com busca por produto ou SKU, forma de pagamento e cliente opcional. A venda baixa o estoque uma única vez, respeita as reservas dos pedidos online e gera movimentos COUNTER_SALE. Ativação local: executar [docs/COUNTER-SALES-SETUP.sql](docs/COUNTER-SALES-SETUP.sql) no pgAdmin como proprietário e reiniciar Application. Contrato em [docs/COUNTER-SALES.md](docs/COUNTER-SALES.md).

## Página institucional, contatos e FAQ

As páginas Sobre a loja, Perguntas frequentes, Trocas e devoluções e Política de privacidade e o rodapé usam os dados de backend/src/main/resources/store.properties, que podem ser substituídos por variáveis de ambiente. Contato sem link configurado aparece só como texto. Para publicar, STORE_DEMO=false exige razão social, CPF ou CNPJ, endereço e email reais. Não há alteração no banco; após editar o arquivo, reiniciar Application. Contrato em [docs/STORE-INFO.md](docs/STORE-INFO.md).

## Atendimento, cancelamento e reembolso

Cliente abre solicitações de cancelamento, avaria, troca em até 30 dias ou alteração de encomenda e acompanha a decisão. Administração analisa, resolve ou recusa e pode registrar reembolso simulado; a reposição de estoque é opcional e nunca automática para avaria. Pedido pago antes da preparação pode ser cancelado pela administração com reembolso e reposição; encomenda pode ser cancelada pelo cliente antes do sinal. Ativação local: executar [docs/SUPPORT-REQUESTS-SETUP.sql](docs/SUPPORT-REQUESTS-SETUP.sql) no pgAdmin como proprietário e reiniciar Application. Contrato em [docs/SUPPORT-REQUESTS.md](docs/SUPPORT-REQUESTS.md).
