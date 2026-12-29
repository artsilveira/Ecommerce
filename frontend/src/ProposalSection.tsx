import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { currency } from './api'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import { clearProposal, proposalTotal, readProposal, saveProposal } from './proposals'
import type { ProposalPage, ProposalRequest, Publication } from './proposals'
import { ApprovalForm, QuoteCustomOrderLink } from './CustomOrderPages'

function PublishForm({
  auth,
  id,
  data,
  onPublished,
  onConflict,
}: {
  auth: Auth
  id: string
  data: ProposalPage
  onPublished: (value: Publication) => void
  onConflict: (message: string) => void
}) {
  const session = auth.session!
  const [specifications, setSpecifications] = useState('')
  const [days, setDays] = useState('5')
  const [components, setComponents] = useState([{ description: '', amount: '' }])
  const [pending, setPending] = useState<ProposalRequest | null>(null)
  const [storageError, setStorageError] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [open, setOpen] = useState(data.quoteStatus !== 'RESPONDED')
  const submitting = useRef(false)
  useEffect(() => {
    try {
      setPending(readProposal(session.user.id, id))
    } catch (error) {
      setStorageError(error instanceof Error ? error.message : 'Armazenamento indisponível.')
    }
  }, [session.user.id, id])
  async function publish(event?: FormEvent) {
    event?.preventDefault()
    if (submitting.current || storageError) return
    if (
      !pending &&
      (!specifications.trim() ||
        !/^[1-9][0-9]*$/.test(days) ||
        Number(days) > 365 ||
        components.some((row) => !row.description.trim()) ||
        !proposalTotal(components))
    ) {
      setError('Confira a descrição, o prazo e os valores. Digite os valores como 180 ou 180,00.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      const request: ProposalRequest = pending ?? {
        expectedRevision: data.latestRevision,
        specifications: specifications.trim(),
        productionDays: Number(days),
        components: components.map((row) => ({
          description: row.description.trim(),
          amount: row.amount.trim().replace(',', '.'),
        })),
      }
      if (!pending) saveProposal(session.user.id, id, request)
      setPending(request)
      const publication = await orderRequest<Publication>(
        `/api/admin/quotes/${id}/proposals`,
        postOptions(session.csrfToken, request),
      )
      clearProposal(session.user.id, id)
      setPending(null)
      onPublished(publication)
    } catch (error) {
      const delegated =
        error instanceof OrderError && ['PROPOSAL_REVISION_CHANGED', 'QUOTE_CLOSED'].includes(error.code)
      if (!delegated) setError(error instanceof Error ? error.message : 'Não foi possível publicar a proposta.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (['INVALID_PROPOSAL', 'PROPOSAL_REVISION_CHANGED', 'QUOTE_CLOSED'].includes(error.code)) {
          try {
            clearProposal(session.user.id, id)
            setPending(null)
          } catch {
            setStorageError('Não foi possível liberar a confirmação local. Verifique o armazenamento do navegador.')
          }
          if (error.code !== 'INVALID_PROPOSAL') onConflict(error.message)
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  const total = proposalTotal(components)
  if (!open && !pending && !storageError)
    return (
      <div className="mt-6">
        <button type="button" className="button" onClick={() => setOpen(true)}>
          Mudar a proposta
        </button>
      </div>
    )
  return (
    <section className="admin-card mt-6" aria-labelledby="publish-proposal">
      <h3 id="publish-proposal" className="display-title text-2xl">
        Publicar proposta
      </h3>
      <p className="mt-4 text-sm leading-relaxed text-stone-600">
        {data.latestRevision > 0 ? `Esta será a proposta nº ${data.latestRevision + 1}. ` : ''}O cliente tem{' '}
        {data.validityDays} dias para aceitar. Ele paga {data.depositPercentage}% de sinal para começar a produção.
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
          <p className="font-semibold">Publicação pendente de confirmação</p>
          <p className="mt-3 text-sm">
            Versão {pending.expectedRevision + 1} · {currency(Number(proposalTotal(pending.components) ?? '0'))} ·{' '}
            {pending.productionDays} dias úteis
          </p>
          <p className="mt-3 text-sm">
            A confirmação original será reutilizada. Não será criada outra versão caso esta resposta já esteja
            registrada.
          </p>
          <button className="button mt-5" disabled={busy || Boolean(storageError)} onClick={() => void publish()}>
            {busy ? 'Verificando…' : 'Recuperar publicação'}
          </button>
        </div>
      ) : (
        <form className="mt-6" onSubmit={(event) => void publish(event)}>
          <fieldset disabled={busy || Boolean(storageError)} className="grid gap-5 border-0 p-0">
            <label className="filter-label">
              O que será feito (o cliente vê este texto)
              <textarea
                className="field min-h-32"
                required
                maxLength={4000}
                value={specifications}
                onChange={(event) => setSpecifications(event.target.value)}
              />
            </label>
            <label className="filter-label">
              Prazo de produção (dias úteis)
              <input
                className="field"
                type="number"
                required
                min="1"
                max="365"
                step="1"
                value={days}
                onChange={(event) => setDays(event.target.value)}
              />
            </label>
            <p className="text-sm text-stone-600">
              Conta a partir do pagamento do sinal, de segunda a sexta. Feriados não são descontados.
            </p>
            <div className="grid gap-4">
              {components.map((row, index) => (
                <div className="proposal-component" key={index}>
                  <label className="filter-label">
                    Item {index + 1} (ex.: moldura, vidro, impressão)
                    <input
                      className="field"
                      required
                      maxLength={120}
                      value={row.description}
                      onChange={(event) =>
                        setComponents((value) =>
                          value.map((item, position) =>
                            position === index ? { ...item, description: event.target.value } : item,
                          ),
                        )
                      }
                    />
                  </label>
                  <label className="filter-label">
                    Valor do item {index + 1} (R$)
                    <input
                      className="field"
                      inputMode="decimal"
                      pattern="\s*(0|[1-9][0-9]{0,9})([.,][0-9]{1,2})?\s*"
                      title="Digite o valor como 180 ou 180,00"
                      required
                      placeholder="0,00"
                      value={row.amount}
                      onChange={(event) =>
                        setComponents((value) =>
                          value.map((item, position) =>
                            position === index ? { ...item, amount: event.target.value } : item,
                          ),
                        )
                      }
                    />
                  </label>
                  <button
                    type="button"
                    className="text-link py-3"
                    aria-label={`Remover item ${index + 1}`}
                    disabled={components.length === 1}
                    onClick={() => setComponents((value) => value.filter((_, position) => position !== index))}
                  >
                    Remover
                  </button>
                </div>
              ))}
            </div>
            <p className="text-sm text-stone-600">O preço final é a soma dos itens.</p>
            <button
              type="button"
              className="text-link justify-self-start py-3"
              disabled={components.length >= 20}
              onClick={() => setComponents((value) => [...value, { description: '', amount: '' }])}
            >
              Adicionar outro item
            </button>
            <p className="text-lg font-semibold" role="status">
              Preço da encomenda: {total ? currency(Number(total)) : 'preencha os valores'}
            </p>
            <p className="text-sm text-stone-600">
              A taxa de entrega, se houver, é combinada quando o cliente aceitar a proposta.
            </p>
            <button className="button" type="submit">
              {busy ? 'Publicando…' : 'Publicar proposta'}
            </button>
          </fieldset>
        </form>
      )}
    </section>
  )
}

export default function ProposalSection({
  auth,
  id,
  admin,
  onRefreshQuote,
}: {
  auth: Auth
  id: string
  admin: boolean
  onRefreshQuote: () => void
}) {
  const [page, setPage] = useState(1)
  const [notice, setNotice] = useState('')
  const [conflict, setConflict] = useState('')
  const resource = useOrderData<ProposalPage>(
    `/api/${admin ? 'admin/' : ''}quotes/${id}/proposals?page=${page}`,
    auth.session!.user.id,
  )
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  function refresh() {
    resource.refresh()
  }
  return (
    <section className="mt-8" aria-labelledby="proposal-history">
      <h2 id="proposal-history" className="display-title text-3xl">
        Propostas comerciais
      </h2>
      {notice && (
        <p role="status" className="form-success mt-5">
          {notice}
        </p>
      )}
      {conflict && (
        <p role="alert" className="form-error mt-5">
          {conflict}
        </p>
      )}
      {resource.loading ? (
        <p role="status" className="mt-6">
          Consultando propostas…
        </p>
      ) : resource.error ? (
        <div className="notice mt-6">
          <p role="alert">{resource.error.message}</p>
          <button className="button mt-5" onClick={refresh}>
            Tentar novamente
          </button>
        </div>
      ) : (
        resource.data && (
          <>
            {resource.data.items.length ? (
              <ol className="grid gap-6 mt-6">
                {resource.data.items.map((proposal) => (
                  <li key={proposal.id} className="admin-card">
                    <div className="flex flex-wrap items-start justify-between gap-4">
                      <h3 className="display-title text-2xl">Proposta · Versão {proposal.revisionNumber}</h3>
                      <p className="order-state">
                        {proposal.revisionNumber !== resource.data!.latestRevision
                          ? 'Versão anterior'
                          : proposal.expired
                            ? 'Validade encerrada'
                            : 'Proposta atual'}
                      </p>
                    </div>
                    <p className="mt-5 whitespace-pre-wrap break-words text-sm leading-relaxed">
                      {proposal.specifications}
                    </p>
                    {proposal.components.length ? (
                      <dl className="order-totals mt-6">
                        {proposal.components.map((row, index) => (
                          <div key={index}>
                            <dt className="break-words">{row.description}</dt>
                            <dd>{currency(row.amount)}</dd>
                          </div>
                        ))}
                      </dl>
                    ) : (
                      <p className="notice mt-5 whitespace-pre-wrap break-words text-sm">
                        {proposal.legacyCostBreakdown}
                      </p>
                    )}
                    <p className="mt-5 text-xl font-semibold">
                      Preço de produção: {currency(proposal.productionPrice)}
                    </p>
                    <p className="mt-4 text-sm">
                      {proposal.productionDays} dias úteis de produção após aprovação e sinal.
                    </p>
                    <p className="mt-3 text-sm">Sinal para começar: {proposal.depositPercentage}% do valor.</p>
                    <p className="mt-3 text-sm">Válida até {orderDate(proposal.validUntil)}.</p>
                    <p className="mt-3 text-xs text-stone-600">
                      Publicada em {orderDate(proposal.createdAt)}
                      {admin ? ` · ${proposal.actorName}` : ''}
                    </p>
                  </li>
                ))}
              </ol>
            ) : (
              <p className="notice mt-6">A solicitação ainda não recebeu uma proposta comercial.</p>
            )}
            <nav aria-label="Paginação das propostas" className="mt-6 flex items-center justify-center gap-6">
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
            <button
              className="text-link mt-3 py-3"
              onClick={() => {
                refresh()
                onRefreshQuote()
              }}
            >
              Atualizar propostas
            </button>
            {resource.data.quoteStatus === 'APPROVED' && (
              <QuoteCustomOrderLink auth={auth} quoteId={id} admin={admin} />
            )}
            {!admin &&
              resource.data.quoteStatus === 'RESPONDED' &&
              resource.data.items[0]?.revisionNumber === resource.data.latestRevision &&
              !resource.data.items[0].expired && (
                <ApprovalForm
                  key={`${auth.session!.user.id}-${id}-${resource.data.latestRevision}`}
                  auth={auth}
                  quoteId={id}
                  proposal={resource.data.items[0]}
                  onConflict={(message) => {
                    setConflict(message)
                    setNotice('')
                    setPage(1)
                    refresh()
                    onRefreshQuote()
                  }}
                />
              )}
            {!admin && resource.data.quoteStatus === 'EXPIRED' && (
              <p className="notice mt-6">
                A validade da proposta terminou. A loja pode publicar uma nova versão para aprovação.
              </p>
            )}
            {admin && ['RECEIVED', 'UNDER_REVIEW', 'RESPONDED', 'EXPIRED'].includes(resource.data.quoteStatus) && (
              <PublishForm
                key={`${auth.session!.user.id}-${id}-${resource.data.latestRevision}`}
                auth={auth}
                id={id}
                data={resource.data}
                onPublished={(value) => {
                  setNotice(
                    value.replayed
                      ? 'Proposta recuperada sem criar outra versão.'
                      : 'Proposta publicada e disponibilizada ao cliente.',
                  )
                  setConflict('')
                  setPage(1)
                  refresh()
                  onRefreshQuote()
                }}
                onConflict={(message) => {
                  setConflict(message)
                  setNotice('')
                  refresh()
                  onRefreshQuote()
                }}
              />
            )}
          </>
        )
      )}
    </section>
  )
}
