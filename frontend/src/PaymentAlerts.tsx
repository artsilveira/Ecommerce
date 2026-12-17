import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { AccountGate } from './Checkout'
import { currency } from './api'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import { alertKinds } from './paymentAlertKinds'
import type { PaymentAlert } from './paymentAlertKinds'

function Resolve({ auth, alert, onResolved }: { auth: Auth; alert: PaymentAlert; onResolved: () => void }) {
  const [resolution, setResolution] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!auth.session || submitting.current) return
    const text = resolution.trim()
    if (!text || text.length > 500) {
      setError('Descreva o que foi feito em 1 a 500 caracteres.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      await orderRequest<PaymentAlert>(
        `/api/admin/payment-alerts/${alert.id}/resolve`,
        postOptions(auth.session.csrfToken, { resolution: text }),
      )
      onResolved()
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível marcar o alerta.')
      if (error instanceof OrderError) {
        if (error.status === 401) void auth.refresh()
        if (error.code === 'PAYMENT_ALERT_RESOLVED') onResolved()
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <form className="mt-4" onSubmit={(event) => void submit(event)}>
      <fieldset disabled={busy} className="grid gap-3 border-0 p-0">
        <label className="filter-label" htmlFor={`alert-resolution-${alert.id}`}>
          O que foi feito
        </label>
        <textarea
          id={`alert-resolution-${alert.id}`}
          className="field"
          rows={2}
          maxLength={500}
          value={resolution}
          placeholder="Ex.: estornado pelo painel do Mercado Pago em 17/12."
          onChange={(event) => setResolution(event.target.value)}
        />
        {error && (
          <p role="alert" className="form-error">
            {error}
          </p>
        )}
        <button className="button justify-self-start" type="submit">
          {busy ? 'Salvando…' : 'Marcar como resolvido'}
        </button>
      </fieldset>
    </form>
  )
}

function AlertCard({ auth, alert, onResolved }: { auth: Auth; alert: PaymentAlert; onResolved: () => void }) {
  return (
    <li className="admin-card">
      <p className="font-semibold">{alertKinds[alert.kind] ?? alert.kind}</p>
      <p className="mt-2 text-sm leading-relaxed">{alert.detail}</p>
      <p className="mt-2 text-xs text-stone-600">
        {orderDate(alert.createdAt)} · Pagamento {alert.providerPaymentId} · {currency(alert.amount)}
      </p>
      <a
        className="text-link mt-3 inline-block py-2"
        href={alert.orderId ? `#admin/order/${alert.orderId}` : `#admin/custom-order/${alert.customOrderId}`}
      >
        {alert.orderId ? `Abrir pedido #${alert.orderId}` : `Abrir encomenda #${alert.customOrderId}`} →
      </a>
      {alert.resolvedAt ? (
        <p className="notice mt-4 text-sm">
          Resolvido em {orderDate(alert.resolvedAt)}
          {alert.resolvedBy ? ` por ${alert.resolvedBy}` : ''}: {alert.resolution}
        </p>
      ) : (
        <Resolve auth={auth} alert={alert} onResolved={onResolved} />
      )}
    </li>
  )
}

function AlertList({ auth }: { auth: Auth }) {
  const [status, setStatus] = useState<'OPEN' | 'RESOLVED'>('OPEN')
  const resource = useOrderData<PaymentAlert[]>(`/api/admin/payment-alerts?status=${status}`, auth.session!.user.id)
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  return (
    <>
      <div className="mt-8 flex gap-6">
        <button
          className="text-link py-2"
          aria-pressed={status === 'OPEN'}
          onClick={() => setStatus('OPEN')}
          disabled={status === 'OPEN'}
        >
          Pendentes
        </button>
        <button
          className="text-link py-2"
          aria-pressed={status === 'RESOLVED'}
          onClick={() => setStatus('RESOLVED')}
          disabled={status === 'RESOLVED'}
        >
          Resolvidos
        </button>
      </div>
      {resource.loading ? (
        <p role="status" className="mt-6">
          Carregando alertas…
        </p>
      ) : resource.error ? (
        <div className="notice mt-6">
          <p role="alert">{resource.error.message}</p>
          <button className="text-link mt-3" onClick={resource.refresh}>
            Tentar novamente
          </button>
        </div>
      ) : resource.data!.length ? (
        <ul className="mt-6 grid gap-4">
          {resource.data!.map((alert) => (
            <AlertCard key={alert.id} auth={auth} alert={alert} onResolved={resource.refresh} />
          ))}
        </ul>
      ) : (
        <p className="mt-6 text-sm text-stone-600">
          {status === 'OPEN' ? 'Nenhum pagamento precisa de atenção.' : 'Nenhum alerta resolvido ainda.'}
        </p>
      )}
    </>
  )
}

export default function PaymentAlerts({ auth }: { auth: Auth }) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [])
  return (
    <main className="shell py-10 md:py-16">
      <a className="text-link" href="#admin/orders">
        ← Pedidos da loja
      </a>
      <p className="eyebrow mt-8">Administração · Pagamentos</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        Alertas de pagamento
      </h1>
      <p className="mt-4 max-w-2xl text-sm leading-relaxed text-stone-600">
        Pagamentos e estornos do Mercado Pago que a loja não conseguiu resolver sozinha: valor diferente, pagamento
        depois do cancelamento, pagamento em dobro, estorno recusado ou contestação. Resolva pelo painel do Mercado Pago
        e registre aqui o que foi feito.
      </p>
      {auth.status !== 'authenticated' ? (
        <AccountGate auth={auth} />
      ) : auth.session.user.role !== 'ADMIN' ? (
        <section className="notice mt-8">
          <p role="alert">Acesso restrito à administração.</p>
        </section>
      ) : (
        <AlertList auth={auth} />
      )}
    </main>
  )
}
