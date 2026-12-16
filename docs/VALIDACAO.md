# Validação dos critérios de aceite

Execução de 16/12/2026 sobre o master 89a0be0, referente à seção 12 do PRD. Instância local com PostgreSQL, backend na porta 8080 e frontend Vite na 5173.

## Suítes automatizadas

- Backend: 468 testes, 0 falhas, 1 abortado por pré-condição (ProductRepositoryIntegrationTest, que depende das credenciais da instância real). Testes JDBC executados nos bancos descartáveis postgres, catalog_test e checkout_test do cluster de testes.
- Frontend: 85 testes Playwright aprovados e tsc -b sem erros.

## Critérios

| Nº | Critério | Resultado | Evidência |
| --- | --- | --- | --- |
| 1 | Busca, filtros, paginação e estado vazio | Aprovado | Instância: categoria + texto + faixa de preço + ordenação conferidos item a item; busca sem resultado e página 99 vazias; faixa invertida recusada com 400. ProductHandlerTest |
| 2 | Carrinho preservado no login; retirada e duas zonas | Aprovado | checkout.spec.ts (volta ao checkout após login com carrinho preservado, retirada e entrega com taxa), OrderHandlerTest (zonas Central e Bairros); CT-01 com retirada e taxa zero |
| 3 | Valores adulterados rejeitados; mudança de preço exige revisão | Aprovado | Instância: total, preço unitário, taxa, quantidade 0 e 1,5, revisão adulterada e quantidade alterada após revisão recusados, sem pedido criado |
| 4 | Última unidade: no máximo uma reserva | Aprovado | CheckoutRepositoryIntegrationTest.concurrentPurchasesOfLastUnitReserveOnce; CounterSaleRepositoryIntegrationTest.concurrentSalesOfLastUnitSellOnce |
| 5 | Repetições não duplicam efeitos | Aprovado | Instância: pedido 4 repetido com a mesma chave devolveu o mesmo pedido; aprovação repetida devolveu o mesmo pagamento e segunda aprovação com outra chave foi recusada |
| 6 | Recusa mantém o prazo; pedido expirado não aceita aprovação | Aprovado | CheckoutRepositoryIntegrationTest.declinedPaymentKeepsDeadlineAndApprovalSellsOnce e expiredOrderRejectsApprovalAndReleasesReservationOnce |
| 7 | Reinicialização preserva pedidos e recupera reservas vencidas | Aprovado | CheckoutRepositoryIntegrationTest.reservationsLeftByAPreviousRunAreRecoveredByANewInstance; pedidos da instância preservados entre reinícios da Application |
| 8 | Cliente não acessa recursos de outro cliente nem rotas administrativas | Aprovado | Instância: 403 em rotas /api/admin para cliente, 401 sem sessão, 404 para pedido, pagamento e encomenda de outro cliente |
| 9 | Desativação preserva itens e valores históricos | Aprovado | CheckoutRepositoryIntegrationTest.deactivatedCatalogKeepsOrderItemsAndValues |
| 10 | Ajustes e balcão respeitam o reservado | Aprovado | CounterSaleRepositoryIntegrationTest.reservedUnitsCannotBeSoldAndFailuresWriteNothing; InventoryRepositoryIntegrationTest.adjustmentIsAtomicIdempotentAndProtectsReservations, executado em cluster próprio no incremento de estoque |
| 11 | Orçamento vencido não é aprovado; aprovação cria uma encomenda | Aprovado | CustomOrderRepositoryIntegrationTest.outdatedExpiredAndForeignProposalsAreRejected e concurrentApprovalsCreateOnlyOneOrder |
| 12 | Produção exige sinal; liberação exige saldo; encomenda não baixa estoque | Aprovado | CustomOrderRepositoryIntegrationTest.transitionsAreAuditedIdempotentAndRequirePayments e pickupJourneyChargesDepositThenBalanceAndCompletes |
| 13 | Reembolso e reposição uma vez; avaria não repõe | Aprovado | SupportRequestRepositoryIntegrationTest.adminCancelsPaidOrderWithRefundAndRestockOnce, damageRefundKeepsDamagedPieceOutOfStock e concurrentDecisionsRefundOnce |
| 14 | Transições inválidas rejeitadas e válidas rastreáveis | Aprovado | Instância: pular para concluído, trocar modalidade, voltar etapa e concluir de novo recusados; histórico do pedido 4 com 5 registros, responsável e motivo |
| 15 | Teclado e três larguras | Aprovado | Instância: 20 telas de visitante, cliente e administração em 360, 768 e 1440 px sem rolagem horizontal nem erros de console; compra até o carrinho feita só com Tab e Enter, foco visível em todos os passos |
| 16 | CT-01 e CT-02 executáveis | Aprovado | Registros abaixo |

## CT-01, compra de produto pronto

Executado em 16/12/2026 com a cliente sintética Ana Teste (usuário 5). Pedido 4: 2 Maresia a R$ 69,90, retirada, total R$ 139,80. Reserva de 2 unidades, Pix simulado aprovado (pagamento 3), estoque físico de 12 para 10 e reserva de volta a 0. Administração preparou, liberou a retirada e concluiu o pedido.

## CT-02, compra sob encomenda

Executado em 15 e 16/12/2026 com o cliente sintético Bruno Teste. Orçamento 2 de espelho dourado aprovado em R$ 206,50 com retirada, gerando a encomenda 1. Sinal de R$ 103,25 aprovado, especificações aprovadas, produção acompanhada, saldo de R$ 103,25 aprovado e retirada concluída. Nenhuma variação pronta teve estoque baixado.

## Pendências fora dos critérios

- Imagens reais dos produtos e versão responsiva do logo (PRD, seção 14).
