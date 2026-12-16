# Frontend — catálogo, conta e carrinho

## Escopo

React com TypeScript, Vite e Tailwind CSS. Página inicial responsiva, navegação por categoria, busca por nome, faixa de preço, ordenação, paginação e detalhes com seleção de variação. Os dados são consultados na API Java; não existe catálogo duplicado no frontend. Filtros e página são preservados durante a navegação entre catálogo e detalhes na mesma sessão da página.

Imagens ausentes são representadas por ilustrações CSS com descrição acessível. O detalhe identifica a ausência de fotografia e exibe a primeira imagem cadastrada quando disponível. Ilustrações não representam fotografias dos produtos. A marca no cabeçalho utiliza composição tipográfica; o arquivo vetorial oficial não integra esta entrega.

Cadastro, login, consulta de conta e logout integrados à autenticação Java. Carrinho persistido localmente com agrupamento por variação, edição de quantidades, remoção e consulta de preço/estoque. Checkout com revisão autenticada, recebimento e confirmação de pedido; consulta de pedidos e cancelamento antes do pagamento.

## Execução local

Pré-requisito: Node.js 22.12+ ou 24+, com npm, e backend em `http://127.0.0.1:8080`. A distribuição Node.js inclui npm. A instalação inicial das dependências utiliza `npm ci`, com versões resolvidas em `package-lock.json`.

No terminal PowerShell:

```powershell
Set-Location 'D:\Cursos PROG\Projects\Ecommerce\frontend'
npm ci
npm run dev
```

Endereço: `http://127.0.0.1:5173`. Em execuções posteriores, executar apenas `npm run dev`. Interrupção: Ctrl+C. O processo Java deve continuar em execução no IntelliJ.

Se as dependências já estiverem instaladas, o servidor também pode ser iniciado diretamente com Node:

```powershell
node node_modules/vite/bin/vite.js
```

`npm` não reconhecido indica que a distribuição Node.js com npm precisa estar instalada e disponível no PATH do terminal. Abrir um novo terminal após a instalação.

## Integração

O servidor de desenvolvimento encaminha `/api` e `/health` para o backend pelo proxy configurado em `vite.config.ts`. O navegador consulta caminhos relativos, sem URL de banco ou credenciais de PostgreSQL. Nenhuma alteração de esquema ou permissão é necessária para o catálogo.

Rotas de interface: `#home`, `#catalog`, `#product/{id}`, `#register`, `#login`, `#account`, `#cart`, `#checkout`, `#orders` e `#order/{id}`. A paginação utiliza `page`, tamanho definido pela API e `hasNext`; preço, estoque e variantes são apresentados conforme a resposta do servidor. O carrinho não é criado implicitamente pela consulta de detalhes.

Parâmetros aplicados: `q`, `category`, `minPrice`, `maxPrice` e `sort`. Alterações no formulário são confirmadas por Aplicar filtros. Nova seleção reinicia a página. Limpar filtros restaura o catálogo completo.

Requisições anteriores são canceladas ao trocar filtros ou produto, impedindo que respostas atrasadas substituam a consulta atual. Falhas de rede/API possuem estado de erro e nova tentativa. Resultado vazio possui mensagem específica. Disponibilidade é informativa e não constitui reserva de estoque.

## Compilação

```powershell
npm run build
```

O comando valida TypeScript e gera os arquivos em `dist/`. `npm run preview` permite inspecionar o build, mas não configura o proxy de desenvolvimento. Publicação exige encaminhamento de `/api` ao Java no servidor de hospedagem; esta entrega não publica serviços externos.

## Validação

Compilação TypeScript e build de produção. Verificação de navegador com API e PostgreSQL locais: carregamento dos oito produtos, busca por nome, ordenação por preço, seleção de produto, detalhes/SKU, retorno ao catálogo, resultado vazio e limpeza de filtros. Falha HTTP simulada e recuperação por nova tentativa. Viewports de 1440 e 390 pixels, sem transbordamento horizontal ou erros JavaScript.

## Referências

- Vite: https://vite.dev/guide/
- Tailwind com Vite: https://tailwindcss.com/docs/installation/using-vite

## Conta e sessão

Cadastro exige nome, email, senha de 15 a 128 pontos de código Unicode e confirmação idêntica. A confirmação é validada localmente e não integra o payload enviado ao Java. Senhas não são aparadas, transformadas ou persistidas pelo frontend. Restrições de formato e unicidade permanecem verificadas pelo backend.

Após HTTP 201, a interface confirma o cadastro, limpa os campos de senha e apresenta o login com email preenchido. Cadastro não inicia sessão implicitamente. O login envia somente email e password; conta apresenta nome e email retornados pelo servidor, sem edição de perfil nesta etapa.

Sessão armazenada exclusivamente no cookie HttpOnly emitido pelo backend. O frontend mantém apenas os dados públicos e o token CSRF em memória. Não utiliza localStorage ou sessionStorage para credenciais ou sessão. GET /api/auth/me restaura os dados ao carregar a aplicação e revalida o acesso ao navegar para #account. HTTP 401 exibe o formulário de login; falha de infraestrutura permite nova tentativa e não confirma autenticação.

Logout envia POST /api/auth/logout com X-CSRF-Token. A interface remove os dados da conta após resposta 204 ou 401. Falhas de rede/servidor são exibidas e permitem repetir a operação. Formulários bloqueiam envios simultâneos. Respostas antigas de consulta da sessão não substituem um login/logout mais recente.

### Origem no desenvolvimento

O backend permanece com APP_ORIGIN padrão http://127.0.0.1:8080. O proxy Vite mapeia apenas o cabeçalho Origin exatamente igual a http://127.0.0.1:5173 para a origem do backend. Origens diferentes são preservadas e rejeitadas pelo Java. Não há remoção indiscriminada do cabeçalho, desativação de CSRF ou liberação de CORS. Sec-Fetch-Site e token CSRF continuam sujeitos à validação do servidor.

Essa configuração pertence ao servidor local do Vite, vinculado a 127.0.0.1. Em publicação, APP_ORIGIN deve corresponder à origem pública e cookies HTTPS devem usar Secure; o proxy local não constitui configuração de produção.

### Testes de conta

Testes reproduzíveis em frontend/tests/auth.spec.ts utilizam respostas controladas da API e não modificam o banco. Cobrem cadastro, payload sem campos adicionais, login, restauração da sessão, logout com CSRF, ausência de credenciais no armazenamento Web, senha inválida, confirmação divergente, email duplicado, credenciais incorretas, visibilidade da senha, expiração, falha de consulta e falha de logout.

```powershell
Set-Location 'D:\Cursos PROG\Projects\Ecommerce\frontend'
npx playwright install chromium
npm run test:e2e
```

Alternativa com Chrome já instalado:

```powershell
$env:PLAYWRIGHT_CHANNEL = 'chrome'
npm run test:e2e
```

O runner inicia o Vite quando necessário. Os testes simulados não exigem backend nem credenciais PostgreSQL. Artefatos de falha ficam em test-results/ e não são versionados.

Validação adicional executada com backend e PostgreSQL reais: login da conta de demonstração existente, cookie HttpOnly e SameSite=Strict, recarga autenticada, logout, consulta posterior com HTTP 401, cadastro duplicado com HTTP 409, origem externa com HTTP 403 e origem local aceita. Essa verificação cria e revoga uma sessão, sem inserir uma nova conta. Build TypeScript e seis testes de navegador aprovados.

## Carrinho

A rota #cart apresenta itens por variação, nome, SKU, medidas, referência INTERNAL/EXTERNAL, acabamento, quantidade, preço unitário e subtotal. Adição ocorre nos detalhes do produto, sem exigir autenticação. O cabeçalho contabiliza a soma das quantidades. Repetições da mesma variação são agrupadas; variações distintas permanecem em linhas separadas.

Persistência: chave localStorage casa.cart.v1, objeto com version: 1 e items contendo apenas productId, variantId e quantity. Não são persistidos preços, informações pessoais ou credenciais. O carrinho pertence ao navegador/origem e permanece após logout; não é vinculado à conta nesta etapa. Mudanças em outra aba da mesma origem são sincronizadas pelo evento storage. Escritas concorrentes entre abas seguem a última gravação, sem garantia transacional.

Leitura valida formato, versão, identificadores inteiros positivos seguros, quantidades e duplicação de variações. Conteúdo inválido produz aviso e estado vazio. Falha de armazenamento mantém o carrinho em memória e informa que a persistência não foi realizada.

Limites da interface: até 100 variações distintas e 99 unidades por variação, respeitando a disponibilidade consultada. Quantidades são inteiras positivas; entrada vazia, fracionária ou acima do limite é rejeitada. Produtos esgotados não podem ser adicionados. Adições somam o conteúdo existente antes de verificar disponibilidade. Valores presentes no navegador não constituem autorização de compra.

Ao abrir o carrinho ou acionar Atualizar preços e estoque, o frontend consulta os detalhes de cada produto único. Quantidades não são apagadas ou reduzidas silenciosamente quando o estoque diminui. O item é sinalizado para ajuste ou remoção. Produto desativado/inexistente ou variação ausente permanece identificado para remoção. Erros de rede/servidor mantêm os itens e permitem nova tentativa.

O subtotal utiliza os preços atuais da API. Conversão para centavos ocorre por preço unitário; multiplicação e soma utilizam BigInt e formatação monetária preserva a fração, inclusive em totais superiores ao limite seguro de Number. Quando algum preço não pode ser consultado, o resumo exibe A conferir, evitando total parcial. Estoque insuficiente é sinalizado mesmo quando o preço permite calcular o subtotal.

O carrinho isoladamente não cria pedidos nem reserva/baixa estoque. Frete não integra seu subtotal. O checkout revalida preços, disponibilidade e identidade no servidor e cria o pedido com reserva transacional. Contrato e preparação do banco em [CHECKOUT.md](CHECKOUT.md). Pagamento exclusivamente simulado na tela do pedido, com aprovação/recusa e histórico; contrato em [PAYMENTS.md](PAYMENTS.md).

### Validação do carrinho

Testes em frontend/tests/cart.spec.ts: agrupamento por variação, separação de acabamentos, edição, persistência após recarga, remoção, limite por estoque acumulado, rejeição de quantidade fracionária, preço adulterado no armazenamento, atualização de preço, redução/ausência de estoque, produto/variação indisponível, falha de rede e recuperação, armazenamento inválido/bloqueado, sincronização entre abas e subtotal de grande valor. Executados pelo mesmo comando npm run test:e2e.

Validação com API e PostgreSQL reais: seleção de duas unidades, subtotal correspondente ao preço consultado, persistência, remoção e layout de 390 pixels sem transbordamento horizontal. Apenas consultas ao catálogo; nenhuma reserva ou pedido criado.

## Pagamento simulado

Painel integrado ao detalhe do pedido, com Pix/cartão à vista, seleção de aprovação ou recusa e histórico de tentativas. Nenhum dado bancário é coletado. Atualização do estado do pedido e recuperação idempotente descritas em [PAYMENTS.md](PAYMENTS.md). Os testes de navegador usam um worker para limitar o consumo de memória.

## Administração de pedidos

Rotas #admin/orders e #admin/order/{id}, restritas a ADMIN. Navegação administrativa exibida conforme perfil; autorização efetiva no backend. Filtros por situação/modalidade, paginação, detalhes, motivos e histórico de transições. Testes em frontend/tests/admin-orders.spec.ts. Contrato e preparação de acesso em [ADMIN-ORDERS.md](ADMIN-ORDERS.md).

## Estoque administrativo

Rotas #admin/inventory e #admin/inventory/{variantId}, com busca, paginação, alerta de estoque baixo e histórico. Ajustes de entrada/saída exigem motivo, preservam reservas e mantêm confirmações incertas entre recargas para recuperação idempotente. Testes em frontend/tests/inventory.spec.ts; contrato e configuração em [INVENTORY.md](INVENTORY.md).

## Orçamentos personalizados

Rotas #personalize, #quotes, #quote/{id}, #admin/quotes e #admin/quote/{id}. Formulário autenticado, confirmação recuperável entre recargas, bloqueio de impressão em espelhos e aviso para medidas especiais. Cliente consulta apenas recursos próprios; fila administrativa exige ADMIN. Sete testes em frontend/tests/quotes.spec.ts. Contrato e ativação em [QUOTES.md](QUOTES.md).

## Propostas comerciais

Histórico integrado aos detalhes de orçamento. ADMIN informa especificações, componentes e prazo; cliente visualiza valores, validade e versões anteriores. Confirmação pendente mantém conteúdo e versão entre recargas. Testes em frontend/tests/proposals.spec.ts. Contrato e ativação em [PROPOSALS.md](PROPOSALS.md).

## Página institucional e FAQ

Rotas #about e #faq, públicas. Descrição, endereço, horário, contatos e perguntas vêm de GET /api/store; o rodapé usa os mesmos dados e mantém nome e frase padrão se a API falhar. Contato sem link configurado aparece só como texto. Testes em frontend/tests/store.spec.ts. Contrato e configuração em [STORE-INFO.md](STORE-INFO.md).
