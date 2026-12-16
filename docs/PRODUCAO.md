# Produção

Desenho para colocar a loja no ar. Nada aqui foi publicado ainda. Enquanto o pagamento for simulado, o backend se recusa a iniciar com um endereço público (veja PAYMENT_MODE no README), então a publicação depende da integração com o Mercado Pago.

## Visão geral

```
navegador ──HTTPS──> Caddy ──> /api/*  ──> backend (127.0.0.1:8080) ──> PostgreSQL (127.0.0.1:5432)
                          └──> demais caminhos: arquivos de frontend/dist
```

- Um único domínio serve o site e a API, então não há CORS e o cookie de sessão fica no mesmo site.
- O Caddy obtém e renova o certificado HTTPS sozinho, aplica os cabeçalhos de segurança e os tempos limite.
- O backend e o banco escutam só em 127.0.0.1. Nenhum dos dois fica exposto na internet.

## Arquivos

| Arquivo | Uso |
| --- | --- |
| deploy/Caddyfile | Proxy reverso, HTTPS, cabeçalhos e entrega do frontend |
| deploy/casa-das-molduras.service | Serviço systemd do backend |
| deploy/backend.env.example | Modelo das variáveis do backend |

## Gerar os pacotes

```
cd backend && mvn clean package
cd frontend && npm ci && npm run build
```

O primeiro gera `backend/target/casa-das-molduras.jar`, com todas as dependências. O segundo gera `frontend/dist`.

## Servidor

Pensado para um servidor Linux (Ubuntu ou Debian) com JDK 25, PostgreSQL 18 e Caddy instalados pelos pacotes oficiais.

1. Criar o usuário do serviço: `sudo useradd --system --home /opt/casa-das-molduras casa`.
2. Copiar o JAR para `/opt/casa-das-molduras/` e o conteúdo de `frontend/dist` para `/srv/casa-das-molduras/`.
3. Criar o banco e aplicar, na ordem, os scripts de `db/` como dono do banco. Criar o papel `ecommerce_app` com uma senha nova, diferente da usada no PC.
4. Copiar `deploy/backend.env.example` para `/etc/casa-das-molduras/backend.env`, preencher e proteger: `sudo chown root:casa` e `sudo chmod 640`.
5. Instalar o serviço: copiar `deploy/casa-das-molduras.service` para `/etc/systemd/system/`, depois `sudo systemctl daemon-reload` e `sudo systemctl enable --now casa-das-molduras`.
6. Definir `SITE_ADDRESS` (o domínio) e `SITE_ROOT=/srv/casa-das-molduras` no ambiente do Caddy, copiar `deploy/Caddyfile` para `/etc/caddy/Caddyfile` e recarregar com `sudo systemctl reload caddy`.
7. Conferir: `curl http://127.0.0.1:8080/health` no servidor deve responder OK, e o domínio deve abrir com cadeado.

## Variáveis que mudam em produção

| Variável | Valor | Motivo |
| --- | --- | --- |
| APP_ORIGIN | https:// mais o domínio | A verificação de origem e de CSRF compara com ele |
| COOKIE_SECURE | true | O cookie de sessão só trafega por HTTPS |
| TRUST_PROXY | true | O limite de tentativas usa o IP do cliente que o Caddy repassa em X-Forwarded-For |
| APP_HOST | 127.0.0.1 | O backend só aceita conexões do próprio servidor |
| DB_URL | com `?sslmode=verify-full` se o banco estiver em outra máquina | Conexão com o banco cifrada |

Segredos (senha do banco, senha de app do Gmail, chaves do Mercado Pago) ficam só em `/etc/casa-das-molduras/backend.env`, nunca no repositório.

## Cabeçalhos de segurança

O Caddyfile aplica a todas as respostas:

- `Strict-Transport-Security`: o navegador passa a usar sempre HTTPS.
- `Content-Security-Policy`: scripts e estilos só do próprio site, imagens do site ou de endereços HTTPS e proibição de abrir a loja dentro de outro site.
- `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer` e `Permissions-Policy`.

Quando as fotos dos produtos passarem a ser servidas pelo próprio site, `img-src` pode deixar de aceitar `https:`.

## Tempos limite

- Caddy: 10 s para o cabeçalho, 30 s para o corpo, 60 s para a resposta e corpo de no máximo 1 MB.
- Backend: 30 s para receber a requisição e 60 s para responder, os mesmos valores, para o caso de alguém alcançá-lo sem passar pelo Caddy.

## Backup

O mesmo `pg_dump -Fc` usado no PC, agendado no servidor com cron uma vez por dia, mantendo os 7 últimos em outro lugar (outro disco ou armazenamento externo). Restaurar um backup num banco de teste uma vez por mês para saber que ele funciona.

## Antes de publicar

- Pagamento real com o Mercado Pago, confirmado pelo servidor.
- Revisão final da etapa 5 da auditoria.
- Domínio registrado apontando para o servidor.
