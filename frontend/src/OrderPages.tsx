import { useEffect, useRef, useState } from 'react'
import { currency, dimension } from './api'
import type { Auth } from './auth'
import { AccountGate } from './Checkout'
import { orderDate, OrderError, orderRequest, orderStatus, postOptions, useOrderData } from './orders'
import type { Order } from './orders'
import PaymentPanel from './PaymentPanel'
import { RefundList } from './SupportPages'
import type { Refund } from './support'

function Details({
  order,
  auth,
  refresh,
  onOrderChanged,
}: {
  order: Order
  auth: Auth
  refresh: () => void
  onOrderChanged: (order: Order) => void
}) {
  const [busy, setBusy] = useState(false)
  const [paymentBusy, setPaymentBusy] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  const paid = !['PENDING_PAYMENT', 'EXPIRED'].includes(order.status)
  const refunds = useOrderData<Refund[]>(`/api/orders/${order.id}/refunds`, paid ? auth.session?.user.id : undefined)
  const refunded = paid && Boolean(refunds.data?.length)
  useEffect(() => {
    if (order.status !== 'PENDING_PAYMENT') return
    const timer = window.setTimeout(
      refresh,
      Math.min(2147483647, Math.max(1000, new Date(order.reservationExpiresAt).getTime() - Date.now() + 1000)),
    )
    return () => clearTimeout(timer)
  }, [order.id, order.status, order.reservationExpiresAt])
  async function cancel() {
    if (!auth.session || paymentBusy || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      await orderRequest<Order>(`/api/orders/${order.id}/cancel`, postOptions(auth.session.csrfToken))
      refresh()
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Falha ao cancelar.')
      if (error instanceof OrderError && error.status === 401) void auth.refresh()
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <>
      <p className="order-state mt-5" role="status">
        {orderStatus[order.status] ?? order.status}
      </p>
      <p className="mt-4 text-sm text-stone-600">Criado em {orderDate(order.createdAt)}</p>
      {order.status === 'PENDING_PAYMENT' && (
        <p className="notice mt-5">
          Itens reservados até <strong>{orderDate(order.reservationExpiresAt)}</strong>. O pedido ainda não foi pago.
        </p>
      )}
      {(order.status === 'CANCELLED' || order.status === 'EXPIRED') && !refunded && (!paid || !refunds.loading) && (
        <p className="notice mt-5">A reserva foi liberada. Você pode escolher as peças novamente no catálogo.</p>
      )}
      {order.status === 'CANCELLED' && refunded && (
        <p className="notice mt-5">
          {refunds.data?.some((refund) => refund.provider === 'MERCADO_PAGO')
            ? 'Pedido cancelado pela loja. O valor é devolvido pelo Mercado Pago; acompanhe o estorno abaixo.'
            : 'Pedido cancelado pela loja com reembolso simulado registrado.'}
        </p>
      )}
      <section className="checkout-review mt-8">
        <h2 className="display-title text-2xl">Itens do pedido</h2>
        <ul className="mt-5">
          {order.items.map((item) => (
            <li className="review-line" key={item.variantId}>
              <div>
                <p className="font-semibold">{item.productName}</p>
                <p className="mt-2 text-sm text-stone-600">
                  {dimension(item.widthCm)} × {dimension(item.heightCm)} cm · {item.finish}
                </p>
                <p className="mt-2 text-xs text-stone-600">
                  {item.quantity} × {currency(item.unitPrice)} · {item.sku}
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
        <h2 className="display-title mt-8 text-2xl">Recebimento</h2>
        <p className="mt-4 text-sm">
          {order.recipientName} ·{' '}
          {order.fulfillmentMethod === 'PICKUP'
            ? 'Retirada na loja'
            : order.deliveryZone === 'CENTRAL'
              ? 'Entrega — Centro'
              : 'Entrega — Bairros'}
        </p>
        {order.deliveryAddress && (
          <p className="mt-3 whitespace-pre-wrap text-sm text-stone-600">{order.deliveryAddress}</p>
        )}
        {error && (
          <p role="alert" className="form-error mt-5">
            {error}
          </p>
        )}
        {order.status === 'PENDING_PAYMENT' && (
          <button className="text-link mt-7 py-3" disabled={busy || paymentBusy} onClick={() => void cancel()}>
            {busy ? 'Cancelando…' : 'Cancelar pedido e liberar reserva'}
          </button>
        )}
        {paid && order.status !== 'CANCELLED' && (
          <a className="text-link mt-7 inline-block py-3" href={`#support/new/order/${order.id}`}>
            Precisa de ajuda com este pedido? Abrir solicitação →
          </a>
        )}
      </section>
      <PaymentPanel
        order={order}
        auth={auth}
        disabled={busy}
        onBusyChange={setPaymentBusy}
        onOrderChanged={onOrderChanged}
      />
      {refunds.data && <RefundList refunds={refunds.data} />}
    </>
  )
}

export default function Orders({ auth, id }: { auth: Auth; id?: string }) {
  const data = useOrderData<Order | Order[]>(
    id ? `/api/orders/${encodeURIComponent(id)}` : '/api/orders',
    auth.session?.user.id,
  )
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id])
  return (
    <main className="shell py-10 md:py-16">
      <a className="text-link" href={id ? '#orders' : '#account'}>
        {id ? '← Meus pedidos' : '← Minha conta'}
      </a>
      <p className="eyebrow mt-8">Seu espaço</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {id ? `Pedido #${id}` : 'Meus pedidos'}
      </h1>
      {auth.status !== 'authenticated' ? (
        <AccountGate auth={auth} />
      ) : data.loading ? (
        <p role="status" className="mt-8">
          Consultando pedidos…
        </p>
      ) : data.error ? (
        <section className="notice mt-8">
          <p role="alert">{data.error.message}</p>
          <button
            className="button mt-5"
            onClick={data.error.status === 401 ? () => void auth.refresh() : data.refresh}
          >
            Tentar novamente
          </button>
        </section>
      ) : data.data && !Array.isArray(data.data) ? (
        <Details order={data.data} auth={auth} refresh={data.refresh} onOrderChanged={data.replace} />
      ) : (
        <section className="mt-8">
          <p className="text-sm text-stone-600">Até 20 pedidos mais recentes.</p>
          {Array.isArray(data.data) && data.data.length ? (
            <ul className="mt-5">
              {data.data.map((order) => (
                <li className="order-list-item" key={order.id}>
                  <a href={`#order/${order.id}`} className="flex flex-wrap items-center justify-between gap-4">
                    <div>
                      <p className="display-title text-xl">Pedido #{order.id}</p>
                      <p className="mt-2 text-xs text-stone-600">
                        {orderDate(order.createdAt)} · {orderStatus[order.status] ?? order.status}
                      </p>
                    </div>
                    <strong>{currency(order.total)} →</strong>
                  </a>
                </li>
              ))}
            </ul>
          ) : (
            <div className="notice mt-5">
              <p>Você ainda não tem pedidos.</p>
              <a className="button mt-5" href="#catalog">
                Explorar coleção
              </a>
            </div>
          )}
        </section>
      )}
    </main>
  )
}
