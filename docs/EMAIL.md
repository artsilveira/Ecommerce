# Envio de email

Revisão: 16/12/2026. Usado pela recuperação de senha. Dois modos, escolhidos por MAIL_TRANSPORT na configuração Application do IntelliJ, sem alteração no banco.

## Modos

| MAIL_TRANSPORT | Comportamento |
| --- | --- |
| outbox (padrão) | Cada mensagem é gravada como arquivo .eml na pasta MAIL_OUTBOX_DIR (padrão outbox, relativa ao diretório de execução, no .gitignore). Nada sai do computador. |
| smtp | Envio real por servidor SMTP autenticado com TLS. |

## Variáveis

| Variável | Modo | Padrão | Uso |
| --- | --- | --- | --- |
| MAIL_TRANSPORT | ambos | outbox | outbox ou smtp |
| MAIL_FROM | ambos | Casa das Molduras &lt;nao-responda@casadasmolduras.example&gt; no modo outbox; obrigatório no modo smtp | Remetente, no formato Nome &lt;endereco&gt; |
| MAIL_OUTBOX_DIR | outbox | outbox | Pasta dos arquivos .eml |
| SMTP_HOST | smtp | obrigatório | Servidor, por exemplo smtp.gmail.com |
| SMTP_PORT | smtp | 587 | Porta |
| SMTP_SECURITY | smtp | starttls; ssl quando a porta é 465 | starttls ou ssl |
| SMTP_USERNAME | smtp | obrigatório | Conta usada na autenticação |
| SMTP_PASSWORD | smtp | obrigatório | Senha de app; nunca vai para o repositório |
| STORE_NOTIFICATION_EMAIL | ambos | o endereço de MAIL_FROM | Quem recebe os avisos da loja (só o endereço, sem nome) |

Com MAIL_TRANSPORT=smtp, a Application não inicia se faltar SMTP_HOST, SMTP_USERNAME, SMTP_PASSWORD ou MAIL_FROM, se a porta ou o modo de segurança forem inválidos ou, no Gmail, se o endereço de MAIL_FROM for diferente de SMTP_USERNAME. A mensagem de erro indica a variável.

## Avisos para a loja

A cada 30 segundos o backend procura pedidos pagos, sinal ou saldo de encomendas pagos, pedidos de orçamento e solicitações de atendimento novos e manda um email para STORE_NOTIFICATION_EMAIL, um por acontecimento, com o cliente, os detalhes e, quando SITE_URL está definido, o link para abrir no painel. A tabela store_notifications ([db/009-avisos-para-a-loja.sql](../db/009-avisos-para-a-loja.sql)) guarda o que já foi avisado, então o mesmo aviso não sai duas vezes, mesmo com o backend reiniciado. Se o envio falhar, nada é marcado como enviado e há nova tentativa em 1 minuto, depois 2, 4 e assim por diante até 6 horas. Acontecimentos com mais de dois dias não geram aviso, e avisos com mais de três dias deixam de ser tentados. O que já existia quando o script foi aplicado fica marcado como avisado.

## Segurança

- Sem envio em texto puro: na porta 587 o STARTTLS é obrigatório e a conexão é encerrada antes da autenticação se o servidor não oferecer; na 465 a conexão já começa com TLS.
- Certificado e nome do servidor verificados pela JVM, TLS 1.2 ou 1.3.
- Tempo limite de 15 segundos para conectar, ler e escrever. O envio roda fora da requisição, então uma falha não altera a resposta da API.
- Senha, token e corpo da mensagem nunca são registrados em log; uma falha registra apenas o tipo da exceção.
- A senha fica somente nas variáveis de ambiente da configuração Application, como DB_PASSWORD.

## Gmail com senha de app

1. Na conta Google que vai enviar os emails, abrir myaccount.google.com, Segurança, e ativar a Verificação em duas etapas.
2. Abrir myaccount.google.com/apppasswords, dar o nome Casa das Molduras e criar. O Google mostra uma senha de 16 letras uma única vez.
3. No IntelliJ, Run, Edit Configurations, Application, Environment variables, acrescentar:
   - MAIL_TRANSPORT=smtp
   - SMTP_HOST=smtp.gmail.com
   - SMTP_USERNAME=endereço completo da conta Gmail
   - SMTP_PASSWORD=senha de app (os espaços são ignorados)
   - MAIL_FROM=Casa das Molduras &lt;mesmo endereço da conta Gmail&gt;
4. Salvar e reiniciar Application.

Limite do Gmail: cerca de 500 mensagens por dia. Para revogar o acesso, apagar a senha de app em myaccount.google.com/apppasswords; para voltar ao modo simulado, remover MAIL_TRANSPORT ou defini-lo como outbox.

## Implementação

Interface Mailer com OutboxMailer e SmtpMailer (Jakarta Mail, implementação Eclipse Angus 2.0.5). Mensagem em texto simples UTF-8 com assunto codificado. Configuração em MailSettings.

## Validação

- JUnit: MailSettingsTest (padrões, Gmail, porta 465, variáveis obrigatórias, valores inválidos, remetente diferente da conta, senha fora do texto da configuração), SmtpMailerTest (STARTTLS obrigatório, verificação de certificado, tempos limite, acentos no assunto e no corpo, servidor sem STARTTLS nunca recebe credenciais, servidor mudo encerra pelo tempo limite) e OutboxMailerTest.
