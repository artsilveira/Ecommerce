# Página institucional, contatos e FAQ

Revisão: 17/12/2026. API, interface e testes concluídos. Não há alteração no banco de dados.

## Escopo

Conteúdo institucional, contatos configuráveis e perguntas frequentes (PRD RF15). A loja ganha as páginas #about e #faq, e o rodapé passa a usar os mesmos dados. Os textos de demonstração vêm de DADOS-LOJA-DEMONSTRACAO.txt.

## Configuração

Os dados ficam em backend/src/main/resources/store.properties, lido em UTF-8 ao iniciar a Application. Alterações exigem reiniciar a Application.

| Chave | Uso |
| --- | --- |
| store.name | Nome da loja, obrigatório |
| store.demo | true (padrão) mostra os avisos de demonstração; false é a loja real |
| store.legal_name | Razão social ou nome completo de quem vende |
| store.document | CNPJ (numérico ou alfanumérico) ou CPF de quem vende, com ou sem pontuação |
| store.tagline, store.description | Frase de apresentação e descrição da página Sobre |
| store.address, store.hours | Endereço e horário de atendimento |
| store.phone | Telefone exibido |
| store.phone_url | Link de ligação no formato tel:+5511999999999 |
| store.email | Email de atendimento, exibido com link mailto |
| store.whatsapp_url | Link https://wa.me/... |
| store.instagram_url | Link https://www.instagram.com/... |
| store.map_url | Link https:// do mapa |
| faq.N.question, faq.N.answer | Perguntas frequentes, numeradas a partir de 1, até 30; a leitura para no primeiro número ausente |

Cada chave pode ser substituída por variável de ambiente com o nome em maiúsculas e ponto trocado por sublinhado, por exemplo STORE_WHATSAPP_URL ou FAQ_1_ANSWER. Valor vazio deixa o campo sem conteúdo.

Contato sem link configurado não vira link: telefone sem store.phone_url aparece só como texto, e WhatsApp, Instagram e mapa só aparecem quando têm endereço. Os links de demonstração ficam vazios para não apontar para contas reais.

A Application não inicia se a configuração for inválida: nome ausente, email ou telefone em formato inválido, link fora do domínio esperado, pergunta sem resposta ou CPF/CNPJ com dígitos errados. Com store.demo=false, razão social, documento, endereço e email são obrigatórios, e endereço, email, telefone, horário e links só vêm das variáveis de ambiente: os valores de demonstração do arquivo são ignorados. Com store.demo=true, a Application só inicia com APP_HOST e APP_ORIGIN locais, para a loja não ir ao ar com dados de demonstração.

## API

| Método e rota | Resultado |
| --- | --- |
| GET /api/store | name, legalName, document (formatado), demo, tagline, description, email, address, phone, phoneUrl, whatsappUrl, instagramUrl, mapUrl, hours e faq (question, answer) |

Rota pública, sem sessão. Campos não configurados são omitidos. Outros métodos retornam 405.

## Interface

- #about: descrição, endereço, horário e contatos, com atalhos para a coleção e para o orçamento personalizado.
- #faq: perguntas em lista expansível.
- #trocas: desistência em 7 dias (CDC art. 49), cancelamento antes da entrega, defeitos (90 dias, art. 26), encomendas e outras trocas.
- #privacidade: dados usados, finalidades, compartilhamento (Mercado Pago, email, hospedagem), cookie de sessão, prazos de guarda e direitos da LGPD.
- Rodapé: nome e frase da loja, links para Sobre, Perguntas frequentes, Atendimento, Trocas e devoluções e Política de privacidade, vendedor com CPF ou CNPJ, email e redes configuradas. O aviso de demonstração do rodapé e do topo só aparece com demo=true.
- Checkout e cadastro apontam para as políticas.

Se a API falhar, as páginas mostram aviso com nova tentativa e o rodapé usa o nome e a frase padrão.

## Testes

- StoreSettingsTest: leitura do arquivo, substituição por ambiente e validações.
- StoreHandlerTest: resposta da rota e método não permitido.
- frontend/tests/store.spec.ts: páginas, contatos sem link, FAQ, rodapé, loja real e de demonstração, políticas e falha de carregamento.
