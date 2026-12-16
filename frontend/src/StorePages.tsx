import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { useStoreInfo } from './store'
import type { StoreInfo } from './store'

const fallbackName = 'Casa das Molduras'
const fallbackTagline = 'Seus momentos, nossa arte.'

function external(url: string) {
  return { href: url, target: '_blank', rel: 'noopener noreferrer' }
}

function Contacts({ store }: { store: StoreInfo }) {
  return (
    <dl className="account-data mt-6">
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
          {data?.address && <p>{data.address}</p>}
          {data?.hours && <p className="mt-2">{data.hours}</p>}
          <p className="mt-4">
            Projeto de demonstração de ecommerce.
            <br />
            Catálogo ilustrativo, sem cobranças reais.
          </p>
        </div>
      </div>
    </footer>
  )
}
