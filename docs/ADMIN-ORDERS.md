# Administração de pedidos

Revisão: 15/12/2026. Implementação: API e interface concluídas. Configuração da instância existente concluída em 15/12/2026: leitura do histórico concedida ao papel de runtime e conta ADMIN dedicada provisionada.

## Escopo

Painel exclusivo para ADMIN, com consulta dos pedidos da loja, filtros por situação/modalidade, paginação, detalhes do cliente e recebimento, snapshots dos itens, histórico e avanço operacional. Não inclui gestão de catálogo, ajustes de estoque, promoção de usuários e solicitações de atendimento. O cadastro de produtos e preços está em [CATALOG-ADMIN.md](CATALOG-ADMIN.md). O cancelamento de pedido pago com reembolso está em [SUPPORT-REQUESTS.md](SUPPORT-REQUESTS.md).

A aplicação utiliza orders, order_items, order_history, users e payment_attempts já existentes. Não cria tabelas, índices ou migrações na inicialização.

## Perfis e acesso

ADMIN é um perfil da aplicação em users.role; ecommerce_app é o papel técnico de conexão PostgreSQL. A autenticação é a mesma utilizada pelo cliente. O cadastro público continua criando exclusivamente CUSTOMER e não aceita atribuição de role.

SessionGuard.requireAdmin consulta a sessão e os dados atuais do usuário em cada requisição. Exige conta ativa e role ADMIN no servidor. Alterar estado do frontend, navegar diretamente para a rota ou manter cookie de uma conta cujo perfil foi revogado não concede acesso administrativo.

A interface apresenta Administração e Administrar pedidos apenas para ADMIN. A restrição de acesso continua sendo aplicada pelo backend, inclusive em consultas GET. Cliente autenticado recebe 403 ADMIN_REQUIRED; sessão ausente/inválida recebe 401. Operações POST exigem também origem permitida e X-CSRF-Token válido.

## Configuração operacional

O arquivo [ADMIN-ORDERS-GRANTS.sql](ADMIN-ORDERS-GRANTS.sql) contém a permissão adicional necessária:

```sql
GRANT SELECT ON TABLE public.order_history TO ecommerce_app;
```

Complementa os privilégios de checkout/pagamento já definidos. Não concede alteração de perfis, exclusão do histórico ou criação de objetos. Aplicada pelo pgAdmin em 15/12/2026, no banco casa_das_molduras com conexão de proprietário.

A conta administrativa deve ser dedicada e independente da conta CUSTOMER de demonstração. Identidade provisionada: admin@casadasmolduras.example. Provisionamento do perfil ocorre por conexão administrativa, fora da API pública e do processo de runtime. Senha aleatória e hash Argon2id não integram arquivos versionados. Nenhuma credencial administrativa fixa é distribuída no código ou na documentação. As credenciais da instância local estão em .env.admin.local, excluído do versionamento.

Após configuração, iniciar Application no IntelliJ com as variáveis de banco já existentes, executar o frontend e autenticar com a conta administrativa. Rotas de interface: #admin/orders e #admin/order/{id}.

## Contrato HTTP

| Método e rota | Resultado |
| --- | --- |
| GET /api/admin/orders | Página de pedidos de todos os clientes |
| GET /api/admin/orders/{id} | Detalhes, cliente, histórico e transições disponíveis |
| POST /api/admin/orders/{id}/transitions | Atualiza etapa e registra auditoria atomicamente |
| GET /api/admin/orders/{id}/transitions/by-key/{uuid} | Recupera atualização do operador autenticado |

Respostas JSON UTF-8 com Cache-Control: no-store. Listagem aceita apenas page, status e fulfillmentMethod. Página inteira positiva, padrão 1; tamanho fixo 20; status entre os nove estados de pedido; fulfillmentMethod PICKUP ou DELIVERY. Parâmetros desconhecidos, repetidos, vazios ou inválidos são rejeitados com 400. Detalhes e transições não aceitam parâmetros de consulta.

A listagem retorna items, page, pageSize e hasNext. Ordenação por ID decrescente; busca de até 21 registros para identificar a próxima página; offset calculado em long para evitar overflow. Filtros são vinculados por PreparedStatement antes da paginação. Não há contagem total nesta versão.

Cada resumo inclui id, status, fulfillmentMethod, recipientName, customerName, customerEmail, total e createdAt. Detalhes retornam order com snapshots e valores; customer com id, name e email; history com ID, responsável, nome atual do responsável, estados anterior/novo, motivo e data; allowedTransitions com os destinos operacionais válidos.

Consulta de detalhes usa snapshot REPEATABLE READ para manter pedido e histórico consistentes na mesma resposta. Histórico é ordenado por ID crescente. Eventos automáticos com responsável nulo são apresentados como Sistema. Hashes de senha, tokens e chaves de sessão não integram as respostas.

## Regras de avanço

| Estado atual | Retirada | Entrega |
| --- | --- | --- |
| CONFIRMED | PREPARING | PREPARING |
| PREPARING | READY_FOR_PICKUP | READY_FOR_DELIVERY |
| READY_FOR_PICKUP | COMPLETED | Não permitido |
| READY_FOR_DELIVERY | Não permitido | OUT_FOR_DELIVERY |
| OUT_FOR_DELIVERY | Não permitido | COMPLETED |
| PENDING_PAYMENT | Não permitido | Não permitido |
| COMPLETED, CANCELLED, EXPIRED | Não permitido | Não permitido |

Não são permitidos saltos, regressões ou conversão entre retirada e entrega. Todo avanço exige uma tentativa APPROVED cujo valor corresponda ao total do pedido, inclusive quando o estado tiver sido alterado diretamente fora da aplicação.

Essas transições não criam reserva, não baixam estoque novamente e não produzem movimentos de estoque. A venda já foi registrada pelo pagamento. Operações de cancelamento e expiração mantêm os contratos próprios de checkout.

## Atualização e auditoria

POST exige um único cabeçalho Idempotency-Key com UUID canônico e corpo JSON estrito de até 8 KiB:

```json
{
  "expectedStatus": "CONFIRMED",
  "newStatus": "PREPARING",
  "reason": "Preparação iniciada pela equipe da loja."
}
```

Os três campos são obrigatórios e strings. Estados devem ser válidos e diferentes. Motivo de 1 a 500 unidades UTF-16 após strip, sem controles ou substitutos Unicode isolados. Campos adicionais, inclusive performedBy, userId e role, são rejeitados. O responsável vem da sessão, sem atribuição pelo cliente.

Uma transação adquire advisory lock da chave, verifica replay, bloqueia o pedido com SELECT FOR UPDATE, compara expectedStatus, valida a transição e o pagamento, atualiza o status e insere order_history. Falha na auditoria reverte a alteração do pedido. A chave UUID é armazenada como operation_key, respeitando sua unicidade global na tabela.

Repetição equivalente pelo mesmo operador, pedido, estados e motivo normalizado retorna 200 com replayed=true e o detalhe atual, sem novo evento. Nova gravação retorna 201 com replayed=false. Reutilização com outro conteúdo, pedido ou operador retorna 409 TRANSITION_IDEMPOTENCY_CONFLICT.

Alteração concorrente identificada pelo expectedStatus retorna 409 ORDER_STATUS_CHANGED. O servidor não avança automaticamente a etapa seguinte. Recuperação por chave exige correspondência do operador e do pedido e aguarda a transação correspondente antes de consultar seu resultado. Replays usam bloqueio compartilhado do pedido para consultar estado e histórico consistentes.

## Interface

Filtros são aplicados por Filtrar pedidos e reiniciam a página. O detalhe mostra nome/email do cliente, destinatário, modalidade/endereço, itens, valores e histórico. Próxima etapa contém apenas os destinos retornados pelo servidor. Motivo é obrigatório antes de Registrar etapa.

Durante envio, os controles da operação são bloqueados. A chave UUID é mantida em sessionStorage por operador/pedido até uma resposta conclusiva; senhas e dados do cliente não são armazenados nessa chave. Resposta perdida pode ser recuperada pelo endpoint by-key sem repetir o evento.

Conflito de status atualiza a visualização e limpa o motivo para exigir nova decisão do operador. Respostas 401/403 provocam revalidação da sessão; revogação do perfil remove os dados e controles administrativos. Estados sem avanço exibem informação operacional, sem oferecer transições inválidas.

## Erros principais

- 400 INVALID_ADMIN_QUERY: filtros inválidos, desconhecidos ou repetidos.
- 400 INVALID_ORDER_ID: identificador inválido.
- 400 INVALID_ORDER_TRANSITION: corpo ou estados/motivo inválidos.
- 400 INVALID_IDEMPOTENCY_KEY: UUID ausente, repetido ou inválido.
- 401 UNAUTHORIZED: sessão ausente/inválida ou conta inativa.
- 403 ADMIN_REQUIRED: perfil diferente de ADMIN.
- 403 FORBIDDEN: origem ou CSRF inválido.
- 404 ORDER_NOT_FOUND: pedido inexistente.
- 404 TRANSITION_NOT_FOUND: chave sem atualização correspondente ao operador/pedido.
- 409 ORDER_STATUS_CHANGED: estado alterado por outra operação.
- 409 INVALID_ORDER_TRANSITION: avanço incompatível com estado/modalidade.
- 409 ORDER_PAYMENT_REQUIRED: pagamento aprovado ausente ou de valor divergente.
- 409 TRANSITION_IDEMPOTENCY_CONFLICT: chave reutilizada com conteúdo diferente.
- 413 PAYLOAD_TOO_LARGE e 415 UNSUPPORTED_MEDIA_TYPE: corpo fora do contrato.
- 500 INTERNAL_SERVER_ERROR: falha de infraestrutura, sem detalhes SQL na resposta.

## Evidências de validação

Execuções de 14/12/2026:

- Suíte Java: 273 testes aprovados; um teste de integração de catálogo abortado por ausência de credenciais no processo de testes. Cobertura de autorização, revalidação de perfil, filtros combinados/repetidos, CSRF, validação do corpo e matriz de estados/modalidades.
- Suíte frontend: 36 testes aprovados com um worker; oito casos de administração, incluindo bloqueio de clientes, filtros/paginação, retirada, entrega, conflito, resposta perdida e revogação de perfil. Build TypeScript/Vite aprovado; layout de 390 pixels sem transbordamento horizontal.
- PostgreSQL temporário isolado, com papel limitado: fluxos de preparação, retirada, entrega e conclusão, pagamento obrigatório, replay concorrente, um único vencedor por etapa, rollback quando o histórico falha, filtros/paginação e reconciliação do estoque sem nova baixa por avanço operacional. Instância temporária encerrada após validação.
- Banco casa_das_molduras, 15/12/2026: permissão SELECT em order_history aplicada e conta ADMIN dedicada provisionada com senha aleatória e hash Argon2id. Login administrativo, listagem, detalhe e dois eventos do histórico do pedido existente validados. Conta CUSTOMER recebeu 403 no endpoint administrativo. Interface integrada validada em Chrome headless, incluindo histórico, ausência de avanço para pedido cancelado e viewport de 390 pixels. Sessões de verificação encerradas. Nenhum pedido ou saldo de estoque foi alterado por essa verificação.
