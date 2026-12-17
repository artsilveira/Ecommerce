# Administração do catálogo

Revisão: 16/12/2026. API, interface e testes concluídos. Ativação local: executar [CATALOG-ADMIN-GRANTS.sql](CATALOG-ADMIN-GRANTS.sql) no pgAdmin como proprietário e reiniciar Application.

## Escopo

Cadastro e edição de categorias, produtos, variações e imagens pelo ADMIN (PRD RF11). Não há exclusão de categoria, produto ou variação: a desativação tira o item da loja e preserva pedidos, estoque e histórico (RN04). Ajustes de estoque continuam em [INVENTORY.md](INVENTORY.md).

## Persistência e permissões

Usa as tabelas existentes categories, products, product_variants, product_images e stock_movements, conforme inspeção de 16/12/2026, sem DDL. Slug de categoria, slug de produto e SKU são únicos; product_images tem UNIQUE(product_id, display_order).

[CATALOG-ADMIN-GRANTS.sql](CATALOG-ADMIN-GRANTS.sql) concede a ecommerce_app, em uma transação:

- INSERT e UPDATE de name, slug e is_active em categories;
- INSERT e UPDATE dos dados comerciais de products;
- INSERT de product_variants sem estoque e UPDATE de medidas, acabamento, preço e is_active; SKU e quantidades não são alterados por esta rota;
- INSERT, UPDATE de display_order e DELETE em product_images;
- USAGE nas quatro sequências.

Não há DELETE em categories, products ou product_variants.

## API

Todas as rotas exigem ADMIN ativo. Alterações exigem origem permitida, cookie de sessão e X-CSRF-Token. Corpo JSON UTF-8 estrito, até 32 KiB, sem campos extras ou repetidos; números como número JSON e situações como booleano.

| Método e rota | Resultado |
| --- | --- |
| GET /api/admin/catalog/categories | Todas as categorias, com quantidade de produtos |
| POST /api/admin/catalog/categories | Cria categoria: name, slug, active |
| PUT /api/admin/catalog/categories/{id} | Altera nome, slug e situação |
| GET /api/admin/catalog/products?page&q&categoryId&status | Página de 20 produtos, incluindo inativos; q busca nome ou SKU; status ACTIVE ou INACTIVE |
| POST /api/admin/catalog/products | Cria produto fora do catálogo: categoryId, name, slug, description, material, featured |
| GET /api/admin/catalog/products/{id} | Produto com todas as variações, quantidades e imagens |
| PUT /api/admin/catalog/products/{id} | Altera os mesmos campos e active |
| POST /api/admin/catalog/products/{id}/variants | Cria variação com Idempotency-Key: sku, initialStock, widthCm, heightCm, measurementReference, finish, price, active |
| PUT /api/admin/catalog/variants/{id} | Altera medidas, referência, acabamento, preço e situação |
| POST /api/admin/catalog/products/{id}/images | Acrescenta imagem ao fim: imageUrl, altText |
| POST /api/admin/catalog/images/{id}/move-up e move-down | Troca a posição com a imagem vizinha |
| DELETE /api/admin/catalog/images/{id} | Remove a imagem |
| POST /api/admin/uploads/products | Recebe a foto em image/jpeg (até 900 KB, lados entre 200 e 2400 pixels), regrava como JPEG sem metadados e devolve 201 com imageUrl em /uploads/products/ |
| GET /uploads/products/{nome}.jpg | Entrega a foto gravada, com cache longo |

## Regras

- Produto nasce inativo e só vai à venda com ao menos uma variação ativa; a última variação ativa de um produto à venda não pode ser desativada.
- Slug: letras minúsculas, números e hífens, até 120 (categoria) ou 180 (produto). SKU: letras maiúsculas, números e hífens, até 80, sem alteração posterior.
- Medidas e preço positivos com até duas casas decimais. Nome até 100 ou 160 caracteres, descrição até 5000 com quebras de linha, material e acabamento até 120.
- Estoque inicial de 0 a 1000000. Quando positivo, gera movimento INITIAL_STOCK com a chave da operação; repetição com a mesma chave e os mesmos dados retorna a variação existente sem novo lançamento.
- Imagem: endereço https:// ou caminho do próprio site iniciado por /, até 2000 caracteres, e texto alternativo até 250. Até 12 imagens por produto; a primeira aparece no catálogo. No painel, a foto pode vir do computador ou do celular: o navegador corrige a rotação, reduz o lado maior para 1600 pixels e converte para JPEG de até 900 KB antes de enviar. Uma vez por dia o backend apaga as fotos enviadas há mais de um dia que nenhum produto usa, como as de imagens removidas.
- Preço novo vale para novas compras; pedidos guardam os valores da compra e o checkout revalida o preço (RN07, RN08).
- Categoria inativa retira da loja todos os seus produtos.

Alterações de um produto bloqueiam a linha do produto; a criação de variação também bloqueia a chave da operação. Conflitos de slug ou SKU retornam 409.

## Interface

Minha conta → Administrar catálogo, ou Pedidos da loja → Catálogo de produtos (#admin/catalog): lista com filtros, categorias com edição e criação, Cadastrar produto (#admin/catalog/new) e edição (#admin/catalog/product/{id}) com dados do produto, variações, nova variação, link para o ajuste de estoque e imagens com ordem e remoção confirmada. O endereço é sugerido a partir do nome, sem acentos.

## Erros principais

- 400 INVALID_CATEGORY, INVALID_PRODUCT, INVALID_VARIANT, INVALID_IMAGE, INVALID_CATALOG_QUERY, INVALID_IDEMPOTENCY_KEY.
- 404 CATEGORY_NOT_FOUND, PRODUCT_NOT_FOUND, VARIANT_NOT_FOUND, IMAGE_NOT_FOUND.
- 409 CATEGORY_SLUG_IN_USE, PRODUCT_SLUG_IN_USE, SKU_IN_USE, PRODUCT_WITHOUT_ACTIVE_VARIANT, LAST_ACTIVE_VARIANT, IMAGE_LIMIT, VARIANT_IDEMPOTENCY_CONFLICT.

## Validação

Execução em 16/12/2026 com JDK 21:

- Suíte Java: 433 testes, nenhuma falha, um teste de catálogo abortado por ausência de credenciais.
- Seis testes JDBC em PostgreSQL 16 descartável, banco criado pelos scripts de db/: categorias, rascunho e ativação, variação com estoque inicial e repetição, filtros, imagens, criação concorrente com a mesma chave e bloqueio de DELETE e de alteração de SKU para ecommerce_app.
- Suíte frontend: 75 testes Playwright, seis novos de catálogo. Lista e edição em 360 pixels sem rolagem horizontal.

Teste JDBC opt-in: bancos descartáveis criados a partir dos scripts numerados, conforme [db/README.md](../db/README.md).
