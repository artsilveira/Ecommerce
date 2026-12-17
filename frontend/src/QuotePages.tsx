import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { EmailNotice } from './EmailConfirmation'
import ProposalSection from './ProposalSection'
import { dimension } from './api'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import { clearPendingQuote, pieceNames, quoteStatus, readPendingQuote, savePendingQuote } from './quotes'
import type { PendingQuote, Quote, QuoteCreation, QuotePage, QuoteRequest } from './quotes'

function QuoteSpecs({ quote, admin = false }: { quote: Quote; admin?: boolean }) {
  return (
    <section className="admin-card mt-6" aria-label="Especificações da solicitação">
      <p className="order-state">{quoteStatus[quote.status] ?? quote.status}</p>
      <dl className="account-data mt-6">
        {admin && (
          <>
            <div>
              <dt>Cliente</dt>
              <dd>{quote.customer.name}</dd>
            </div>
            <div>
              <dt>Email</dt>
              <dd className="break-words">{quote.customer.email}</dd>
            </div>
          </>
        )}
        <div>
          <dt>Peça</dt>
          <dd>{pieceNames[quote.productType] ?? quote.productType}</dd>
        </div>
        <div>
          <dt>Medidas</dt>
          <dd>
            {dimension(quote.widthCm)} × {dimension(quote.heightCm)} cm
          </dd>
        </div>
        <div>
          <dt>Referência</dt>
          <dd>
            {quote.measurementReference === 'INTERNAL'
              ? 'Área interna da imagem ou espelho'
              : 'Dimensão externa da peça completa'}
          </dd>
        </div>
        <div>
          <dt>Acabamento desejado</dt>
          <dd className="break-words">{quote.desiredFinish}</dd>
        </div>
        <div>
          <dt>Impressão</dt>
          <dd>{quote.requiresPrinting ? 'Solicitada' : 'Não solicitada'}</dd>
        </div>
        <div>
          <dt>Enviado em</dt>
          <dd>{orderDate(quote.createdAt)}</dd>
        </div>
      </dl>
      <p className="mt-6 font-semibold">Observações</p>
      <p className="mt-3 break-words text-sm leading-relaxed">{quote.notes || 'Sem observações.'}</p>
      {quote.requiresManualReview && (
        <p className="notice mt-6">
          Medidas fora do intervalo padrão de 10 a 100 cm. A viabilidade será avaliada pela equipe.
        </p>
      )}
      {quote.cancellationReason && <p className="notice mt-5">Motivo do cancelamento: {quote.cancellationReason}</p>}
      <p className="mt-6 text-sm text-stone-600">
        Esta solicitação não é um pedido e não reserva estoque. Valores e prazos dependem da análise das especificações.
      </p>
    </section>
  )
}

function RequestForm({ auth }: { auth: Auth }) {
  const userId = auth.session!.user.id
  const [type, setType] = useState('FRAME')
  const [width, setWidth] = useState('')
  const [height, setHeight] = useState('')
  const [reference, setReference] = useState('INTERNAL')
  const [finish, setFinish] = useState('')
  const [printing, setPrinting] = useState(false)
  const [notes, setNotes] = useState('')
  const [pending, setPending] = useState<PendingQuote | null>(null)
  const [storageError, setStorageError] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const submitting = useRef(false)
  useEffect(() => {
    try {
      setPending(readPendingQuote(userId))
    } catch (error) {
      setStorageError(error instanceof Error ? error.message : 'Armazenamento indisponível.')
    }
  }, [userId])
  const manual = [Number(width), Number(height)].some((value) => value > 0 && (value < 10 || value > 100))
  async function submit(event?: FormEvent) {
    event?.preventDefault()
    if (!auth.session || submitting.current || storageError) return
    const decimal = /^(0|[1-9][0-9]{0,5})(\.[0-9]{1,2})?$/
    if (
      !pending &&
      (!decimal.test(width) ||
        !decimal.test(height) ||
        Number(width) <= 0 ||
        Number(height) <= 0 ||
        !finish.trim() ||
        !notes.trim())
    ) {
      setError('Confira as medidas, o acabamento e as observações.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      const request: QuoteRequest = {
        productType: type,
        widthCm: Number(width),
        heightCm: Number(height),
        measurementReference: reference,
        desiredFinish: finish.trim(),
        requiresPrinting: type === 'MIRROR' ? false : printing,
        notes: notes.trim(),
      }
      const operation = pending ?? savePendingQuote(userId, request)
      setPending(operation)
      let quote: Quote
      if (pending) {
        try {
          quote = await orderRequest<Quote>(`/api/quotes/by-key/${operation.key}`)
        } catch (error) {
          if (!(error instanceof OrderError) || error.code !== 'QUOTE_NOT_FOUND') throw error
          quote = (
            await orderRequest<QuoteCreation>(
              '/api/quotes',
              postOptions(auth.session.csrfToken, operation.request, operation.key),
            )
          ).quote
        }
      } else {
        try {
          quote = (
            await orderRequest<QuoteCreation>(
              '/api/quotes',
              postOptions(auth.session.csrfToken, operation.request, operation.key),
            )
          ).quote
        } catch (error) {
          if (!(error instanceof OrderError) || !['NETWORK_ERROR', 'QUOTE_IDEMPOTENCY_CONFLICT'].includes(error.code))
            throw error
          quote = await orderRequest<Quote>(`/api/quotes/by-key/${operation.key}`)
        }
      }
      clearPendingQuote(userId)
      setPending(null)
      window.location.hash = `#quote/${quote.id}`
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível enviar a solicitação.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (error.code === 'INVALID_QUOTE_REQUEST') {
          try {
            clearPendingQuote(userId)
            setPending(null)
          } catch {
            setStorageError('Não foi possível liberar a confirmação local. Verifique o armazenamento do navegador.')
          }
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <section className="admin-card mt-8">
      <p className="text-sm leading-relaxed text-stone-600">
        Descreva a peça desejada. Medidas em centímetros; informe se correspondem à área interna ou à dimensão externa.
        Envie apenas as especificações, sem arquivos de arte.
      </p>
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      {storageError && (
        <p role="alert" className="form-error mt-5">
          {storageError}
        </p>
      )}
      {pending ? (
        <div className="notice mt-6">
          <h2 className="display-title text-2xl">Envio pendente de confirmação</h2>
          <p className="mt-4 text-sm">
            {pieceNames[pending.request.productType]} · {dimension(pending.request.widthCm)} ×{' '}
            {dimension(pending.request.heightCm)} cm · {pending.request.desiredFinish}
          </p>
          <p className="mt-3 text-sm">
            Recupere o resultado antes de iniciar outra solicitação. A mesma confirmação será reutilizada.
          </p>
          <button className="button mt-5" disabled={busy || Boolean(storageError)} onClick={() => void submit()}>
            {busy ? 'Verificando…' : 'Recuperar ou confirmar envio'}
          </button>
        </div>
      ) : (
        <form className="mt-7" onSubmit={(event) => void submit(event)}>
          <fieldset disabled={busy || Boolean(storageError)} className="grid gap-5 border-0 p-0 sm:grid-cols-2">
            <label className="filter-label">
              Tipo de peça
              <select
                className="field"
                value={type}
                onChange={(event) => {
                  setType(event.target.value)
                  if (event.target.value === 'MIRROR') setPrinting(false)
                }}
              >
                {Object.entries(pieceNames).map(([value, name]) => (
                  <option key={value} value={value}>
                    {name}
                  </option>
                ))}
              </select>
            </label>
            <label className="filter-label">
              Referência da medida
              <select className="field" value={reference} onChange={(event) => setReference(event.target.value)}>
                <option value="INTERNAL">Interna — imagem ou espelho</option>
                <option value="EXTERNAL">Externa — peça completa</option>
              </select>
            </label>
            <label className="filter-label">
              Largura (cm)
              <input
                className="field"
                type="number"
                required
                min="0.01"
                max="999999.99"
                step="0.01"
                value={width}
                onChange={(event) => setWidth(event.target.value)}
              />
            </label>
            <label className="filter-label">
              Altura (cm)
              <input
                className="field"
                type="number"
                required
                min="0.01"
                max="999999.99"
                step="0.01"
                value={height}
                onChange={(event) => setHeight(event.target.value)}
              />
            </label>
            <label className="filter-label sm:col-span-2">
              Acabamento desejado
              <input
                className="field"
                required
                maxLength={120}
                placeholder="Ex.: madeira natural, preto fosco ou dourado"
                value={finish}
                onChange={(event) => setFinish(event.target.value)}
              />
            </label>
            <label className="inventory-checkbox sm:col-span-2">
              <input
                type="checkbox"
                disabled={type === 'MIRROR'}
                checked={printing}
                onChange={(event) => setPrinting(event.target.checked)}
              />
              Incluir impressão da arte{type === 'MIRROR' && ' (indisponível para espelhos)'}
            </label>
            <label className="filter-label sm:col-span-2">
              Observações da peça
              <input
                className="field"
                required
                maxLength={2000}
                placeholder="Informe uso, orientação e se levará a arte física à loja"
                value={notes}
                onChange={(event) => setNotes(event.target.value)}
              />
            </label>
            {manual && (
              <p className="notice sm:col-span-2" role="status">
                As medidas informadas exigem análise de viabilidade, pois estão fora do intervalo padrão de 10 a 100 cm.
              </p>
            )}
            <p className="text-sm leading-relaxed text-stone-600 sm:col-span-2">
              O envio não gera cobrança nem reserva estoque. A equipe analisará medidas, acabamento e serviços antes de
              elaborar a proposta.
            </p>
            <button className="button sm:col-span-2" type="submit">
              {busy ? 'Enviando…' : 'Solicitar orçamento'}
            </button>
          </fieldset>
        </form>
      )}
    </section>
  )
}

function QuoteList({ auth, admin }: { auth: Auth; admin: boolean }) {
  const [status, setStatus] = useState('')
  const [applied, setApplied] = useState('')
  const [page, setPage] = useState(1)
  const params = new URLSearchParams({ page: String(page) })
  if (applied) params.set('status', applied)
  const resource = useOrderData<QuotePage>(`/api/${admin ? 'admin/' : ''}quotes?${params}`, auth.session!.user.id)
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  return (
    <>
      <form
        className="filter-panel mt-8 flex flex-wrap items-end gap-5"
        onSubmit={(event) => {
          event.preventDefault()
          setApplied(status)
          setPage(1)
        }}
      >
        <label className="filter-label">
          Situação do orçamento
          <select className="field" value={status} onChange={(event) => setStatus(event.target.value)}>
            <option value="">Todas as situações</option>
            {Object.entries(quoteStatus).map(([value, name]) => (
              <option key={value} value={value}>
                {name}
              </option>
            ))}
          </select>
        </label>
        <button className="button" type="submit">
          Filtrar orçamentos
        </button>
      </form>
      {resource.loading ? (
        <p role="status" className="mt-8">
          Consultando solicitações…
        </p>
      ) : resource.error ? (
        <div className="notice mt-8">
          <p role="alert">{resource.error.message}</p>
          <button className="button mt-5" onClick={resource.refresh}>
            Tentar novamente
          </button>
        </div>
      ) : (
        resource.data && (
          <>
            {resource.data.items.length ? (
              <ul className="admin-order-list mt-6">
                {resource.data.items.map((quote) => (
                  <li key={quote.id}>
                    <a href={`#${admin ? 'admin/' : ''}quote/${quote.id}`}>
                      <p className="eyebrow">{quoteStatus[quote.status] ?? quote.status}</p>
                      <h2 className="display-title mt-3 text-2xl">Orçamento #{quote.id}</h2>
                      <p className="mt-3 text-sm">
                        {pieceNames[quote.productType]} · {dimension(quote.widthCm)} × {dimension(quote.heightCm)} cm ·{' '}
                        {quote.desiredFinish}
                      </p>
                      {admin && (
                        <p className="mt-3 break-words text-sm text-stone-600">
                          {quote.customer.name} · {quote.customer.email}
                        </p>
                      )}
                      {quote.requiresManualReview && <p className="inventory-low mt-3">Medidas fora do padrão</p>}
                      <p className="mt-3 text-xs text-stone-600">
                        {orderDate(quote.createdAt)} · Consultar solicitação →
                      </p>
                    </a>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice mt-8">Nenhuma solicitação encontrada.</p>
            )}
            <nav aria-label="Paginação de orçamentos" className="mt-8 flex items-center justify-center gap-6">
              <button className="text-link py-3" disabled={page === 1} onClick={() => setPage((value) => value - 1)}>
                ← Anterior
              </button>
              <span>Página {resource.data.page}</span>
              <button
                className="text-link py-3"
                disabled={!resource.data.hasNext}
                onClick={() => setPage((value) => value + 1)}
              >
                Próxima →
              </button>
            </nav>
          </>
        )
      )}
    </>
  )
}
function QuoteDetails({ auth, id, admin }: { auth: Auth; id: string; admin: boolean }) {
  const resource = useOrderData<Quote>(`/api/${admin ? 'admin/' : ''}quotes/${id}`, auth.session!.user.id)
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  return resource.loading ? (
    <p role="status" className="mt-8">
      Consultando orçamento…
    </p>
  ) : resource.error ? (
    <div className="notice mt-8">
      <p role="alert">{resource.error.message}</p>
      <button className="button mt-5" onClick={resource.refresh}>
        Tentar novamente
      </button>
    </div>
  ) : resource.data ? (
    <>
      <QuoteSpecs quote={resource.data} admin={admin} />
      <ProposalSection
        auth={auth}
        id={id}
        admin={admin}
        onRefreshQuote={() => {
          void orderRequest<Quote>(`/api/${admin ? 'admin/' : ''}quotes/${id}`)
            .then(resource.replace)
            .catch(() => {})
        }}
      />
      <button className="text-link mt-6 py-3" onClick={resource.refresh}>
        Atualizar solicitação
      </button>
    </>
  ) : null
}
export default function Quotes({
  auth,
  id,
  admin = false,
  create = false,
}: {
  auth: Auth
  id?: string
  admin?: boolean
  create?: boolean
}) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id, admin, create])
  return (
    <main className="shell py-10 md:py-16">
      <a className="text-link" href={admin ? '#admin/orders' : '#quotes'}>
        {admin ? '← Administração de pedidos' : '← Meus orçamentos'}
      </a>
      <p className="eyebrow mt-8">{admin ? 'Administração · Personalização' : 'Uma peça para a sua história'}</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {create
          ? 'Solicitar peça personalizada'
          : id
            ? `Orçamento #${id}`
            : admin
              ? 'Orçamentos da loja'
              : 'Meus orçamentos'}
      </h1>
      {auth.status === 'checking' ? (
        <p className="notice mt-8" role="status">
          Verificando sua sessão…
        </p>
      ) : auth.status === 'error' ? (
        <div className="notice mt-8">
          <p role="alert">Não foi possível consultar sua sessão.</p>
          <button className="button mt-5" onClick={() => void auth.refresh()}>
            Tentar novamente
          </button>
        </div>
      ) : auth.status !== 'authenticated' ? (
        <div className="notice mt-8">
          <p>Entre na sua conta para enviar e acompanhar solicitações de orçamento.</p>
          <a className="button mt-5" href="#login">
            Entrar na conta
          </a>
        </div>
      ) : admin && auth.session.user.role !== 'ADMIN' ? (
        <p className="notice mt-8" role="alert">
          Acesso restrito à administração.
        </p>
      ) : (
        <>
          {!admin && !create && (
            <a className="button mt-6" href="#personalize">
              Solicitar novo orçamento
            </a>
          )}
          {create && auth.session.user.emailVerified === false ? (
            <EmailNotice auth={auth} action="pedir um orçamento" />
          ) : create ? (
            <RequestForm key={auth.session.user.id} auth={auth} />
          ) : id ? (
            <QuoteDetails key={`${auth.session.user.id}-${id}-${admin}`} auth={auth} id={id} admin={admin} />
          ) : (
            <QuoteList key={`${auth.session.user.id}-${admin}`} auth={auth} admin={admin} />
          )}
        </>
      )}
    </main>
  )
}
