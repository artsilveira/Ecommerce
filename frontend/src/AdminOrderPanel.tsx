import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { currency, dimension } from './api'
import { AccountGate } from './Checkout'
import { OrderError, orderDate, orderRequest, orderStatus, postOptions, useOrderData } from './orders'
import { clearTransitionKey, transitionKey } from './admin'
import type { AdminOrderDetail, AdminOrderPage, AdminTransition } from './admin'
import { RefundList } from './SupportPages'
import type { PaymentAlert } from './paymentAlertKinds'
import { clearStoredKey, storedKey } from './support'

function AdminList({ userId }: { userId: number }) {
  const [filters, setFilters] = useState({ status: '', fulfillmentMethod: '' })
  const [applied, setApplied] = useState(filters)
  const [page, setPage] = useState(1)
  const query = new URLSearchParams({ page: String(page) })
  if (applied.status) query.set('status', applied.status)
  if (applied.fulfillmentMethod) query.set('fulfillmentMethod', applied.fulfillmentMethod)
  const resource = useOrderData<AdminOrderPage>(`/api/admin/orders?${query}`, userId)
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setPage(1)
    setApplied({ ...filters })
  }
  return (
    <>
      <form className="filter-panel mt-8 flex flex-wrap items-end gap-5" onSubmit={submit}>
        <div className="filter-label">
          <label htmlFor="admin-status">Situação do pedido</label>
          <select
            id="admin-status"
            className="field"
            value={filters.status}
            onChange={(event) => setFilters({ ...filters, status: event.target.value })}
          >
            <option value="">Todas as situações</option>
            {Object.entries(orderStatus).map(([status, name]) => (
              <option key={status} value={status}>
                {name}
              </option>
            ))}
          </select>
        </div>
        <div className="filter-label">
          <label htmlFor="admin-method">Recebimento</label>
          <select
            id="admin-method"
            className="field"
            value={filters.fulfillmentMethod}
            onChange={(event) => setFilters({ ...filters, fulfillmentMethod: event.target.value })}
          >
            <option value="">Todas as modalidades</option>
            <option value="PICKUP">Retirada</option>
            <option value="DELIVERY">Entrega</option>
          </select>
        </div>
        <button className="button" type="submit">
          Filtrar pedidos
        </button>
        <button
          className="text-link py-3"
          type="button"
          onClick={() => {
            const empty = { status: '', fulfillmentMethod: '' }
            setFilters(empty)
            setApplied(empty)
            setPage(1)
          }}
        >
          Limpar filtros
        </button>
      </form>
      {resource.loading ? (
        <p role="status" className="mt-8">
          Consultando pedidos da loja…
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
            <p className="mt-6 text-sm text-stone-600">
              Página {resource.data.page} · {resource.data.items.length} pedidos nesta página
            </p>
            {resource.data.items.length ? (
              <ul className="admin-order-list mt-5">
                {resource.data.items.map((order) => (
                  <li key={order.id}>
                    <a href={`#admin/order/${order.id}`}>
                      <div className="flex flex-wrap items-start justify-between gap-4">
                        <div>
                          <h2 className="display-title text-2xl">Pedido #{order.id}</h2>
                          <p className="mt-3 text-sm">
                            {orderStatus[order.status] ?? order.status} ·{' '}
                            {order.fulfillmentMethod === 'PICKUP' ? 'Retirada' : 'Entrega'}
                          </p>
                        </div>
                        <strong>{currency(order.total)} ↗</strong>
                      </div>
                      <p className="mt-4 text-sm text-stone-600">
                        {order.customerName} · {order.customerEmail}
                      </p>
                      <p className="mt-2 text-xs text-stone-600">{orderDate(order.createdAt)}</p>
                    </a>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice mt-5">Nenhum pedido encontrado para os filtros selecionados.</p>
            )}
            <nav aria-label="Paginação administrativa" className="mt-8 flex items-center justify-center gap-6">
              <button className="text-link py-3" disabled={page === 1} onClick={() => setPage((value) => value - 1)}>
                ← Anterior
              </button>
              <span className="text-sm">Página {resource.data.page}</span>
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

function CancelPaidOrder({
  auth,
  detail,
  onChanged,
}: {
  auth: Auth
  detail: AdminOrderDetail
  onChanged: (detail: AdminOrderDetail) => void
}) {
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  const keyName = `casa.admin.cancellation.${auth.session!.user.id}.${detail.order.id}`
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!auth.session || submitting.current) return
    if (!reason.trim()) {
      setError('Informe o motivo do cancelamento.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      const key = storedKey(keyName)
      let result: AdminTransition
      try {
        result = await orderRequest<AdminTransition>(
          `/api/admin/orders/${detail.order.id}/cancellation`,
          postOptions(auth.session.csrfToken, { expectedStatus: detail.order.status, reason }, key),
        )
      } catch (error) {
        if (error instanceof OrderError && ['NETWORK_ERROR', 'CANCELLATION_IDEMPOTENCY_CONFLICT'].includes(error.code))
          result = await orderRequest<AdminTransition>(`/api/admin/orders/${detail.order.id}/transitions/by-key/${key}`)
        else throw error
      }
      clearStoredKey(keyName)
      onChanged(result.detail)
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível cancelar o pedido.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (['ORDER_STATUS_CHANGED', 'ORDER_NOT_CANCELLABLE', 'NOTHING_TO_REFUND'].includes(error.code)) {
          clearStoredKey(keyName)
          orderRequest<AdminOrderDetail>(`/api/admin/orders/${detail.order.id}`)
            .then(onChanged)
            .catch(() => setError(error.message))
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <section className="admin-card mt-6" aria-labelledby="admin-cancel-title">
      <h2 id="admin-cancel-title" className="display-title text-2xl">
        Cancelar pedido pago
      </h2>
      <p className="mt-4 text-sm leading-relaxed text-stone-600">
        Disponível antes da preparação. Devolve {currency(detail.order.total)} ao cliente, devolve as peças ao estoque e
        grava o motivo no histórico. Pagamentos feitos pelo Mercado Pago são estornados automaticamente.
      </p>
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      <form className="mt-5" onSubmit={(event) => void submit(event)}>
        <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
          <label className="filter-label">
            Motivo do cancelamento
            <input
              className="field"
              required
              maxLength={500}
              value={reason}
              onChange={(event) => setReason(event.target.value)}
              placeholder="Ex.: cliente desistiu antes da preparação"
            />
          </label>
          <button type="submit" className="button justify-self-start">
            {busy ? 'Cancelando…' : 'Cancelar e reembolsar'}
          </button>
        </fieldset>
      </form>
    </section>
  )
}

function AdminDetails({ auth, id }: { auth: Auth; id: string }) {
  const resource = useOrderData<AdminOrderDetail>(`/api/admin/orders/${id}`, auth.session?.user.id)
  const [selected, setSelected] = useState('')
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const submitting = useRef(false)
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!resource.data || !auth.session || submitting.current) return
    const detail = resource.data
    const target = detail.allowedTransitions.includes(selected) ? selected : detail.allowedTransitions[0]
    if (!target || !reason.trim()) {
      setError('Informe o motivo da atualização.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    setNotice('')
    const session = auth.session
    try {
      const key = transitionKey(session.user.id, detail.order.id)
      let result: AdminTransition
      try {
        result = await orderRequest<AdminTransition>(
          `/api/admin/orders/${id}/transitions`,
          postOptions(session.csrfToken, { expectedStatus: detail.order.status, newStatus: target, reason }, key),
        )
      } catch (error) {
        if (
          error instanceof OrderError &&
          (error.code === 'TRANSITION_IDEMPOTENCY_CONFLICT' || error.code === 'NETWORK_ERROR')
        )
          result = await orderRequest<AdminTransition>(`/api/admin/orders/${id}/transitions/by-key/${key}`)
        else throw error
      }
      clearTransitionKey(session.user.id, detail.order.id)
      resource.replace(result.detail)
      setReason('')
      setSelected('')
      setNotice('Etapa registrada no histórico do pedido.')
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível registrar a etapa.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        else if (error.code === 'ORDER_STATUS_CHANGED') {
          try {
            resource.replace(await orderRequest<AdminOrderDetail>(`/api/admin/orders/${id}`))
            setSelected('')
            setReason('')
          } catch {}
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  if (resource.loading)
    return (
      <p role="status" className="mt-8">
        Consultando detalhes e histórico…
      </p>
    )
  if (resource.error || !resource.data)
    return (
      <section className="notice mt-8">
        <p role="alert">{resource.error?.message ?? 'Pedido indisponível.'}</p>
        <button
          className="button mt-5"
          onClick={
            resource.error?.status === 401 || resource.error?.status === 403
              ? () => void auth.refresh()
              : resource.refresh
          }
        >
          Tentar novamente
        </button>
      </section>
    )
  const detail = resource.data
  const order = detail.order
  const target = detail.allowedTransitions.includes(selected) ? selected : (detail.allowedTransitions[0] ?? '')
  return (
    <>
      <div className="mt-6 flex flex-wrap items-center gap-5">
        <p className="order-state" role="status">
          {orderStatus[order.status] ?? order.status}
        </p>
        <button className="text-link py-3" disabled={busy} onClick={resource.refresh}>
          Atualizar pedido
        </button>
      </div>
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      {notice && (
        <p role="status" className="form-success mt-5">
          {notice}
        </p>
      )}
      <div className="admin-detail-grid mt-8">
        <section className="admin-card">
          <h2 className="display-title text-2xl">Cliente e recebimento</h2>
          <p className="mt-5 font-semibold">{detail.customer.name}</p>
          <p className="mt-2 break-words text-sm text-stone-600">{detail.customer.email}</p>
          <p className="mt-5 text-sm">Destinatário: {order.recipientName}</p>
          <p className="mt-3 text-sm">
            {order.fulfillmentMethod === 'PICKUP'
              ? 'Retirada na loja'
              : order.deliveryZone === 'CENTRAL'
                ? 'Entrega — Centro'
                : 'Entrega — Bairros'}
          </p>
          {order.deliveryAddress && (
            <p className="mt-3 whitespace-pre-wrap text-sm text-stone-600">{order.deliveryAddress}</p>
          )}
          <p className="mt-5 text-xs text-stone-600">Criado em {orderDate(order.createdAt)}</p>
        </section>
        <section className="admin-card">
          <h2 className="display-title text-2xl">Operação do pedido</h2>
          {detail.allowedTransitions.length ? (
            <form className="mt-5" onSubmit={(event) => void submit(event)}>
              <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
                <div className="filter-label">
                  <label htmlFor="admin-next-status">Próxima etapa</label>
                  <select
                    id="admin-next-status"
                    className="field"
                    value={target}
                    onChange={(event) => setSelected(event.target.value)}
                  >
                    {detail.allowedTransitions.map((status) => (
                      <option value={status} key={status}>
                        {orderStatus[status] ?? status}
                      </option>
                    ))}
                  </select>
                </div>
                <label className="filter-label">
                  Motivo da atualização
                  <input
                    className="field"
                    required
                    maxLength={500}
                    value={reason}
                    onChange={(event) => setReason(event.target.value)}
                    placeholder="Descreva a ação operacional realizada"
                  />
                </label>
                <button type="submit" className="button">
                  {busy ? 'Registrando…' : 'Registrar etapa'}
                </button>
              </fieldset>
            </form>
          ) : (
            <p className="mt-5 text-sm leading-relaxed text-stone-600">
              {order.status === 'PENDING_PAYMENT'
                ? 'Aguardando aprovação do pagamento para iniciar a preparação.'
                : 'Este pedido não possui avanço operacional disponível.'}
            </p>
          )}
        </section>
      </div>
      <section className="admin-card mt-6">
        <h2 className="display-title text-2xl">Itens e valores</h2>
        <ul className="mt-5">
          {order.items.map((item) => (
            <li className="review-line" key={item.variantId}>
              <div>
                <p className="font-semibold">{item.productName}</p>
                <p className="mt-2 text-sm text-stone-600">
                  {dimension(item.widthCm)} × {dimension(item.heightCm)} cm · {item.finish}
                </p>
                <p className="mt-2 text-xs text-stone-600">
                  {item.quantity} × {currency(item.unitPrice)} · {item.sku} · Medidas{' '}
                  {item.measurementReference === 'INTERNAL' ? 'internas' : 'externas'}
                </p>
              </div>
              <strong>{currency(item.lineTotal)}</strong>
            </li>
          ))}
        </ul>
        <dl className="order-totals">
          <div>
            <dt>Produtos</dt>
            <dd>{currency(order.subtotal)}</dd>
          </div>
          <div>
            <dt>{order.fulfillmentMethod === 'PICKUP' ? 'Retirada' : 'Entrega'}</dt>
            <dd>{currency(order.shippingFee)}</dd>
          </div>
          <div className="order-grand-total">
            <dt>Total</dt>
            <dd>{currency(order.total)}</dd>
          </div>
        </dl>
      </section>
      {order.status === 'CONFIRMED' && (
        <CancelPaidOrder
          key={`cancel-${order.status}`}
          auth={auth}
          detail={detail}
          onChanged={(next) => {
            resource.replace(next)
            setError('')
            setNotice(
              next.order.status !== 'CANCELLED'
                ? ''
                : next.refunds?.some((refund) => refund.provider === 'MERCADO_PAGO')
                  ? 'Pedido cancelado. O estorno pelo Mercado Pago está em processamento.'
                  : 'Pedido cancelado com reembolso simulado.',
            )
          }}
        />
      )}
      <RefundList refunds={detail.refunds ?? []} />
      <section className="admin-card mt-6" aria-labelledby="admin-history-title">
        <h2 id="admin-history-title" className="display-title text-2xl">
          Histórico de alterações
        </h2>
        <ol className="admin-history mt-6">
          {detail.history.map((event) => (
            <li key={event.id}>
              <p className="text-sm font-semibold">
                {event.previousStatus ? `${orderStatus[event.previousStatus] ?? event.previousStatus} → ` : ''}
                {orderStatus[event.newStatus] ?? event.newStatus}
              </p>
              <p className="mt-3 text-sm text-stone-700">{event.reason}</p>
              <p className="mt-3 text-xs text-stone-600">
                {orderDate(event.createdAt)} ·{' '}
                {event.actorName ?? (event.performedBy ? `Usuário #${event.performedBy}` : 'Sistema')}
              </p>
            </li>
          ))}
        </ol>
      </section>
    </>
  )
}

function OpenAlerts({ userId }: { userId: number }) {
  const alerts = useOrderData<PaymentAlert[]>('/api/admin/payment-alerts?status=OPEN', userId)
  if (!alerts.data?.length) return null
  return (
    <p role="status" className="form-warning mt-6">
      {alerts.data.length === 1
        ? '1 pagamento precisa de atenção.'
        : `${alerts.data.length} pagamentos precisam de atenção.`}{' '}
      <a className="text-link" href="#admin/payment-alerts">
        Ver alertas de pagamento →
      </a>
    </p>
  )
}

export default function AdminOrderPanel({ auth, id }: { auth: Auth; id?: string }) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id])
  return (
    <main className="shell py-10 md:py-16">
      <a className="text-link" href={id ? '#admin/orders' : '#account'}>
        {id ? '← Pedidos da loja' : '← Minha conta'}
      </a>
      <p className="eyebrow mt-8">Administração · Operações</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {id ? `Gerenciar pedido #${id}` : 'Pedidos da loja'}
      </h1>
      {auth.session?.user.role === 'ADMIN' && !id && <OpenAlerts userId={auth.session.user.id} />}
      {auth.session?.user.role === 'ADMIN' && (
        <a className="text-link mt-5 mr-6 inline-block" href="#admin/catalog">
          Catálogo de produtos →
        </a>
      )}
      {auth.session?.user.role === 'ADMIN' && (
        <a className="text-link mt-5 mr-6 inline-block" href="#admin/inventory">
          Consultar estoque →
        </a>
      )}
      {auth.session?.user.role === 'ADMIN' && (
        <a className="text-link mt-5 inline-block" href="#admin/counter-sales">
          Vendas de balcão →
        </a>
      )}
      {auth.session?.user.role === 'ADMIN' && (
        <a className="text-link mt-5 ml-6 inline-block" href="#admin/quotes">
          Consultar orçamentos →
        </a>
      )}
      {auth.session?.user.role === 'ADMIN' && (
        <a className="text-link mt-5 ml-6 inline-block" href="#admin/custom-orders">
          Consultar encomendas →
        </a>
      )}
      {auth.session?.user.role === 'ADMIN' && (
        <a className="text-link mt-5 ml-6 inline-block" href="#admin/support">
          Solicitações de atendimento →
        </a>
      )}
      {auth.session?.user.role === 'ADMIN' && (
        <a className="text-link mt-5 ml-6 inline-block" href="#admin/payment-alerts">
          Alertas de pagamento →
        </a>
      )}
      {auth.status !== 'authenticated' ? (
        <AccountGate auth={auth} />
      ) : auth.session.user.role !== 'ADMIN' ? (
        <section className="notice mt-8">
          <p role="alert">Acesso restrito à administração.</p>
          <a className="button mt-5" href="#orders">
            Consultar meus pedidos
          </a>
        </section>
      ) : id ? (
        <AdminDetails key={id} auth={auth} id={id} />
      ) : (
        <AdminList userId={auth.session.user.id} />
      )}
    </main>
  )
}
