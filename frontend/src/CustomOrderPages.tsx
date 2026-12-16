import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { currency, useApi } from './api'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import type { DeliveryOptions } from './orders'
import { pieceNames } from './quotes'
import { RefundList } from './SupportPages'
import { loadPaymentProvider, paymentMethodLabel } from './payments'
import type { PaymentProvider } from './payments'
import type { Proposal } from './proposals'
import {
  clearOperationKey,
  clearPendingApproval,
  customOrderStatus,
  operationKey,
  readPendingApproval,
  readyDate,
  savePendingApproval,
  zoneNames,
} from './customOrders'
import type {
  Approval,
  ApprovalRequest,
  ApprovalReview,
  CustomOrder,
  CustomOrderPage,
  CustomOrderPaymentSubmission,
  CustomOrderTransition,
  Fulfillment,
  PendingApproval,
  Zone,
} from './customOrders'

const finalErrors = [
  'INVALID_APPROVAL',
  'PROPOSAL_REVISION_CHANGED',
  'PROPOSAL_EXPIRED',
  'APPROVAL_CHANGED',
  'QUOTE_ALREADY_APPROVED',
  'QUOTE_NOT_APPROVABLE',
]

function Amounts({
  value,
}: {
  value: Pick<
    ApprovalReview,
    | 'productionPrice'
    | 'shippingFee'
    | 'total'
    | 'depositPercentage'
    | 'depositAmount'
    | 'balanceAmount'
    | 'fulfillmentMethod'
  >
}) {
  return (
    <dl className="order-totals">
      <div>
        <dt>Produção da peça</dt>
        <dd>{currency(value.productionPrice)}</dd>
      </div>
      <div>
        <dt>{value.fulfillmentMethod === 'PICKUP' ? 'Retirada' : 'Entrega'}</dt>
        <dd>{currency(value.shippingFee)}</dd>
      </div>
      <div className="order-grand-total">
        <dt>Total da encomenda</dt>
        <dd>{currency(value.total)}</dd>
      </div>
      <div>
        <dt>Sinal ({value.depositPercentage}%)</dt>
        <dd>{currency(value.depositAmount)}</dd>
      </div>
      <div>
        <dt>Saldo antes da liberação</dt>
        <dd>{currency(value.balanceAmount)}</dd>
      </div>
    </dl>
  )
}

export function ApprovalForm({
  auth,
  quoteId,
  proposal,
  onConflict,
}: {
  auth: Auth
  quoteId: string
  proposal: Proposal
  onConflict: (message: string) => void
}) {
  const session = auth.session!
  const [recipientName, setRecipientName] = useState(session.user.name)
  const [method, setMethod] = useState<Fulfillment>('PICKUP')
  const [zone, setZone] = useState<Zone>('CENTRAL')
  const [address, setAddress] = useState('')
  const [review, setReview] = useState<ApprovalReview | null>(null)
  const [pending, setPending] = useState<PendingApproval | null>(null)
  const [storageError, setStorageError] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const submitting = useRef(false)
  const options = useApi<DeliveryOptions>('/api/checkout/options')
  useEffect(() => {
    try {
      setPending(readPendingApproval(session.user.id, quoteId))
    } catch (error) {
      setStorageError(error instanceof Error ? error.message : 'Armazenamento indisponível.')
    }
  }, [session.user.id, quoteId])
  function edit() {
    setReview(null)
    setError('')
  }
  function release() {
    try {
      clearPendingApproval(session.user.id, quoteId)
      setPending(null)
    } catch {
      setStorageError('Não foi possível liberar a confirmação local. Verifique o armazenamento do navegador.')
    }
  }
  async function check(event: FormEvent) {
    event.preventDefault()
    if (submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    setReview(null)
    const request: ApprovalRequest = {
      revisionNumber: proposal.revisionNumber,
      fulfillmentMethod: method,
      recipientName,
      deliveryZone: method === 'DELIVERY' ? zone : null,
      deliveryAddress: method === 'DELIVERY' ? address : null,
    }
    try {
      setReview(
        await orderRequest<ApprovalReview>(
          `/api/quotes/${quoteId}/approval/review`,
          postOptions(session.csrfToken, request),
        ),
      )
    } catch (error) {
      if (!(error instanceof OrderError && finalErrors.includes(error.code) && error.code !== 'INVALID_APPROVAL'))
        setError(error instanceof Error ? error.message : 'Não foi possível revisar a encomenda.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (finalErrors.includes(error.code) && error.code !== 'INVALID_APPROVAL') onConflict(error.message)
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  async function approve() {
    if (submitting.current || storageError || (!pending && !review)) return
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      const operation =
        pending ??
        savePendingApproval(
          session.user.id,
          quoteId,
          {
            revisionNumber: review!.revisionNumber,
            fulfillmentMethod: review!.fulfillmentMethod,
            recipientName: review!.recipientName,
            deliveryZone: review!.deliveryZone ?? null,
            deliveryAddress: review!.deliveryAddress ?? null,
          },
          review!.reviewHash,
        )
      setPending(operation)
      let order: CustomOrder
      try {
        order = (
          await orderRequest<Approval>(
            `/api/quotes/${quoteId}/approval`,
            postOptions(session.csrfToken, { ...operation.request, reviewHash: operation.reviewHash }, operation.key),
          )
        ).order
      } catch (error) {
        if (!(error instanceof OrderError) || !['NETWORK_ERROR', 'IDEMPOTENCY_CONFLICT'].includes(error.code))
          throw error
        order = await orderRequest<CustomOrder>(`/api/custom-orders/by-key/${operation.key}`)
      }
      clearPendingApproval(session.user.id, quoteId)
      setPending(null)
      window.location.hash = `#custom-order/${order.id}`
    } catch (error) {
      if (!(error instanceof OrderError && finalErrors.includes(error.code) && error.code !== 'INVALID_APPROVAL'))
        setError(error instanceof Error ? error.message : 'Não foi possível aprovar a proposta.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (finalErrors.includes(error.code)) {
          release()
          setReview(null)
          if (error.code !== 'INVALID_APPROVAL') onConflict(error.message)
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <section className="checkout-review mt-6" aria-labelledby="approve-proposal">
      <h3 id="approve-proposal" className="display-title text-2xl">
        Aprovar proposta · Versão {proposal.revisionNumber}
      </h3>
      <p className="mt-4 text-sm leading-relaxed text-stone-600">
        Ao aprovar, você confirma as especificações desta versão e cria a encomenda. O sinal de{' '}
        {proposal.depositPercentage}% é calculado sobre o total com a taxa de recebimento escolhida. Ambiente de
        demonstração: nenhuma cobrança é feita nesta etapa.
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
          <p className="font-semibold">Aprovação pendente de confirmação</p>
          <p className="mt-3 text-sm">
            Versão {pending.request.revisionNumber} ·{' '}
            {pending.request.fulfillmentMethod === 'PICKUP'
              ? 'Retirada na loja'
              : `Entrega · ${zoneNames[pending.request.deliveryZone!]}`}
          </p>
          <p className="mt-3 text-sm">
            A confirmação original será reutilizada. Não será criada outra encomenda caso a aprovação já esteja
            registrada.
          </p>
          <button className="button mt-5" disabled={busy || Boolean(storageError)} onClick={() => void approve()}>
            {busy ? 'Verificando…' : 'Recuperar aprovação'}
          </button>
        </div>
      ) : (
        <>
          <form className="mt-6" onSubmit={(event) => void check(event)}>
            <fieldset disabled={busy || Boolean(storageError)} className="grid gap-5 border-0 p-0">
              <label className="filter-label">
                Nome de quem recebe
                <input
                  className="field"
                  autoComplete="name"
                  required
                  maxLength={150}
                  value={recipientName}
                  onChange={(event) => {
                    edit()
                    setRecipientName(event.target.value)
                  }}
                />
              </label>
              <div className="filter-label">
                <label htmlFor="approval-method">Recebimento da encomenda</label>
                <select
                  id="approval-method"
                  className="field"
                  value={method}
                  onChange={(event) => {
                    edit()
                    setMethod(event.target.value as Fulfillment)
                  }}
                >
                  <option value="PICKUP">Retirada na loja — grátis</option>
                  <option value="DELIVERY">Entrega local</option>
                </select>
              </div>
              {method === 'DELIVERY' && (
                <>
                  <div className="filter-label">
                    <label htmlFor="approval-zone">Zona de entrega</label>
                    <select
                      id="approval-zone"
                      className="field"
                      value={zone}
                      onChange={(event) => {
                        edit()
                        setZone(event.target.value as Zone)
                      }}
                    >
                      <option value="CENTRAL">
                        Centro{options.data ? ` — ${currency(options.data.centralFee)}` : ''}
                      </option>
                      <option value="NEIGHBORHOODS">
                        Bairros{options.data ? ` — ${currency(options.data.neighborhoodsFee)}` : ''}
                      </option>
                    </select>
                  </div>
                  <label className="filter-label">
                    Endereço de entrega
                    <textarea
                      className="field"
                      autoComplete="street-address"
                      required
                      maxLength={1000}
                      rows={3}
                      placeholder="Rua, número, complemento, bairro e cidade"
                      value={address}
                      onChange={(event) => {
                        edit()
                        setAddress(event.target.value)
                      }}
                    />
                  </label>
                  <p className="text-sm text-stone-600">Fora das zonas Centro e Bairros, selecione retirada.</p>
                </>
              )}
              <button className="button justify-self-start" type="submit">
                {busy && !review ? 'Conferindo…' : 'Revisar total, sinal e saldo'}
              </button>
            </fieldset>
          </form>
          {review && (
            <div className="mt-6" aria-label="Revisão da encomenda">
              <Amounts value={review} />
              <p className="mt-5 text-sm leading-relaxed text-stone-600">
                Produção de {review.productionDays} dias úteis após a confirmação do sinal. O saldo é pago antes da
                retirada ou entrega. Proposta válida até {orderDate(review.validUntil)}.
              </p>
              <button className="button mt-6" disabled={busy} onClick={() => void approve()}>
                {busy ? 'Aprovando…' : 'Aprovar proposta e criar encomenda'}
              </button>
            </div>
          )}
        </>
      )}
    </section>
  )
}

export function QuoteCustomOrderLink({ auth, quoteId, admin }: { auth: Auth; quoteId: string; admin: boolean }) {
  const resource = useOrderData<CustomOrder>(
    `/api/${admin ? 'admin/' : ''}quotes/${quoteId}/custom-order`,
    auth.session!.user.id,
  )
  if (resource.loading)
    return (
      <p role="status" className="mt-6">
        Consultando encomenda…
      </p>
    )
  if (!resource.data)
    return resource.error?.code === 'CUSTOM_ORDER_NOT_FOUND' ? null : (
      <p className="notice mt-6" role="alert">
        {resource.error?.message}{' '}
        <button className="text-link" onClick={resource.refresh}>
          Tentar novamente
        </button>
      </p>
    )
  const order = resource.data
  return (
    <div className="notice mt-6">
      <p className="font-semibold">Proposta aprovada · Encomenda #{order.id}</p>
      <p className="mt-3 text-sm">
        {customOrderStatus[order.status] ?? order.status} · Total {currency(order.total)} · Sinal{' '}
        {currency(order.depositAmount)}
      </p>
      <a className="button mt-5" href={`#${admin ? 'admin/' : ''}custom-order/${order.id}`}>
        Acompanhar encomenda
      </a>
    </div>
  )
}

type Notice = { text: string; ok: boolean }

function InstallmentPayment({
  auth,
  order,
  onChanged,
}: {
  auth: Auth
  order: CustomOrder
  onChanged: (order: CustomOrder, notice?: Notice) => void
}) {
  const [method, setMethod] = useState<'PIX' | 'CARD'>('PIX')
  const [outcome, setOutcome] = useState<'APPROVED' | 'DECLINED'>('APPROVED')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  const [provider, setProvider] = useState<PaymentProvider | null>(null)
  const [providerFailed, setProviderFailed] = useState(false)
  const [providerRevision, setProviderRevision] = useState(0)
  const checked = useRef(false)
  const deposit = order.status === 'AWAITING_DEPOSIT'
  const amount = deposit ? order.depositAmount : order.balanceAmount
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
    if (provider === 'MERCADO_PAGO' && !checked.current) {
      checked.current = true
      void sync(true)
    }
  })
  async function run(action: (session: NonNullable<Auth['session']>) => Promise<void>) {
    if (!auth.session || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      await action(auth.session)
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível falar com o Mercado Pago.')
      if (error instanceof OrderError) {
        if (error.status === 401) void auth.refresh()
        if (error.code === 'CUSTOM_ORDER_NOT_PAYABLE')
          orderRequest<CustomOrder>(`/api/custom-orders/${order.id}`)
            .then((next) => onChanged(next, { ok: false, text: error.message }))
            .catch(() => setError(error.message))
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  function checkout() {
    return run(async (session) => {
      const result = await orderRequest<{ checkoutUrl: string }>(
        `/api/custom-orders/${order.id}/payments/checkout`,
        postOptions(session.csrfToken),
      )
      window.location.assign(result.checkoutUrl)
    })
  }
  function sync(quiet: boolean) {
    return run(async (session) => {
      const updated = await orderRequest<CustomOrder>(
        `/api/custom-orders/${order.id}/payments/sync`,
        postOptions(session.csrfToken),
      )
      if (updated.status !== order.status)
        onChanged(updated, {
          ok: true,
          text: deposit
            ? 'Sinal aprovado pelo Mercado Pago. A produção da sua peça começou.'
            : 'Saldo aprovado pelo Mercado Pago. Sua encomenda está liberada.',
        })
      else
        onChanged(
          updated,
          quiet
            ? undefined
            : {
                ok: false,
                text: 'Ainda não recebemos a aprovação do Mercado Pago. Se você pagou com Pix, aguarde alguns instantes e atualize de novo.',
              },
        )
    })
  }
  async function pay(event: FormEvent) {
    event.preventDefault()
    if (!auth.session || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    const session = auth.session
    try {
      const key = operationKey('payment', session.user.id, order.id)
      let result: CustomOrderPaymentSubmission
      try {
        result = await orderRequest<CustomOrderPaymentSubmission>(
          `/api/custom-orders/${order.id}/payments/simulate`,
          postOptions(session.csrfToken, { paymentMethod: method, outcome }, key),
        )
      } catch (error) {
        if (error instanceof OrderError && ['NETWORK_ERROR', 'PAYMENT_IDEMPOTENCY_CONFLICT'].includes(error.code))
          result = await orderRequest<CustomOrderPaymentSubmission>(
            `/api/custom-orders/${order.id}/payments/by-key/${key}`,
          )
        else throw error
      }
      clearOperationKey('payment', session.user.id, order.id)
      const approved = result.payment.status === 'APPROVED'
      onChanged(result.order, {
        ok: approved,
        text: approved
          ? result.payment.installment === 'DEPOSIT'
            ? 'Sinal aprovado. A produção da sua peça começou.'
            : 'Saldo aprovado. Sua encomenda está liberada.'
          : 'Pagamento simulado recusado. Nenhum valor foi cobrado.',
      })
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível simular o pagamento.')
      if (error instanceof OrderError) {
        if (error.status === 401) void auth.refresh()
        if (error.code === 'CUSTOM_ORDER_NOT_PAYABLE') {
          clearOperationKey('payment', session.user.id, order.id)
          orderRequest<CustomOrder>(`/api/custom-orders/${order.id}`)
            .then((next) => onChanged(next, { ok: false, text: error.message }))
            .catch(() => setError(error.message))
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  if (provider === 'MERCADO_PAGO')
    return (
      <section className="checkout-review mt-6" aria-labelledby="installment-title">
        <p className="eyebrow">Pagamento</p>
        <h2 id="installment-title" className="display-title mt-3 text-2xl">
          {deposit ? 'Pagar sinal com Mercado Pago' : 'Pagar saldo com Mercado Pago'}
        </h2>
        <p className="mt-4 text-sm leading-relaxed text-stone-600">
          {deposit
            ? 'A produção começa assim que o sinal for aprovado.'
            : 'Com o saldo aprovado, a encomenda fica liberada para retirada ou entrega.'}{' '}
          Você vai para a página do Mercado Pago para pagar com Pix ou cartão. Os dados do cartão ficam só com o Mercado
          Pago.
        </p>
        {error && (
          <p role="alert" className="form-error mt-5">
            {error}
          </p>
        )}
        <div className="mt-6 grid gap-4" aria-busy={busy}>
          <p className="text-sm">
            Valor {deposit ? 'do sinal' : 'do saldo'}: <strong>{currency(amount)}</strong>
          </p>
          <button className="button justify-self-start" disabled={busy} onClick={() => void checkout()}>
            {busy ? 'Aguarde…' : deposit ? 'Pagar sinal com Mercado Pago' : 'Pagar saldo com Mercado Pago'}
          </button>
          <button className="text-link justify-self-start py-2" disabled={busy} onClick={() => void sync(false)}>
            Já paguei, atualizar status
          </button>
        </div>
      </section>
    )
  if (provider !== 'SIMULATED')
    return (
      <section className="checkout-review mt-6" aria-labelledby="installment-title">
        <h2 id="installment-title" className="display-title text-2xl">
          {deposit ? 'Pagar sinal' : 'Pagar saldo'}
        </h2>
        {providerFailed ? (
          <div className="mt-4">
            <p className="text-sm text-stone-600">Não foi possível carregar a forma de pagamento.</p>
            <button className="text-link mt-3" onClick={() => setProviderRevision((value) => value + 1)}>
              Tentar novamente
            </button>
          </div>
        ) : (
          <p role="status" className="mt-4 text-sm">
            Carregando forma de pagamento…
          </p>
        )}
      </section>
    )
  return (
    <section className="checkout-review mt-6" aria-labelledby="installment-title">
      <p className="eyebrow">Ambiente de demonstração</p>
      <h2 id="installment-title" className="display-title mt-3 text-2xl">
        {deposit ? 'Pagar sinal' : 'Pagar saldo'}
      </h2>
      <p className="mt-4 text-sm leading-relaxed text-stone-600">
        {deposit
          ? 'A produção começa assim que o sinal for aprovado.'
          : 'Com o saldo aprovado, a encomenda fica liberada para retirada ou entrega.'}{' '}
        Nenhuma cobrança real será realizada.
      </p>
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      <form className="mt-6" onSubmit={(event) => void pay(event)}>
        <fieldset disabled={busy} className="grid gap-5 border-0 p-0 sm:grid-cols-2">
          <div className="filter-label">
            <label htmlFor="installment-method">Forma de pagamento</label>
            <select
              id="installment-method"
              className="field"
              value={method}
              onChange={(event) => setMethod(event.target.value as 'PIX' | 'CARD')}
            >
              <option value="PIX">Pix simulado</option>
              <option value="CARD">Cartão à vista simulado</option>
            </select>
          </div>
          <div className="filter-label">
            <label htmlFor="installment-outcome">Resultado da simulação</label>
            <select
              id="installment-outcome"
              className="field"
              value={outcome}
              onChange={(event) => setOutcome(event.target.value as 'APPROVED' | 'DECLINED')}
            >
              <option value="APPROVED">Aprovar pagamento</option>
              <option value="DECLINED">Recusar pagamento</option>
            </select>
          </div>
          <p className="text-sm sm:col-span-2">
            Valor {deposit ? 'do sinal' : 'do saldo'}: <strong>{currency(amount)}</strong>
          </p>
          <button className="button justify-self-start sm:col-span-2" type="submit">
            {busy ? 'Processando simulação…' : deposit ? 'Simular pagamento do sinal' : 'Simular pagamento do saldo'}
          </button>
        </fieldset>
      </form>
    </section>
  )
}

function TransitionForm({
  auth,
  order,
  onChanged,
}: {
  auth: Auth
  order: CustomOrder
  onChanged: (order: CustomOrder, notice?: Notice) => void
}) {
  const options = order.allowedTransitions ?? []
  const [selected, setSelected] = useState('')
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  const target = options.includes(selected) ? selected : (options[0] ?? '')
  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!auth.session || submitting.current) return
    if (!target || !reason.trim()) {
      setError('Informe o motivo da atualização.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    const session = auth.session
    try {
      const key = operationKey('transition', session.user.id, order.id)
      let result: CustomOrderTransition
      try {
        result = await orderRequest<CustomOrderTransition>(
          `/api/admin/custom-orders/${order.id}/transitions`,
          postOptions(session.csrfToken, { expectedStatus: order.status, newStatus: target, reason }, key),
        )
      } catch (error) {
        if (error instanceof OrderError && ['NETWORK_ERROR', 'TRANSITION_IDEMPOTENCY_CONFLICT'].includes(error.code))
          result = await orderRequest<CustomOrderTransition>(
            `/api/admin/custom-orders/${order.id}/transitions/by-key/${key}`,
          )
        else throw error
      }
      clearOperationKey('transition', session.user.id, order.id)
      setReason('')
      setSelected('')
      onChanged(result.order, { ok: true, text: 'Etapa registrada no histórico da encomenda.' })
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível registrar a etapa.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (
          ['CUSTOM_ORDER_STATUS_CHANGED', 'INVALID_CUSTOM_ORDER_TRANSITION', 'CUSTOM_ORDER_PAYMENT_REQUIRED'].includes(
            error.code,
          )
        ) {
          clearOperationKey('transition', session.user.id, order.id)
          setReason('')
          orderRequest<CustomOrder>(`/api/admin/custom-orders/${order.id}`)
            .then((next) => onChanged(next, { ok: false, text: error.message }))
            .catch(() => {})
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  const waiting: Record<string, string> = {
    AWAITING_DEPOSIT: 'Aguardando o pagamento simulado do sinal pelo cliente.',
    AWAITING_BALANCE: 'Aguardando o pagamento simulado do saldo pelo cliente.',
  }
  return (
    <section className="admin-card mt-6" aria-labelledby="custom-order-operation">
      <h2 id="custom-order-operation" className="display-title text-2xl">
        Operação da encomenda
      </h2>
      {error && (
        <p role="alert" className="form-error mt-5">
          {error}
        </p>
      )}
      {options.length ? (
        <form className="mt-5" onSubmit={(event) => void submit(event)}>
          <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
            <div className="filter-label">
              <label htmlFor="custom-order-next">Próxima etapa</label>
              <select
                id="custom-order-next"
                className="field"
                value={target}
                onChange={(event) => setSelected(event.target.value)}
              >
                {options.map((status) => (
                  <option value={status} key={status}>
                    {customOrderStatus[status] ?? status}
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
                placeholder="Ex.: produção concluída e peça conferida"
              />
            </label>
            <button type="submit" className="button justify-self-start">
              {busy ? 'Registrando…' : 'Registrar etapa'}
            </button>
          </fieldset>
        </form>
      ) : (
        <p className="mt-5 text-sm text-stone-600">
          {waiting[order.status] ?? 'Esta encomenda não possui avanço operacional disponível.'}
        </p>
      )}
    </section>
  )
}

function CancelBeforeDeposit({
  auth,
  order,
  onChanged,
}: {
  auth: Auth
  order: CustomOrder
  onChanged: (order: CustomOrder, notice?: Notice) => void
}) {
  const [busy, setBusy] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const [error, setError] = useState('')
  const submitting = useRef(false)
  async function cancel() {
    if (!auth.session || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      onChanged(
        await orderRequest<CustomOrder>(`/api/custom-orders/${order.id}/cancel`, postOptions(auth.session.csrfToken)),
        { ok: true, text: 'Encomenda cancelada. Nenhum valor foi cobrado.' },
      )
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível cancelar a encomenda.')
      if (error instanceof OrderError && error.status === 401) void auth.refresh()
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <section className="mt-6" aria-label="Cancelamento da encomenda">
      {error && (
        <p role="alert" className="form-error mt-3">
          {error}
        </p>
      )}
      {confirming ? (
        <div className="notice mt-3">
          <p>Cancelar a encomenda #{order.id}? A proposta aprovada não poderá ser reaproveitada.</p>
          <div className="mt-4 flex flex-wrap gap-5">
            <button className="button" disabled={busy} onClick={() => void cancel()}>
              {busy ? 'Cancelando…' : 'Confirmar cancelamento'}
            </button>
            <button className="text-link py-3" disabled={busy} onClick={() => setConfirming(false)}>
              Manter encomenda
            </button>
          </div>
        </div>
      ) : (
        <button className="text-link py-3" onClick={() => setConfirming(true)}>
          Cancelar encomenda antes do sinal
        </button>
      )}
    </section>
  )
}

function OrderDetails({ auth, id, admin }: { auth: Auth; id: string; admin: boolean }) {
  const resource = useOrderData<CustomOrder>(`/api/${admin ? 'admin/' : ''}custom-orders/${id}`, auth.session!.user.id)
  const [notice, setNotice] = useState<Notice | null>(null)
  const changed = (next: CustomOrder, message?: Notice) => {
    setNotice(message ?? null)
    resource.replace(next)
  }
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  if (resource.loading)
    return (
      <p role="status" className="mt-8">
        Consultando encomenda…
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
  const order = resource.data
  return (
    <>
      <section className="checkout-review mt-6" aria-label="Dados da encomenda">
        <p className="order-state">{customOrderStatus[order.status] ?? order.status}</p>
        <dl className="account-data mt-6">
          {order.customer && (
            <>
              <div>
                <dt>Cliente</dt>
                <dd>{order.customer.name}</dd>
              </div>
              <div>
                <dt>Email</dt>
                <dd className="break-words">{order.customer.email}</dd>
              </div>
            </>
          )}
          <div>
            <dt>Peça</dt>
            <dd>{pieceNames[order.productType] ?? order.productType}</dd>
          </div>
          <div>
            <dt>Orçamento</dt>
            <dd>
              <a className="text-link" href={`#${admin ? 'admin/' : ''}quote/${order.quoteId}`}>
                #{order.quoteId} · Versão {order.revisionNumber}
              </a>
            </dd>
          </div>
          <div>
            <dt>Recebimento</dt>
            <dd>
              {order.fulfillmentMethod === 'PICKUP'
                ? 'Retirada na loja'
                : `Entrega · ${zoneNames[order.deliveryZone!]}`}
            </dd>
          </div>
          <div>
            <dt>Destinatário</dt>
            <dd className="break-words">{order.recipientName}</dd>
          </div>
          {order.deliveryAddress && (
            <div>
              <dt>Endereço</dt>
              <dd className="whitespace-pre-wrap break-words">{order.deliveryAddress}</dd>
            </div>
          )}
          <div>
            <dt>Aprovada em</dt>
            <dd>{orderDate(order.createdAt)}</dd>
          </div>
        </dl>
        <p className="mt-6 font-semibold">Especificações aprovadas</p>
        <p className="mt-3 whitespace-pre-wrap break-words text-sm leading-relaxed">{order.specifications}</p>
        <Amounts value={order} />
        <p className="mt-5 text-sm leading-relaxed text-stone-600">
          Produção de {order.productionDays} dias úteis, iniciada após a confirmação do sinal. O saldo é pago antes da
          retirada ou entrega. Encomendas não utilizam o estoque de peças prontas.
        </p>
        {order.productionStartedAt && order.expectedReadyDate && (
          <p className="notice mt-5">
            Produção iniciada em {orderDate(order.productionStartedAt)}. Previsão de conclusão:{' '}
            {readyDate(order.expectedReadyDate)}.
          </p>
        )}
      </section>
      {!admin &&
        (order.status === 'AWAITING_DEPOSIT' || (order.status === 'AWAITING_BALANCE' && order.balanceAmount > 0)) && (
          <InstallmentPayment key={order.status} auth={auth} order={order} onChanged={changed} />
        )}
      {!admin && order.status === 'AWAITING_DEPOSIT' && (
        <CancelBeforeDeposit key={`cancel-${order.status}`} auth={auth} order={order} onChanged={changed} />
      )}
      {!admin && !['AWAITING_DEPOSIT', 'CANCELLED'].includes(order.status) && (
        <a className="text-link mt-6 inline-block py-3" href={`#support/new/custom-order/${order.id}`}>
          Precisa de ajuda com esta encomenda? Abrir solicitação →
        </a>
      )}
      {notice && (
        <p role="status" className={notice.ok ? 'form-success mt-6' : 'form-warning mt-6'}>
          {notice.text}
        </p>
      )}
      {admin && <TransitionForm key={order.status} auth={auth} order={order} onChanged={changed} />}
      <section className="mt-8" aria-labelledby="custom-order-payments">
        <h2 id="custom-order-payments" className="display-title text-2xl">
          Pagamentos
        </h2>
        {order.payments.length ? (
          <ul className="mt-4">
            {order.payments.map((payment, index) => (
              <li key={payment.id} className="payment-attempt">
                <div>
                  <strong className="text-sm">
                    {payment.installment === 'DEPOSIT' ? 'Sinal' : 'Saldo'} ·{' '}
                    {payment.status === 'APPROVED' ? 'Aprovado' : 'Recusado'} · {paymentMethodLabel(payment)}
                  </strong>
                  <p className="mt-2 text-xs text-stone-600">
                    Tentativa {order.payments.length - index} · {orderDate(payment.createdAt)}
                  </p>
                </div>
                <span className="text-sm">{currency(payment.amount)}</span>
              </li>
            ))}
          </ul>
        ) : (
          <p className="mt-4 text-sm text-stone-600">Nenhuma tentativa de pagamento registrada.</p>
        )}
      </section>
      <RefundList refunds={order.refunds ?? []} />
      <section className="mt-8" aria-labelledby="custom-order-history">
        <h2 id="custom-order-history" className="display-title text-2xl">
          Histórico
        </h2>
        <ol className="mt-4 grid gap-3">
          {order.history.map((entry, index) => (
            <li key={index} className="admin-card">
              <p className="font-semibold">
                {entry.previousStatus ? `${customOrderStatus[entry.previousStatus] ?? entry.previousStatus} → ` : ''}
                {customOrderStatus[entry.newStatus] ?? entry.newStatus}
              </p>
              <p className="mt-2 text-sm">{entry.reason}</p>
              <p className="mt-2 text-xs text-stone-600">
                {orderDate(entry.createdAt)}
                {admin && entry.performedBy ? ` · ${entry.performedBy}` : ''}
              </p>
            </li>
          ))}
        </ol>
      </section>
      <button className="text-link mt-6 py-3" onClick={resource.refresh}>
        Atualizar encomenda
      </button>
    </>
  )
}

function OrderList({ auth, admin }: { auth: Auth; admin: boolean }) {
  const [status, setStatus] = useState('')
  const [applied, setApplied] = useState('')
  const [page, setPage] = useState(1)
  const params = new URLSearchParams({ page: String(page) })
  if (admin && applied) params.set('status', applied)
  const resource = useOrderData<CustomOrderPage>(
    `/api/${admin ? 'admin/' : ''}custom-orders?${params}`,
    auth.session!.user.id,
  )
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  return (
    <>
      {admin && (
        <form
          className="filter-panel mt-8 flex flex-wrap items-end gap-5"
          onSubmit={(event) => {
            event.preventDefault()
            setApplied(status)
            setPage(1)
          }}
        >
          <label className="filter-label">
            Situação da encomenda
            <select className="field" value={status} onChange={(event) => setStatus(event.target.value)}>
              <option value="">Todas as situações</option>
              {Object.entries(customOrderStatus).map(([value, name]) => (
                <option key={value} value={value}>
                  {name}
                </option>
              ))}
            </select>
          </label>
          <button className="button" type="submit">
            Filtrar encomendas
          </button>
        </form>
      )}
      {resource.loading ? (
        <p role="status" className="mt-8">
          Consultando encomendas…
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
                {resource.data.items.map((order) => (
                  <li key={order.id}>
                    <a href={`#${admin ? 'admin/' : ''}custom-order/${order.id}`}>
                      <p className="eyebrow">{customOrderStatus[order.status] ?? order.status}</p>
                      <h2 className="display-title mt-3 text-2xl">Encomenda #{order.id}</h2>
                      <p className="mt-3 text-sm">
                        {pieceNames[order.productType] ?? order.productType} · Orçamento #{order.quoteId} · Total{' '}
                        {currency(order.total)} · Sinal {currency(order.depositAmount)}
                      </p>
                      {order.customer && (
                        <p className="mt-3 break-words text-sm text-stone-600">
                          {order.customer.name} · {order.customer.email}
                        </p>
                      )}
                      <p className="mt-3 text-xs text-stone-600">
                        {orderDate(order.createdAt)} · Consultar encomenda →
                      </p>
                    </a>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice mt-8">
                {admin
                  ? 'Nenhuma encomenda encontrada.'
                  : 'Você ainda não possui encomendas. Elas são criadas ao aprovar uma proposta de orçamento.'}
              </p>
            )}
            <nav aria-label="Paginação de encomendas" className="mt-8 flex items-center justify-center gap-6">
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

export default function CustomOrders({ auth, id, admin = false }: { auth: Auth; id?: string; admin?: boolean }) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id, admin])
  return (
    <main className="shell py-10 md:py-16">
      <a
        className="text-link"
        href={id ? (admin ? '#admin/custom-orders' : '#custom-orders') : admin ? '#admin/orders' : '#account'}
      >
        {id ? '← Encomendas' : admin ? '← Administração de pedidos' : '← Minha conta'}
      </a>
      <p className="eyebrow mt-8">{admin ? 'Administração · Personalização' : 'Peças sob encomenda'}</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {id ? `Encomenda #${id}` : admin ? 'Encomendas da loja' : 'Minhas encomendas'}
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
          <p>Entre na sua conta para acompanhar suas encomendas.</p>
          <a className="button mt-5" href="#login">
            Entrar na conta
          </a>
        </div>
      ) : admin && auth.session.user.role !== 'ADMIN' ? (
        <p className="notice mt-8" role="alert">
          Acesso restrito à administração.
        </p>
      ) : id ? (
        <OrderDetails key={`${auth.session.user.id}-${id}-${admin}`} auth={auth} id={id} admin={admin} />
      ) : (
        <OrderList key={`${auth.session.user.id}-${admin}`} auth={auth} admin={admin} />
      )}
    </main>
  )
}
