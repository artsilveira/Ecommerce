import { useRef, useState } from 'react'
import type { Auth } from './auth'
import { currency } from './api'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import type { Order } from './orders'
import { clearPaymentKey, paymentKey } from './payments'
import type { PaymentAttempt, PaymentSubmission } from './payments'

export default function PaymentPanel({
  order,
  auth,
  disabled,
  onBusyChange,
  onOrderChanged,
}: {
  order: Order
  auth: Auth
  disabled: boolean
  onBusyChange: (busy: boolean) => void
  onOrderChanged: (order: Order) => void
}) {
  const history = useOrderData<PaymentAttempt[]>(`/api/orders/${order.id}/payments`, auth.session?.user.id)
  const [method, setMethod] = useState<'PIX' | 'CARD'>('PIX')
  const [outcome, setOutcome] = useState<'APPROVED' | 'DECLINED'>('APPROVED')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [noticeStatus, setNoticeStatus] = useState<'APPROVED' | 'DECLINED'>('APPROVED')
  const submitting = useRef(false)
  async function simulate() {
    if (!auth.session || disabled || submitting.current) return
    submitting.current = true
    setBusy(true)
    onBusyChange(true)
    setError('')
    setNotice('')
    const session = auth.session
    try {
      const key = paymentKey(session.user.id, order.id)
      let result: PaymentSubmission
      try {
        result = await orderRequest<PaymentSubmission>(
          `/api/orders/${order.id}/payments/simulate`,
          postOptions(session.csrfToken, { paymentMethod: method, outcome }, key),
        )
      } catch (error) {
        if (
          error instanceof OrderError &&
          (error.code === 'PAYMENT_IDEMPOTENCY_CONFLICT' || error.code === 'NETWORK_ERROR')
        )
          result = await orderRequest<PaymentSubmission>(`/api/orders/${order.id}/payments/by-key/${key}`)
        else throw error
      }
      clearPaymentKey(session.user.id, order.id)
      setNoticeStatus(result.payment.status)
      setNotice(
        result.payment.status === 'APPROVED'
          ? 'Pagamento simulado aprovado.'
          : 'Pagamento simulado recusado. Nenhum valor foi cobrado.',
      )
      onOrderChanged(result.order)
      history.refresh()
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível simular o pagamento.')
      if (error instanceof OrderError) {
        if (error.status === 401) void auth.refresh()
        else if (error.code === 'ORDER_EXPIRED' || error.code === 'ORDER_NOT_PAYABLE') {
          try {
            onOrderChanged(await orderRequest<Order>(`/api/orders/${order.id}`))
          } catch {}
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
      onBusyChange(false)
    }
  }
  return (
    <section className="checkout-review mt-8" aria-labelledby="payment-title">
      <p className="eyebrow">Ambiente de demonstração</p>
      <h2 id="payment-title" className="display-title mt-3 text-2xl">
        Pagamento simulado
      </h2>
      <p className="mt-4 text-sm leading-relaxed text-stone-600">
        Nenhuma cobrança real será realizada. Não informe dados de cartão ou conta bancária.
      </p>
      {notice && (
        <p role="status" className={noticeStatus === 'APPROVED' ? 'form-success mt-5' : 'form-warning mt-5'}>
          {notice}
        </p>
      )}
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      {order.status === 'PENDING_PAYMENT' && (
        <form
          className="mt-6"
          onSubmit={(event) => {
            event.preventDefault()
            void simulate()
          }}
          aria-busy={busy}
        >
          <fieldset disabled={busy || disabled} className="grid gap-5 border-0 p-0 sm:grid-cols-2">
            <div className="filter-label">
              <label htmlFor="payment-method">Forma de pagamento</label>
              <select
                id="payment-method"
                className="field"
                value={method}
                onChange={(event) => setMethod(event.target.value as 'PIX' | 'CARD')}
              >
                <option value="PIX">Pix simulado</option>
                <option value="CARD">Cartão à vista simulado</option>
              </select>
            </div>
            <div className="filter-label">
              <label htmlFor="payment-outcome">Resultado da simulação</label>
              <select
                id="payment-outcome"
                className="field"
                value={outcome}
                onChange={(event) => setOutcome(event.target.value as 'APPROVED' | 'DECLINED')}
              >
                <option value="APPROVED">Aprovar pagamento</option>
                <option value="DECLINED">Recusar pagamento</option>
              </select>
            </div>
            <p className="text-sm leading-relaxed text-stone-600 sm:col-span-2">
              Valor integral do pedido: <strong>{currency(order.total)}</strong>. Uma recusa mantém o prazo original da
              reserva.
            </p>
            <button className="button justify-self-start sm:col-span-2" type="submit">
              {busy ? 'Processando simulação…' : 'Simular pagamento'}
            </button>
          </fieldset>
        </form>
      )}
      <h3 className="mt-8 text-sm font-semibold">Histórico de tentativas</h3>
      {history.loading ? (
        <p role="status" className="mt-4 text-sm">
          Consultando pagamentos…
        </p>
      ) : history.error ? (
        <div className="mt-4">
          <p className="text-sm text-stone-600">Não foi possível carregar as tentativas.</p>
          <button className="text-link mt-3" onClick={history.refresh}>
            Atualizar pagamentos
          </button>
        </div>
      ) : history.data?.length ? (
        <ul className="mt-4">
          {history.data.map((payment) => (
            <li key={payment.id} className="payment-attempt">
              <div>
                <strong className="text-sm">
                  {payment.status === 'APPROVED' ? 'Aprovado' : 'Recusado'} ·{' '}
                  {payment.paymentMethod === 'PIX' ? 'Pix' : 'Cartão à vista'}
                </strong>
                <p className="mt-2 text-xs text-stone-600">
                  Tentativa #{payment.id} · {orderDate(payment.createdAt)}
                </p>
                {payment.status === 'DECLINED' && (
                  <p className="mt-2 text-xs text-stone-600">Recusa simulada para demonstração.</p>
                )}
              </div>
              <span className="text-sm">{currency(payment.amount)}</span>
            </li>
          ))}
        </ul>
      ) : (
        <p className="mt-4 text-sm text-stone-600">Nenhuma tentativa de pagamento registrada.</p>
      )}
    </section>
  )
}
