import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { currency } from './api'
import type { Auth } from './auth'
import { OrderError, orderDate, orderRequest, orderStatus, postOptions, useOrderData } from './orders'
import type { Order } from './orders'
import { customOrderStatus } from './customOrders'
import type { CustomOrderPage } from './customOrders'
import { clearStoredKey, storedKey, supportStatus, supportTypes } from './support'
import type { Refund, SupportRequest, SupportRequestPage, SupportResult, SupportType } from './support'

const targetStatus = (request: SupportRequest) =>
  request.orderId
    ? (orderStatus[request.target.status] ?? request.target.status)
    : (customOrderStatus[request.target.status] ?? request.target.status)
const targetName = (request: SupportRequest) =>
  request.orderId ? `Pedido #${request.orderId}` : `Encomenda #${request.customOrderId}`

const refundStatus = (refund: Refund) =>
  refund.status === 'APPROVED'
    ? refund.provider === 'MERCADO_PAGO'
      ? 'Concluído'
      : 'Aprovado'
    : refund.status === 'PENDING'
      ? 'Em processamento'
      : 'Recusado'

export function RefundList({ refunds }: { refunds: Refund[] }) {
  if (!refunds.length) return null
  return (
    <section className="mt-8" aria-labelledby="refunds-title">
      <h2 id="refunds-title" className="display-title text-2xl">
        Reembolsos
      </h2>
      <ul className="mt-4">
        {refunds.map((refund) => (
          <li key={refund.id} className="payment-attempt">
            <div>
              <strong className="text-sm">
                {refund.provider === 'MERCADO_PAGO' ? 'Estorno pelo Mercado Pago' : 'Reembolso simulado'} ·{' '}
                {refundStatus(refund)}
              </strong>
              <p className="mt-2 whitespace-pre-wrap break-words text-xs text-stone-600">{refund.reason}</p>
              {refund.provider === 'MERCADO_PAGO' && refund.status !== 'APPROVED' && (
                <p className="mt-2 text-xs text-stone-600">
                  {refund.status === 'PENDING'
                    ? 'O valor volta pela mesma forma de pagamento assim que o Mercado Pago concluir o estorno.'
                    : 'O estorno automático não foi aceito. A loja vai devolver o valor pelo painel do Mercado Pago.'}
                </p>
              )}
              <p className="mt-2 text-xs text-stone-600">
                {orderDate(refund.createdAt)}
                {refund.supportRequestId ? ` · Solicitação #${refund.supportRequestId}` : ''}
              </p>
            </div>
            <span className="text-sm">{currency(refund.amount)}</span>
          </li>
        ))}
      </ul>
      {refunds.some((refund) => refund.provider !== 'MERCADO_PAGO') && (
        <p className="mt-3 text-xs text-stone-600">Ambiente de demonstração: nenhum valor real foi devolvido.</p>
      )}
    </section>
  )
}

function NewRequest({ auth, preset }: { auth: Auth; preset?: string }) {
  const userId = auth.session!.user.id
  const orders = useOrderData<Order[]>('/api/orders', userId)
  const customOrders = useOrderData<CustomOrderPage>('/api/custom-orders?page=1', userId)
  const [target, setTarget] = useState(preset ?? '')
  const [type, setType] = useState<SupportType>('OTHER')
  const [description, setDescription] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  const keyName = `casa.support.request.${userId}`
  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!auth.session || submitting.current) return
    const [kind, rawId] = target.split(':')
    if (!rawId || !description.trim()) {
      setError('Escolha o pedido ou a encomenda e descreva o que aconteceu.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      const key = storedKey(keyName)
      const body = {
        orderId: kind === 'order' ? Number(rawId) : null,
        customOrderId: kind === 'custom' ? Number(rawId) : null,
        requestType: type,
        description,
      }
      let result: SupportResult | SupportRequest
      try {
        result = await orderRequest<SupportResult>(
          '/api/support-requests',
          postOptions(auth.session.csrfToken, body, key),
        )
      } catch (error) {
        if (error instanceof OrderError && ['NETWORK_ERROR', 'IDEMPOTENCY_CONFLICT'].includes(error.code))
          result = await orderRequest<SupportRequest>(`/api/support-requests/by-key/${key}`)
        else throw error
      }
      clearStoredKey(keyName)
      window.location.hash = `#support/${'request' in result ? result.request.id : result.id}`
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível abrir a solicitação.')
      if (error instanceof OrderError) {
        if (error.status === 401) void auth.refresh()
        if (
          [
            'SUPPORT_REQUEST_NOT_ALLOWED',
            'SUPPORT_REQUEST_ALREADY_OPEN',
            'ORDER_NOT_FOUND',
            'CUSTOM_ORDER_NOT_FOUND',
            'INVALID_SUPPORT_REQUEST',
          ].includes(error.code)
        )
          clearStoredKey(keyName)
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  const options = [
    ...(Array.isArray(orders.data)
      ? orders.data
          .filter((order) => !['PENDING_PAYMENT', 'CANCELLED', 'EXPIRED'].includes(order.status))
          .map((order) => ({
            value: `order:${order.id}`,
            label: `Pedido #${order.id} · ${orderStatus[order.status] ?? order.status} · ${currency(order.total)}`,
          }))
      : []),
    ...(customOrders.data
      ? customOrders.data.items
          .filter((order) => order.status !== 'CANCELLED')
          .map((order) => ({
            value: `custom:${order.id}`,
            label: `Encomenda #${order.id} · ${customOrderStatus[order.status] ?? order.status} · ${currency(order.total)}`,
          }))
      : []),
  ]
  if (preset && !options.some((option) => option.value === preset))
    options.unshift({
      value: preset,
      label: preset.startsWith('order') ? `Pedido #${preset.split(':')[1]}` : `Encomenda #${preset.split(':')[1]}`,
    })
  return (
    <section className="checkout-review mt-6" aria-labelledby="new-support">
      <h2 id="new-support" className="display-title text-2xl">
        Nova solicitação
      </h2>
      <p className="mt-4 text-sm leading-relaxed text-stone-600">
        Use para cancelamento após o pagamento, avaria, troca em até 30 dias após a conclusão ou alteração de encomenda
        em produção. A loja analisa e registra a decisão aqui.
      </p>
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      {orders.loading || customOrders.loading ? (
        <p role="status" className="mt-6">
          Consultando seus pedidos e encomendas…
        </p>
      ) : (
        <form className="mt-6" onSubmit={(event) => void submit(event)}>
          <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
            <div className="filter-label">
              <label htmlFor="support-target">Pedido ou encomenda</label>
              <select
                id="support-target"
                className="field"
                value={target}
                onChange={(event) => setTarget(event.target.value)}
              >
                <option value="">Selecione</option>
                {options.map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </select>
            </div>
            <div className="filter-label">
              <label htmlFor="support-type">Assunto</label>
              <select
                id="support-type"
                className="field"
                value={type}
                onChange={(event) => setType(event.target.value as SupportType)}
              >
                {Object.entries(supportTypes).map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </div>
            <label className="filter-label">
              Descrição
              <textarea
                className="field min-h-32"
                required
                maxLength={2000}
                value={description}
                onChange={(event) => setDescription(event.target.value)}
                placeholder="Conte o que aconteceu e como podemos ajudar."
              />
            </label>
            <button className="button justify-self-start" type="submit">
              {busy ? 'Enviando…' : 'Enviar solicitação'}
            </button>
          </fieldset>
        </form>
      )}
    </section>
  )
}

function RequestList({ auth, admin }: { auth: Auth; admin: boolean }) {
  const [page, setPage] = useState(1)
  const [status, setStatus] = useState('')
  const [applied, setApplied] = useState('')
  const params = new URLSearchParams({ page: String(page) })
  if (admin && applied) params.set('status', applied)
  const resource = useOrderData<SupportRequestPage>(
    `/api/${admin ? 'admin/' : ''}support-requests?${params}`,
    auth.session!.user.id,
  )
  return (
    <>
      {admin && (
        <form
          className="filter-panel mt-8 flex flex-wrap items-end gap-5"
          onSubmit={(event) => {
            event.preventDefault()
            setPage(1)
            setApplied(status)
          }}
        >
          <div className="filter-label">
            <label htmlFor="support-status">Situação da solicitação</label>
            <select
              id="support-status"
              className="field"
              value={status}
              onChange={(event) => setStatus(event.target.value)}
            >
              <option value="">Todas as situações</option>
              {Object.entries(supportStatus).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </div>
          <button className="button" type="submit">
            Filtrar solicitações
          </button>
        </form>
      )}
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
                {resource.data.items.map((request) => (
                  <li key={request.id}>
                    <a href={`#${admin ? 'admin/' : ''}support/${request.id}`}>
                      <p className="eyebrow">{supportStatus[request.status] ?? request.status}</p>
                      <h2 className="display-title mt-3 text-2xl">Solicitação #{request.id}</h2>
                      <p className="mt-3 text-sm">
                        {supportTypes[request.requestType]} · {targetName(request)} · {targetStatus(request)}
                      </p>
                      {request.customer && (
                        <p className="mt-3 break-words text-sm text-stone-600">
                          {request.customer.name} · {request.customer.email}
                        </p>
                      )}
                      <p className="mt-3 text-xs text-stone-600">
                        {orderDate(request.createdAt)} · Consultar solicitação →
                      </p>
                    </a>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice mt-8">
                {admin ? 'Nenhuma solicitação encontrada.' : 'Você ainda não abriu solicitações de atendimento.'}
              </p>
            )}
            <nav aria-label="Paginação de solicitações" className="mt-8 flex items-center justify-center gap-6">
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

function DecisionForm({
  auth,
  request,
  onChanged,
}: {
  auth: Auth
  request: SupportRequest
  onChanged: (request: SupportRequest, notice: string) => void
}) {
  const [decision, setDecision] = useState<'RESOLVED' | 'REJECTED'>('RESOLVED')
  const [resolution, setResolution] = useState('')
  const [refund, setRefund] = useState(false)
  const [restock, setRestock] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  const refundable = request.target.paid - request.target.refunded > 0
  const restockAllowed = Boolean(request.orderId) && request.requestType !== 'DAMAGE'
  const userId = auth.session!.user.id
  const keyName = `casa.support.decision.${userId}.${request.id}`
  async function review() {
    if (!auth.session || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      const result = await orderRequest<SupportResult>(
        `/api/admin/support-requests/${request.id}/review`,
        postOptions(auth.session.csrfToken),
      )
      onChanged(result.request, 'Análise iniciada.')
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível iniciar a análise.')
      if (error instanceof OrderError && (error.status === 401 || error.status === 403)) void auth.refresh()
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!auth.session || submitting.current) return
    if (!resolution.trim()) {
      setError('Registre a resolução da solicitação.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    const wantsRefund = decision === 'RESOLVED' && refund
    try {
      const key = storedKey(keyName)
      const body = {
        expectedStatus: request.status,
        decision,
        resolution,
        refund: wantsRefund,
        restock: wantsRefund && restockAllowed && restock,
      }
      let result: SupportResult
      try {
        result = await orderRequest<SupportResult>(
          `/api/admin/support-requests/${request.id}/decision`,
          postOptions(auth.session.csrfToken, body, key),
        )
      } catch (error) {
        if (error instanceof OrderError && ['NETWORK_ERROR', 'DECISION_IDEMPOTENCY_CONFLICT'].includes(error.code))
          result = await orderRequest<SupportResult>(`/api/admin/support-requests/${request.id}/decision/by-key/${key}`)
        else throw error
      }
      clearStoredKey(keyName)
      onChanged(result.request, 'Decisão registrada.')
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível registrar a decisão.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (
          [
            'SUPPORT_REQUEST_STATUS_CHANGED',
            'SUPPORT_REQUEST_CLOSED',
            'NOTHING_TO_REFUND',
            'RESTOCK_NOT_ALLOWED',
          ].includes(error.code)
        ) {
          clearStoredKey(keyName)
          orderRequest<SupportRequest>(`/api/admin/support-requests/${request.id}`)
            .then((next) => onChanged(next, ''))
            .catch(() => {})
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <section className="admin-card mt-6" aria-labelledby="support-decision">
      <h2 id="support-decision" className="display-title text-2xl">
        Análise e decisão
      </h2>
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      {request.status === 'OPEN' && (
        <button className="button mt-5" disabled={busy} onClick={() => void review()}>
          Iniciar análise
        </button>
      )}
      <form className="mt-6" onSubmit={(event) => void submit(event)}>
        <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
          <div className="filter-label">
            <label htmlFor="support-decision-value">Decisão</label>
            <select
              id="support-decision-value"
              className="field"
              value={decision}
              onChange={(event) => setDecision(event.target.value as 'RESOLVED' | 'REJECTED')}
            >
              <option value="RESOLVED">Atender o pedido do cliente</option>
              <option value="REJECTED">Recusar o pedido do cliente</option>
            </select>
          </div>
          <label className="filter-label">
            Resposta para o cliente
            <textarea
              className="field min-h-24"
              required
              maxLength={2000}
              value={resolution}
              onChange={(event) => setResolution(event.target.value)}
              placeholder="Ex.: refação da peça agendada, substituição enviada ou reembolso integral."
            />
          </label>
          {decision === 'RESOLVED' && (
            <label className="flex items-center gap-3 text-sm">
              <input
                type="checkbox"
                checked={refund}
                disabled={!refundable}
                onChange={(event) => setRefund(event.target.checked)}
              />
              Devolver o dinheiro ao cliente ({currency(Math.max(0, request.target.paid - request.target.refunded))})
            </label>
          )}
          {decision === 'RESOLVED' && restockAllowed && (
            <label className="flex items-center gap-3 text-sm">
              <input
                type="checkbox"
                checked={refund && restock}
                disabled={!refund}
                onChange={(event) => setRestock(event.target.checked)}
              />
              Colocar as peças de volta no estoque para vender de novo
            </label>
          )}
          {decision === 'RESOLVED' && refund && (
            <p className="text-sm text-stone-600">
              {request.target.status === 'COMPLETED'
                ? 'O pedido continua concluído e a devolução do dinheiro fica registrada.'
                : 'Devolver o dinheiro também cancela o pedido.'}
              {request.requestType === 'DAMAGE' ? ' Peças avariadas não voltam ao estoque automaticamente.' : ''}
            </p>
          )}
          <button className="button justify-self-start" type="submit">
            {busy ? 'Registrando…' : 'Registrar decisão'}
          </button>
        </fieldset>
      </form>
    </section>
  )
}

function RequestDetails({ auth, id, admin }: { auth: Auth; id: string; admin: boolean }) {
  const resource = useOrderData<SupportRequest>(
    `/api/${admin ? 'admin/' : ''}support-requests/${id}`,
    auth.session!.user.id,
  )
  const [notice, setNotice] = useState('')
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  if (resource.loading)
    return (
      <p role="status" className="mt-8">
        Consultando solicitação…
      </p>
    )
  if (resource.error || !resource.data)
    return (
      <div className="notice mt-8">
        <p role="alert">{resource.error?.message}</p>
        <button className="button mt-5" onClick={resource.refresh}>
          Tentar novamente
        </button>
      </div>
    )
  const request = resource.data
  const link = request.orderId
    ? `#${admin ? 'admin/' : ''}order/${request.orderId}`
    : `#${admin ? 'admin/' : ''}custom-order/${request.customOrderId}`
  return (
    <>
      <section className="checkout-review mt-6" aria-label="Dados da solicitação">
        <p className="order-state">{supportStatus[request.status] ?? request.status}</p>
        {notice && (
          <p role="status" className="form-success mt-5">
            {notice}
          </p>
        )}
        <dl className="account-data mt-6">
          {request.customer && (
            <>
              <div>
                <dt>Cliente</dt>
                <dd>{request.customer.name}</dd>
              </div>
              <div>
                <dt>Email</dt>
                <dd className="break-words">{request.customer.email}</dd>
              </div>
            </>
          )}
          <div>
            <dt>Assunto</dt>
            <dd>{supportTypes[request.requestType]}</dd>
          </div>
          <div>
            <dt>Referente a</dt>
            <dd>
              <a className="text-link" href={link}>
                {targetName(request)}
              </a>{' '}
              · {targetStatus(request)}
            </dd>
          </div>
          <div>
            <dt>Total</dt>
            <dd>{currency(request.target.total)}</dd>
          </div>
          <div>
            <dt>Pago</dt>
            <dd>{currency(request.target.paid)}</dd>
          </div>
          {request.target.refunded > 0 && (
            <div>
              <dt>Reembolsado</dt>
              <dd>{currency(request.target.refunded)}</dd>
            </div>
          )}
          <div>
            <dt>Aberta em</dt>
            <dd>{orderDate(request.createdAt)}</dd>
          </div>
        </dl>
        <p className="mt-6 font-semibold">Descrição</p>
        <p className="mt-3 whitespace-pre-wrap break-words text-sm leading-relaxed">{request.description}</p>
        {request.resolution && (
          <>
            <p className="mt-6 font-semibold">Resolução</p>
            <p className="mt-3 whitespace-pre-wrap break-words text-sm leading-relaxed">{request.resolution}</p>
            <p className="mt-2 text-xs text-stone-600">
              {request.resolvedAt && orderDate(request.resolvedAt)}
              {request.resolvedBy ? ` · ${request.resolvedBy}` : ''}
            </p>
          </>
        )}
        {!admin && ['OPEN', 'UNDER_REVIEW'].includes(request.status) && (
          <p className="notice mt-6">A loja vai analisar sua solicitação. Acompanhe a decisão por esta página.</p>
        )}
      </section>
      {admin && ['OPEN', 'UNDER_REVIEW'].includes(request.status) && (
        <DecisionForm
          key={request.status}
          auth={auth}
          request={request}
          onChanged={(next, message) => {
            setNotice(message)
            resource.replace(next)
          }}
        />
      )}
      <RefundList refunds={request.refunds} />
      <button
        className="text-link mt-6 py-3"
        onClick={() => {
          setNotice('')
          resource.refresh()
        }}
      >
        Atualizar solicitação
      </button>
    </>
  )
}

export default function Support({
  auth,
  id,
  admin = false,
  preset,
  create = false,
}: {
  auth: Auth
  id?: string
  admin?: boolean
  preset?: string
  create?: boolean
}) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id, admin, create])
  const heading = id
    ? `Solicitação #${id}`
    : create
      ? 'Abrir solicitação'
      : admin
        ? 'Cancelamentos e reclamações'
        : 'Atendimento'
  return (
    <main className="shell py-10 md:py-16">
      <a
        className="text-link"
        href={id || create ? (admin ? '#admin/support' : '#support') : admin ? '#admin/orders' : '#account'}
      >
        {id || create ? '← Solicitações' : admin ? '← Administração de pedidos' : '← Minha conta'}
      </a>
      <p className="eyebrow mt-8">{admin ? 'Administração · Pós-venda' : 'Pós-venda'}</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {heading}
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
          <p>Entre na sua conta para acompanhar o atendimento.</p>
          <a className="button mt-5" href="#login">
            Entrar
          </a>
        </div>
      ) : admin && auth.session?.user.role !== 'ADMIN' ? (
        <p role="alert" className="notice mt-8">
          Acesso restrito à administração.
        </p>
      ) : id ? (
        <RequestDetails auth={auth} id={id} admin={admin} />
      ) : create ? (
        <NewRequest auth={auth} preset={preset} />
      ) : (
        <>
          {!admin && (
            <a className="button mt-8" href="#support/new">
              Nova solicitação
            </a>
          )}
          <RequestList auth={auth} admin={admin} />
        </>
      )}
    </main>
  )
}
