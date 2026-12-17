import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { sellerLine, useStoreInfo } from './store'
import type { StoreInfo } from './store'

const fallbackName = 'Casa das Molduras'
const fallbackTagline = 'Seus momentos, nossa arte.'

function external(url: string) {
  return { href: url, target: '_blank', rel: 'noopener noreferrer' }
}

function Contacts({ store }: { store: StoreInfo }) {
  return (
    <dl className="account-data mt-6">
      {sellerLine(store) && (
        <div>
          <dt>Vendedor</dt>
          <dd>{sellerLine(store)}</dd>
        </div>
      )}
      {store.address && (
        <div>
          <dt>Endereço</dt>
          <dd>
            {store.address}
            {store.mapUrl && (
              <>
                <br />
                <a className="inline-link" {...external(store.mapUrl)}>
                  Ver no mapa ↗
                </a>
              </>
            )}
          </dd>
        </div>
      )}
      {store.hours && (
        <div>
          <dt>Horário de atendimento</dt>
          <dd>{store.hours}</dd>
        </div>
      )}
      {store.phone && (
        <div>
          <dt>Telefone</dt>
          <dd>
            {store.phoneUrl ? (
              <a className="inline-link" href={store.phoneUrl}>
                {store.phone}
              </a>
            ) : (
              store.phone
            )}
          </dd>
        </div>
      )}
      {store.whatsappUrl && (
        <div>
          <dt>WhatsApp</dt>
          <dd>
            <a className="inline-link" {...external(store.whatsappUrl)}>
              Conversar pelo WhatsApp ↗
            </a>
          </dd>
        </div>
      )}
      {store.email && (
        <div>
          <dt>Email</dt>
          <dd>
            <a className="inline-link" href={`mailto:${store.email}`}>
              {store.email}
            </a>
          </dd>
        </div>
      )}
      {store.instagramUrl && (
        <div>
          <dt>Instagram</dt>
          <dd>
            <a className="inline-link" {...external(store.instagramUrl)}>
              Ver o perfil da loja ↗
            </a>
          </dd>
        </div>
      )}
    </dl>
  )
}

function StorePage({
  title,
  eyebrow,
  children,
}: {
  title: string
  eyebrow: string
  children: (store: StoreInfo) => ReactNode
}) {
  const [revision, setRevision] = useState(0)
  const { data, loading, error } = useStoreInfo(revision)
  const heading = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    window.scrollTo(0, 0)
    heading.current?.focus()
  }, [title])
  return (
    <main className="shell py-10 md:py-16">
      <p className="eyebrow">{eyebrow}</p>
      <h1 ref={heading} tabIndex={-1} className="display-title mt-3 text-4xl md:text-5xl">
        {title}
      </h1>
      {loading && !data && (
        <p role="status" className="py-10">
          Carregando…
        </p>
      )}
      {error && (
        <div role="alert" className="notice mt-8">
          <p>
            Não foi possível carregar as informações da loja. Confira se o backend está em execução e tente novamente.
          </p>
          <button className="button mt-4" onClick={() => setRevision((value) => value + 1)}>
            Tentar novamente
          </button>
        </div>
      )}
      {data && children(data)}
    </main>
  )
}

export function About() {
  return (
    <StorePage title="Sobre a loja" eyebrow="Casa das Molduras">
      {(store) => (
        <div className="mt-8 grid items-start gap-10 md:grid-cols-2 md:gap-16">
          <div>
            <p className="display-title text-2xl">{store.tagline ?? fallbackTagline}</p>
            {store.description && <p className="mt-5 leading-relaxed text-stone-700">{store.description}</p>}
            <div className="mt-8 flex flex-wrap gap-4">
              <a className="button" href="#catalog">
                Ver a coleção
              </a>
              <a className="inline-link self-center text-sm" href="#personalize">
                Pedir um orçamento personalizado
              </a>
            </div>
            <p className="mt-8 text-sm text-stone-600">
              Ficou com alguma dúvida? Veja as{' '}
              <a className="inline-link" href="#faq">
                perguntas frequentes
              </a>
              .
            </p>
          </div>
          <section className="account-panel" aria-labelledby="contact-title">
            <h2 id="contact-title" className="display-title text-2xl">
              Contato e atendimento
            </h2>
            <Contacts store={store} />
          </section>
        </div>
      )}
    </StorePage>
  )
}

export function Faq() {
  return (
    <StorePage title="Perguntas frequentes" eyebrow="Atendimento">
      {(store) => (
        <>
          {store.faq.length === 0 ? (
            <p className="notice mt-8">Nenhuma pergunta cadastrada no momento.</p>
          ) : (
            <div className="faq-list mt-8">
              {store.faq.map((item) => (
                <details key={item.question}>
                  <summary>{item.question}</summary>
                  <p>{item.answer}</p>
                </details>
              ))}
            </div>
          )}
          <p className="mt-8 text-sm text-stone-600">
            Não encontrou o que procurava? Fale com a loja pela página{' '}
            <a className="inline-link" href="#about">
              Sobre a loja
            </a>
            {store.email && (
              <>
                {' '}
                ou pelo email{' '}
                <a className="inline-link" href={`mailto:${store.email}`}>
                  {store.email}
                </a>
              </>
            )}
            .
          </p>
        </>
      )}
    </StorePage>
  )
}

export function StoreFooter() {
  const { data } = useStoreInfo()
  return (
    <footer className="site-footer">
      <div className="shell grid gap-8 py-12 md:grid-cols-3">
        <div>
          <p className="display-title text-3xl">{data?.name ?? fallbackName}</p>
          <p className="mt-3 text-sm text-stone-300">{data?.tagline ?? fallbackTagline}</p>
        </div>
        <nav aria-label="Institucional" className="flex flex-col gap-3 text-sm">
          <a className="text-link" href="#about">
            Sobre a loja
          </a>
          <a className="text-link" href="#faq">
            Perguntas frequentes
          </a>
          <a className="text-link" href="#support">
            Atendimento
          </a>
          <a className="text-link" href="#trocas">
            Trocas e devoluções
          </a>
          <a className="text-link" href="#privacidade">
            Política de privacidade
          </a>
          {data?.email && (
            <a className="text-link break-all" href={`mailto:${data.email}`}>
              {data.email}
            </a>
          )}
          {data?.whatsappUrl && (
            <a className="text-link" {...external(data.whatsappUrl)}>
              WhatsApp ↗
            </a>
          )}
          {data?.instagramUrl && (
            <a className="text-link" {...external(data.instagramUrl)}>
              Instagram ↗
            </a>
          )}
        </nav>
        <div className="text-xs leading-relaxed text-stone-400">
          {data && sellerLine(data) && <p>{sellerLine(data)}</p>}
          {data?.address && <p className={data && sellerLine(data) ? 'mt-2' : undefined}>{data.address}</p>}
          {data?.hours && <p className="mt-2">{data.hours}</p>}
          {data?.demo && (
            <p className="mt-4">
              Projeto de demonstração de ecommerce.
              <br />
              Catálogo ilustrativo, sem cobranças reais.
            </p>
          )}
        </div>
      </div>
    </footer>
  )
}

const updatedAt = '17 de dezembro de 2026'

function Seller({ store }: { store: StoreInfo }) {
  return <>{sellerLine(store) ?? store.name}</>
}

function Contact({ store }: { store: StoreInfo }) {
  return store.email ? (
    <a className="inline-link" href={`mailto:${store.email}`}>
      {store.email}
    </a>
  ) : (
    <a className="inline-link" href="#about">
      os contatos da página Sobre a loja
    </a>
  )
}

function Policy({ children }: { children: ReactNode }) {
  return <div className="policy mt-8 max-w-3xl leading-relaxed text-stone-700">{children}</div>
}

export function Returns() {
  return (
    <StorePage title="Trocas e devoluções" eyebrow="Atendimento">
      {(store) => (
        <Policy>
          <p>
            Esta política vale para as compras feitas no site da {store.name}. Vendedor: <Seller store={store} />.
          </p>
          <h2>Desistência da compra</h2>
          <p>
            Você pode desistir de uma compra feita pelo site em até 7 dias corridos depois de receber ou retirar o
            pedido, sem precisar dizer o motivo, como garante o artigo 49 do Código de Defesa do Consumidor.
          </p>
          <p>
            Para desistir, abra uma solicitação de cancelamento na página de{' '}
            <a className="inline-link" href="#support">
              Atendimento
            </a>{' '}
            ou escreva para <Contact store={store} />. Combinamos com você a devolução da peça na loja ou a coleta no
            endereço de entrega, sem custo. A peça deve voltar sem sinais de uso e, de preferência, na embalagem
            original.
          </p>
          <p>
            Devolvemos o valor total pago, incluindo a taxa de entrega, pelo mesmo meio de pagamento. Pagamentos feitos
            pelo Mercado Pago são estornados por ele; no cartão de crédito, o prazo para o valor aparecer na fatura
            depende do banco emissor.
          </p>
          <h2>Cancelamento antes da entrega</h2>
          <p>
            Um pedido que ainda aguarda pagamento deixa de valer quando a reserva dos itens vence. Se o pedido já foi
            pago e ainda não saiu para entrega ou retirada, peça o cancelamento pelo Atendimento e o estorno é feito
            automaticamente.
          </p>
          <h2>Peça com defeito ou danificada</h2>
          <p>
            Confira a peça ao receber. Se ela chegar quebrada, riscada ou com defeito, abra uma solicitação de avaria no
            Atendimento com fotos. Por ser um produto durável, você tem até 90 dias para reclamar de defeitos aparentes,
            contados da entrega. A loja tem até 30 dias para resolver; se não resolver, você escolhe entre a troca por
            outra peça igual, a devolução do valor pago ou um abatimento proporcional no preço.
          </p>
          <h2>Encomendas personalizadas</h2>
          <p>
            Uma encomenda pode ser cancelada pelo próprio site enquanto o sinal não foi pago, sem custo. Depois do
            pagamento do sinal, fale com a loja pelo Atendimento. As garantias desta página contra defeitos também valem
            para as encomendas.
          </p>
          <h2>Outras trocas</h2>
          <p>
            Fora desses casos, trocas por gosto ou medida dependem de disponibilidade e podem ser combinadas pelo
            Atendimento.
          </p>
          <p className="text-sm text-stone-500">Atualizada em {updatedAt}.</p>
        </Policy>
      )}
    </StorePage>
  )
}

export function Privacy() {
  return (
    <StorePage title="Política de privacidade" eyebrow="Seus dados">
      {(store) => (
        <Policy>
          <p>
            Esta política explica quais dados pessoais a {store.name} usa, para quê e como você pode exercer os seus
            direitos previstos na Lei Geral de Proteção de Dados (Lei 13.709/2018). Responsável pelos dados:{' '}
            <Seller store={store} />. Contato para assuntos de privacidade: <Contact store={store} />.
          </p>
          <h2>Dados que usamos</h2>
          <ul>
            <li>Conta: nome, email e senha. A senha é guardada de forma cifrada e ninguém da loja consegue lê-la.</li>
            <li>
              Pedidos: nome de quem recebe, forma de recebimento, endereço de entrega, peças compradas, valores e
              histórico do pedido.
            </li>
            <li>Orçamentos e encomendas: medidas, acabamentos e descrições que você informar.</li>
            <li>Atendimento: as solicitações e mensagens que você enviar para a loja.</li>
            <li>
              Pagamentos: o pagamento é feito no ambiente do Mercado Pago. A loja não recebe nem guarda os dados do seu
              cartão; recebe apenas o número da transação, a situação, o valor e a forma de pagamento.
            </li>
            <li>
              Segurança: o endereço IP é usado por pouco tempo, só na memória do servidor, para limitar tentativas de
              login e cadastro.
            </li>
          </ul>
          <h2>Para que usamos</h2>
          <p>
            Para criar e manter sua conta, preparar, entregar e acompanhar pedidos e encomendas, processar pagamentos e
            estornos, responder ao atendimento, enviar emails sobre a sua conta (como a confirmação do email e a
            recuperação de senha), proteger o site contra fraudes e cumprir obrigações legais e fiscais. Não usamos seus
            dados para publicidade e não os vendemos.
          </p>
          <h2>Com quem compartilhamos</h2>
          <ul>
            <li>Mercado Pago, para receber pagamentos e fazer estornos.</li>
            <li>O provedor de email da loja, para enviar as mensagens da sua conta.</li>
            <li>A empresa que hospeda o servidor do site.</li>
            <li>Autoridades públicas, quando a lei exigir.</li>
          </ul>
          <h2>Cookies</h2>
          <p>
            O site usa apenas um cookie essencial, que mantém você conectado à sua conta. Ele expira quando você sai, ao
            fim de 8 horas ou depois de um período sem uso. Não usamos cookies de publicidade nem de estatísticas.
          </p>
          <h2>Por quanto tempo guardamos</h2>
          <p>
            Sessões e links de recuperação de senha vencidos são apagados automaticamente em até 30 dias. Os dados da
            conta ficam guardados enquanto ela existir. Pedidos, pagamentos e documentos fiscais são guardados pelo
            prazo exigido pela legislação, em geral 5 anos.
          </p>
          <h2>Seus direitos</h2>
          <p>
            Você pode pedir a confirmação de que usamos seus dados, uma cópia deles, a correção de dados errados, a
            exclusão ou anonimização do que não for obrigatório guardar, a portabilidade e informações sobre com quem os
            compartilhamos. Escreva para <Contact store={store} />; respondemos em até 15 dias. Você também pode
            reclamar à Autoridade Nacional de Proteção de Dados (ANPD).
          </p>
          <h2>Segurança</h2>
          <p>
            O site usa conexão cifrada (HTTPS), guarda senhas de forma cifrada e encerra sessões paradas por muito
            tempo. Se acontecer um incidente que possa trazer risco a você, avisaremos você e a ANPD.
          </p>
          <p className="text-sm text-stone-500">Atualizada em {updatedAt}.</p>
        </Policy>
      )}
    </StorePage>
  )
}
