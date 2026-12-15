# Solicitações de orçamento personalizado

Revisão: 15/12/2026. API, interface, validação e ativação em casa_das_molduras concluídas. QUOTES-SETUP.sql aplicado pelo pgAdmin com conexão de proprietário.

## Escopo do incremento

Envio autenticado de solicitação, consulta dos próprios orçamentos, filtros e paginação, detalhe de especificações e fila administrativa de leitura. Peças: moldura, quadro e espelho. O cliente informa medidas em centímetros, referência interna/externa, acabamento, necessidade de impressão e observações.

A solicitação não aprova especificações, gera encomendas ou processa sinal/saldo. A publicação administrativa de propostas e a expiração estão implementadas no incremento descrito em [PROPOSALS.md](PROPOSALS.md), ativado na instância local em 15/12/2026. custom_orders permanece fora deste incremento.

A solicitação isolada não representa compra, não reserva ou baixa produtos prontos e não registra pagamento. Sem upload ou pré-visualização de arte.

## Modelo de dados e provisionamento

Colunas e restrições de quotes/quote_revisions inspecionadas por consultas somente leitura no pgAdmin. quotes já contém user_id, product_type, width_cm, height_cm, measurement_reference, desired_finish, requires_printing, notes, status, cancellation_reason e created_at. Tipos permitidos FRAME/ARTWORK/MIRROR; referência INTERNAL/EXTERNAL; medidas positivas; impressão não permitida para MIRROR.

Situações existentes: RECEIVED, UNDER_REVIEW, RESPONDED, APPROVED, EXPIRED e CANCELLED. Nova solicitação usa o padrão RECEIVED do banco. Cancelamento exige motivo, conforme restrição existente. Resposta e vencimento são gerenciados pelo incremento de propostas; cancelamento permanece fora do contrato de solicitação.

[QUOTES-SETUP.sql](QUOTES-SETUP.sql) é uma alteração manual e transacional, aplicada uma única vez pelo proprietário no pgAdmin:

- Adiciona quotes.idempotency_key UUID, inicialmente nulo nos registros existentes.
- Cria UNIQUE (user_id, idempotency_key), preservando registros legados sem chave.
- Concede SELECT em quotes para ecommerce_app.
- Concede INSERT apenas nas colunas de solicitação, user_id e idempotency_key.
- Concede USAGE na sequência quotes_id_seq.

Não concede UPDATE, DELETE, alteração de perfis, escrita em revisões ou DDL para o runtime. As permissões de leitura de id/name/email em users já integram a configuração de autenticação. O frontend não recebe acesso direto ao PostgreSQL. A aplicação não cria ou modifica schema na inicialização.

Pré-condições verificadas por consulta somente leitura em 15/12/2026: coluna idempotency_key ausente, restrição nova ausente nos metadados inspecionados e sequência public.quotes_id_seq confirmada; tabelas e papel existentes. Falha de qualquer etapa reverte a transação. Reiniciar Application após provisionamento para carregar as novas rotas.

## API

Autenticação obrigatória. A identidade do cliente deriva da sessão; userId, role e status no corpo são rejeitados. Cliente não consulta recursos alheios. Rotas administrativas exigem ADMIN ativo, revalidado no servidor em cada requisição. Não há cadastro público de administrador.

| Método e rota | Contrato |
| --- | --- |
| POST /api/quotes | Cria solicitação com chave de confirmação |
| GET /api/quotes | Página dos próprios orçamentos |
| GET /api/quotes/{id} | Detalhe do próprio orçamento |
| GET /api/quotes/by-key/{uuid} | Recupera o próprio envio pela confirmação |
| GET /api/admin/quotes | Fila de todos os clientes |
| GET /api/admin/quotes/{id} | Especificações e identificação do cliente |

Respostas JSON UTF-8 com Cache-Control: no-store. POST exige origem permitida e X-CSRF-Token da sessão, além de um único Idempotency-Key UUID canônico. As rotas administrativas de solicitação são somente leitura; publicação de resposta utiliza o endpoint específico de propostas descrito em PROPOSALS.md.

Corpo estrito de até 16 KiB, com exatamente sete campos:

```json
{
  "productType": "FRAME",
  "widthCm": 30,
  "heightCm": 40,
  "measurementReference": "INTERNAL",
  "desiredFinish": "Preto fosco",
  "requiresPrinting": false,
  "notes": "Levarei a fotografia à loja."
}
```

productType e measurementReference devem pertencer aos valores definidos. widthCm/heightCm são números decimais entre 0.01 e 999999.99, com até duas casas; não aceitam string, notação científica ou arredondamento. Conversão para BigDecimal e escala de duas casas preservam equivalência entre 30 e 30.00.

Acabamento: 1–120 unidades UTF-16 após strip. Observações: 1–2000 após strip. Não aceitam controles ou substitutos Unicode isolados. requiresPrinting deve ser booleano explícito; true com MIRROR é rejeitado. Campos desconhecidos/repetidos, tipos nulos/incorretos, UTF-8 malformado ou conteúdo após o JSON retornam 400.

Medidas de 10 a 100 cm por lado pertencem ao intervalo padrão. Valores externos, dentro dos limites técnicos, são recebidos com requiresManualReview true e aviso na interface. A aceitação da solicitação não confirma viabilidade de fabricação.

## Consulta e isolamento

Listagens aceitam apenas page e status. Página positiva, padrão 1; tamanho 20; ordenação por ID decrescente; consulta de até 21 registros para hasNext. Filtros são aplicados em PreparedStatement antes da paginação e o offset é calculado em long. Situação deve pertencer ao conjunto existente. Valores vazios, repetidos ou desconhecidos recebem 400.

Detalhe retorna id, especificações originais, status, cancellationReason quando houver, createdAt em UTC, requiresManualReview e customer com id, name e email. Não retorna chaves de confirmação de outros registros, hashes ou tokens.

Consultas do cliente vinculam user_id em SQL, inclusive recuperação por chave. Solicitação inexistente ou pertencente a terceiro recebe o mesmo 404 QUOTE_NOT_FOUND. Administração acessa todas as solicitações somente após requireAdmin.

## Idempotência e transação

A chave UUID pertence ao cliente. Advisory lock por cliente/chave serializa criação e recuperação. O backend consulta a chave, compara todos os campos normalizados e insere apenas na ausência de registro.

Criação retorna 201 com quote e replayed false. Repetição equivalente retorna 200 com o registro persistido e replayed true. Conteúdo divergente para a mesma chave/cliente retorna 409 QUOTE_IDEMPOTENCY_CONFLICT. A mesma chave em clientes diferentes não compartilha recursos. UNIQUE (user_id, idempotency_key) protege também a persistência.

INSERT e leitura do resultado ocorrem em uma transação, com rollback em falha. Nenhuma referência a pedidos de produtos prontos, pagamento ou estoque integra o repositório de solicitações.

## Interface

- #personalize: formulário autenticado, medidas/referência explícitas, impressão bloqueada para espelho e aviso de análise manual.
- #quotes e #quote/{id}: área do cliente, filtros/paginação e consulta das especificações.
- #admin/quotes e #admin/quote/{id}: fila administrativa e identificação do solicitante.

Links em Personalização, Minha conta e Administração. Carregamento, erro, vazio e nova tentativa em consultas. Detalhes apresentam data em America/Sao_Paulo.

Envio bloqueia clique repetido. Confirmação incerta mantém UUID e conteúdo original em sessionStorage por cliente; novas solicitações ficam bloqueadas até recuperação ou repetição idempotente. Reabertura consulta by-key antes de reenviar. Falha de armazenamento impede envio sem proteção. Dados de sessão e senhas não são persistidos nessa estrutura.

## Erros

| HTTP e código | Condição |
| --- | --- |
| 400 INVALID_QUOTE_REQUEST | Corpo ou especificações inválidas |
| 400 INVALID_QUOTE_QUERY | Filtros ou parâmetros fora do contrato |
| 400 INVALID_QUOTE_ID | Identificador inválido |
| 400 INVALID_IDEMPOTENCY_KEY | UUID ausente, repetido ou inválido |
| 401 UNAUTHORIZED | Sessão ausente/inválida |
| 403 ADMIN_REQUIRED | Cliente em rota administrativa |
| 403 FORBIDDEN | Origem ou CSRF inválido |
| 404 QUOTE_NOT_FOUND | Recurso inexistente ou de outro cliente |
| 409 QUOTE_IDEMPOTENCY_CONFLICT | Confirmação reutilizada com outros dados |
| 413 PAYLOAD_TOO_LARGE | Corpo superior a 16 KiB |
| 415 UNSUPPORTED_MEDIA_TYPE | Conteúdo diferente de application/json |

Erros de infraestrutura retornam 500 genérico. Logs incluem apenas tipo da falha ou SQLState, sem conteúdo da solicitação ou credenciais.

## Evidências de validação

Execução em 15/12/2026:

- Build Java e TypeScript/Vite aprovados.
- Suíte Java: 337 testes aprovados, incluindo quatro testes JDBC de orçamento; um teste de catálogo abortado por ausência de credenciais. Quatro testes de escrita de estoque não foram ativados nessa execução.
- Suíte frontend: 50 testes aprovados com um worker Chrome headless. Sete casos de orçamento: acesso autenticado/RBAC, corpo normalizado e CSRF, clique duplo, impressão de espelho/medidas especiais, resposta perdida, recarga com conteúdo pendente, filtros/paginação, recurso de terceiro e fila administrativa. Detalhe em 360 pixels sem transbordamento horizontal.
- PostgreSQL 18 descartável: seis criações simultâneas produziram um único registro; replay equivalente; conflito de conteúdo; isolamento por proprietário/chave; rollback de FK inválida; leitura de registro legado sem chave; filtro antes da paginação; valores decimais preservados.
- Banco casa_das_molduras: QUOTES-SETUP.sql aplicado transacionalmente pelo pgAdmin em 15/12/2026; Application reiniciada. Solicitação sintética nº 1 criada pela interface com espelho de 120 × 70 cm, referência EXTERNAL e análise manual sinalizada. Consulta pelo cliente e pelo ADMIN validadas; replay equivalente retornou 200 com o mesmo ID, conteúdo divergente retornou 409 e consulta pela rota de cliente de outro proprietário retornou 404. Layout de 360 pixels validado. Totais de estoque preservados: 80 unidades físicas e zero reservas. Sessões de verificação encerradas e Chrome headless fechado.

Teste JDBC opt-in: QuoteRepositoryIntegrationTest, habilitado por QUOTE_TEST_ALLOW_WRITES=isolated, utiliza exclusivamente 127.0.0.1:55441/postgres, proprietário quote_test_owner e runtime ecommerce_app. A fixture em backend/src/test/resources/quotes-fixture.sql deve ser carregada em cluster novo e descartável, seguida de docs/QUOTES-SETUP.sql. Não utiliza DB_URL ou credenciais da loja. A fixture é exclusiva de testes e não deve ser aplicada no banco da aplicação.
