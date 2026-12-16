import { useEffect, useRef, useState } from 'react'
import type { Auth } from './auth'
import { currency } from './api'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import type { Order } from './orders'
import { clearPaymentKey, loadPaymentProvider, paymentKey, paymentMethodLabel } from './payments'
import type { PaymentAttempt, PaymentProvider, PaymentSubmission } from './payments'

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
  const [provider, setProvider] = useState<PaymentProvider | null>(null)
  const [providerFailed, setProviderFailed] = useState(false)
  const [providerRevision, setProviderRevision] = useState(0)
  const checked = useRef(false)
  useEffect(() => {
    let active = true
    setProviderFailed(false)
    loadPaymentProvider()
      .then((value) => active && setProvider(value))
      .catch(() => active && setProviderFailed(true))
    return () => {
      active = false
    }
  }, [providerRevision])
  useEffect(() => {
    if (provider === 'MERCADO_PAGO' && order.status === 'PENDING_PAYMENT' && !checked.current) {
      checked.current = true
      void sync(true)
    }
  })
  async function run(action: () => Promise<void>) {
    if (!auth.session || disabled || submitting.current) return
    submitting.current = true
    setBusy(true)
    onBusyChange(true)
    setError('')
    setNotice('')
    try {
      await action()
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível falar com o Mercado Pago.')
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
  function checkout() {
    return run(async () => {
      const result = await orderRequest<{ checkoutUrl: string }>(
        `/api/orders/${order.id}/payments/checkout`,
        postOptions(auth.session!.csrfToken),
      )
      window.location.assign(result.checkoutUrl)
    })
  }
  function sync(quiet: boolean) {
    return run(async () => {
      const updated = await orderRequest<Order>(
        `/api/orders/${order.id}/payments/sync`,
        postOptions(auth.session!.csrfToken),
      )
      onOrderChanged(updated)
      history.refresh()
      if (updated.status === 'CONFIRMED') {
        setNoticeStatus('APPROVED')
        setNotice('Pagamento aprovado pelo Mercado Pago.')
      } else if (!quiet) {
        setNoticeStatus('DECLINED')
        setNotice(
          'Ainda não recebemos a aprovação do Mercado Pago. Se você pagou com Pix, aguarde alguns instantes e atualize de novo.',
        )
      }
    })
  }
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
      {provider === 'MERCADO_PAGO' ? (
        <>
          <p className="eyebrow">Pagamento</p>
          <h2 id="payment-title" className="display-title mt-3 text-2xl">
            {order.status === 'PENDING_PAYMENT' ? 'Pagar com Mercado Pago' : 'Pagamento pelo Mercado Pago'}
          </h2>
          {order.status === 'PENDING_PAYMENT' && (
            <p className="mt-4 text-sm leading-relaxed text-stone-600">
              Você vai para a página do Mercado Pago para pagar com Pix ou cartão. Os dados do cartão ficam só com o
              Mercado Pago. O pedido é confirmado assim que o pagamento for aprovado.
            </p>
          )}
        </>
      ) : (
        <>
          <p className="eyebrow">Ambiente de demonstração</p>
          <h2 id="payment-title" className="display-title mt-3 text-2xl">
            Pagamento simulado
          </h2>
          <p className="mt-4 text-sm leading-relaxed text-stone-600">
            Nenhuma cobrança real será realizada. Não informe dados de cartão ou conta bancária.
          </p>
        </>
      )}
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
      {order.status === 'PENDING_PAYMENT' && providerFailed && (
        <div className="mt-6">
          <p className="text-sm text-stone-600">Não foi possível carregar a forma de pagamento.</p>
          <button className="text-link mt-3" onClick={() => setProviderRevision((value) => value + 1)}>
            Tentar novamente
          </button>
        </div>
      )}
      {order.status === 'PENDING_PAYMENT' && provider === 'MERCADO_PAGO' && (
        <div className="mt-6 grid gap-4" aria-busy={busy}>
          <p className="text-sm leading-relaxed text-stone-600">
            Valor integral do pedido: <strong>{currency(order.total)}</strong>. Pague antes do fim da reserva.
          </p>
          <button className="button justify-self-start" disabled={busy || disabled} onClick={() => void checkout()}>
            {busy ? 'Aguarde…' : 'Pagar com Mercado Pago'}
          </button>
          <button
            className="text-link justify-self-start py-2"
            disabled={busy || disabled}
            onClick={() => void sync(false)}
          >
            Já paguei, atualizar status
          </button>
        </div>
      )}
      {order.status === 'PENDING_PAYMENT' && provider === 'SIMULATED' && (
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
          {history.data.map((payment, index) => (
            <li key={payment.id} className="payment-attempt">
              <div>
                <strong className="text-sm">
                  {payment.status === 'APPROVED' ? 'Aprovado' : 'Recusado'} · {paymentMethodLabel(payment)}
                </strong>
                <p className="mt-2 text-xs text-stone-600">
                  Tentativa {history.data!.length - index} · {orderDate(payment.createdAt)}
                </p>
                {payment.status === 'DECLINED' && (
                  <p className="mt-2 text-xs text-stone-600">
                    {payment.provider === 'MERCADO_PAGO'
                      ? 'Recusado pelo Mercado Pago. Nenhum valor foi cobrado.'
                      : 'Recusa simulada para demonstração.'}
                  </p>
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
