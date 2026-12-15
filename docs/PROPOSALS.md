# Propostas comerciais de personalização

Revisão: 15/12/2026. API, interface, testes e ativação na instância casa_das_molduras concluídos. PROPOSALS-GRANTS.sql aplicado pelo pgAdmin com conexão de proprietário.

## Escopo

Publicação administrativa de propostas com especificações, componentes de custo, preço de produção, prazo, percentual de sinal e validade. Cliente consulta versões e condições do próprio orçamento. Revisões anteriores permanecem imutáveis.

Não inclui aprovação, escolha do recebimento, encomenda, cobrança de sinal/saldo ou início de produção. Aprovação e criação da encomenda estão em [CUSTOM-ORDERS.md](CUSTOM-ORDERS.md). Preço de produção não contém frete; o total da encomenda e suas parcelas serão confirmados no incremento de aprovação. A publicação não movimenta produtos prontos.

## Persistência e permissões

Utiliza quote_revisions e quotes existentes. Nenhuma coluna ou tabela é adicionada. A restrição UNIQUE (quote_id, revision_number) protege a sequência de versões. Campos publicados: quote_id, created_by, revision_number, specifications, cost_breakdown, production_price, production_days, deposit_percentage, created_at e valid_until.

cost_breakdown armazena JSON da lista de componentes normalizados. Registros legados com discriminação textual permanecem legíveis, apresentados como texto quando não correspondem ao formato estruturado. A aplicação não atualiza nem exclui revisões.

[PROPOSALS-GRANTS.sql](PROPOSALS-GRANTS.sql) concede a ecommerce_app SELECT e INSERT nas colunas de quote_revisions, USAGE em quote_revisions_id_seq e UPDATE apenas de quotes.status. Sequência public.quote_revisions_id_seq confirmada por inspeção. Permissões aplicadas transacionalmente pelo pgAdmin em 15/12/2026 e validadas por publicação/consulta usando o papel de runtime. Não concede UPDATE de revisões, DELETE, alteração de perfis ou DDL.

## API e validação

| Método e rota | Resultado |
| --- | --- |
| GET /api/quotes/{id}/proposals | Histórico do próprio cliente |
| GET /api/admin/quotes/{id}/proposals | Histórico administrativo |
| POST /api/admin/quotes/{id}/proposals | Publicação de uma revisão |

Todas as rotas exigem sessão. Administração exige ADMIN ativo em cada requisição. POST exige origem permitida e X-CSRF-Token. Identidade do operador deriva da sessão. Cliente não publica, não consulta proposta alheia e recebe 404 para orçamento de outro proprietário.

GET aceita somente page inteiro positivo. Tamanho 10, ordem por revisão decrescente, leitura de 11 registros para hasNext; offset em long. Resposta: quoteId, quoteStatus, latestRevision, items, page, pageSize, hasNext e condições de novas publicações. Consulta de situação/versões usa snapshot REPEATABLE READ.

Corpo estrito de até 32 KiB, com quatro campos:

```json
{
  "expectedRevision": 0,
  "specifications": "Moldura preta para imagem de 30 × 40 cm, com vidro e fundo.",
  "components": [
    { "description": "Moldura", "amount": "35.00" },
    { "description": "Vidro", "amount": "9.60" },
    { "description": "Fundo", "amount": "3.60" },
    { "description": "Montagem", "amount": "25.00" }
  ],
  "productionDays": 5
}
```

expectedRevision é a última versão consultada, zero antes da primeira publicação; inteiro de 0 a 2147483646. Especificações: 1–4000 unidades UTF-16 após strip, com quebras de linha permitidas e CRLF normalizado para LF. Componentes: 1–20; descrição de 1–120 unidades UTF-16; valor em string decimal de 0 a 9999999999.99, com ponto e até duas casas. Não aceita sinal negativo, notação científica, espaços ou arredondamento. Texto rejeita controles e substitutos isolados, exceto LF nas especificações.

O servidor utiliza BigDecimal, normaliza cada valor para duas casas e soma os componentes. Total deve ser positivo e não exceder 9999999999.99. productionDays é inteiro de 1 a 365 dias úteis. Campos adicionais, inclusive productionPrice, createdBy, depositPercentage e validUntil, são rejeitados. JSON repetido, tipos incorretos e conteúdo adicional recebem 400.

## Publicação, concorrência e recuperação

A publicação bloqueia quotes com SELECT FOR UPDATE, verifica a versão alvo expectedRevision + 1 e compara o conteúdo normalizado. Mesmo operador, especificações, componentes, total e prazo para a mesma versão retornam a revisão existente com 200 e replayed true. Não renovam validade ou alteram situação novamente.

Versão ocupada por outro conteúdo/operador ou expectativa desatualizada recebe 409 PROPOSAL_REVISION_CHANGED. Uma nova publicação retorna 201 e replayed false. A numeração existente funciona como confirmação persistente; não é necessário adicionar outra chave ao schema.

Publicação é permitida em RECEIVED, UNDER_REVIEW, RESPONDED ou EXPIRED. APPROVED/CANCELLED recebem 409 QUOTE_CLOSED. Replay equivalente de uma publicação anterior permanece consultável sem reabrir o orçamento.

INSERT de revisão e atualização de quotes.status para RESPONDED ocorrem em uma transação. Falha na atualização reverte a revisão. Versão anterior nunca é substituída. created_by e timestamps preservam responsável e momento da resposta.

## Validade e condições comerciais

Configuração de novas publicações:

| Variável | Padrão | Limite |
| --- | --- | --- |
| QUOTE_VALIDITY_DAYS | 7 | 1–30 dias corridos |
| QUOTE_DEPOSIT_PERCENTAGE | 50.00 | Maior que zero e até 100, duas casas |

Condições são registradas em cada revisão; mudança de configuração não altera propostas existentes nem replays. Datas são definidas pelo PostgreSQL após aquisição do bloqueio, sem timestamps enviados pelo navegador.

Vencimento utiliza o relógio do banco. Worker periódico verifica propostas vencidas ao iniciar e a cada 30 segundos; leitura de propostas também verifica vencimentos. Atualiza para EXPIRED somente orçamento RESPONDED cuja revisão mais recente esteja vencida. Cada passagem trata até 100 candidatos, bloqueados com SKIP LOCKED, e revalida a última revisão após o bloqueio para preservar uma renovação concorrente. APPROVED/CANCELLED não expiram por esse processo.

Cada revisão retorna expired e validUntil. A interface distingue proposta vigente, validade encerrada e versão anterior. Prazo de produção começa após aprovação de especificações e sinal; dias úteis são segunda a sexta, sem calendário de feriados nesta etapa.

## Interface

Histórico integrado aos detalhes #quote/{id} e #admin/quote/{id}. Administração informa custos e prazo; o total de prévia é somado em centavos BigInt e revalidado no servidor. Cliente visualiza composição, preço, validade e condições, sem controles administrativos.

Envio bloqueia clique repetido. Conteúdo e versão da confirmação são mantidos em sessionStorage por operador/orçamento; falha de rede/servidor conserva a confirmação entre recargas. Recuperar publicação reenvia exatamente a mesma versão/conteúdo e o servidor retorna replay quando já houver gravação.

Conflito de versão limpa a confirmação, consulta o histórico atualizado e exige nova elaboração. Erros definitivos de validação permitem corrigir o formulário. Falha de armazenamento impede publicação sem proteção; revogação de perfil remove os controles após revalidação.

## Erros principais

- 400 INVALID_PROPOSAL: campos, valores ou componentes inválidos.
- 400 INVALID_PROPOSAL_QUERY: parâmetros fora do contrato.
- 401 UNAUTHORIZED; 403 ADMIN_REQUIRED/FORBIDDEN.
- 404 QUOTE_NOT_FOUND: orçamento inexistente ou de outro cliente.
- 409 PROPOSAL_REVISION_CHANGED: versão ocupada ou expectativa divergente.
- 409 QUOTE_CLOSED: publicação em solicitação encerrada.
- 413 PAYLOAD_TOO_LARGE; 415 UNSUPPORTED_MEDIA_TYPE.
- 500 genérico para falhas de infraestrutura, sem detalhes SQL.

## Validação

Execução em 15/12/2026:

- Build Java e TypeScript/Vite aprovados.
- Suíte Java geral: 348 testes aprovados, um teste de catálogo abortado por ausência de credenciais; testes opt-in de escrita de estoque/orçamento não ativados nessa execução.
- Seis testes JDBC de propostas aprovados em PostgreSQL 18 descartável: publicação concorrente única, disputa entre operadores, replay após nova versão/configuração, rollback por falha na atualização, vencimento/renovação, preservação de revisão anterior, SKIP LOCKED, isolamento por proprietário, paginação, compatibilidade com custos legados e restrição de atualização das revisões.
- Após reforço da comparação por componentes normalizados, 21 testes diretamente afetados de HTTP/JDBC aprovados.
- Suíte frontend: 56 testes aprovados com um worker Chrome headless; seis casos novos de propostas, incluindo publicação, perda de resposta, recarga, conflito, versões/vencimento e impedimento em orçamento encerrado. Layout de 360 pixels sem transbordamento.
- Banco casa_das_molduras: permissões aplicadas e backend reiniciado. Uma proposta sintética publicada no orçamento nº 1, revisão 1, com preço de produção de R$ 340,00, dez dias úteis, sinal de 50% e validade até 22/12/2026 às 08:51:52 (America/Sao_Paulo). Orçamento atualizado para RESPONDED atomicamente. Replay retornou 200 sem outra revisão; conteúdo divergente recebeu 409; publicação por CUSTOMER recebeu 403. Interface administrativa e consulta pelo cliente validadas em 360 pixels. Conferência SQL confirmou uma revisão, 80 unidades físicas e zero reservas. Sessões de verificação encerradas e Chrome headless fechado.

Teste JDBC opt-in: PROPOSAL_TEST_ALLOW_WRITES=isolated, classe ProposalRepositoryIntegrationTest. Utiliza exclusivamente 127.0.0.1:55442/postgres, proprietário proposal_test_owner e papel limitado ecommerce_app. Cluster novo e descartável deve receber quotes-fixture.sql, QUOTES-SETUP.sql, proposals-fixture.sql e PROPOSALS-GRANTS.sql, nessa ordem. Fixtures em backend/src/test/resources são exclusivas de testes; não se aplicam ao banco da loja.
