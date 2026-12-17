import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { currency, dimension, useApi } from './api'
import type { Auth } from './auth'
import { EmailNotice } from './EmailConfirmation'
import { useStoreInfo } from './store'
import type { Cart } from './cart'
import { clearConfirmationKey, confirmationKey, OrderError, orderRequest, postOptions } from './orders'
import type { CheckoutRequest, DeliveryOptions, Order, Review } from './orders'

export function AccountGate({ auth, checkout = false }: { auth: Auth; checkout?: boolean }) {
  if (auth.status === 'checking')
    return (
      <p role="status" className="notice mt-8">
        Verificando sua sessão…
      </p>
    )
  if (auth.status === 'error')
    return (
      <section className="notice mt-8">
        <p role="alert">Não foi possível consultar sua sessão.</p>
        <button className="button mt-5" onClick={() => void auth.refresh()}>
          Tentar novamente
        </button>
      </section>
    )
  return (
    <section className="notice mt-8">
      <h2 className="display-title text-2xl">Entre para continuar</h2>
      <p className="mt-3 text-sm text-stone-600">
        {checkout
          ? 'Seu carrinho está salvo. Entre ou crie uma conta para revisar o pedido.'
          : 'Consulte os pedidos da sua conta.'}
      </p>
      <a className="button mt-5" href={checkout ? '#login/checkout' : '#login'}>
        Entrar na conta
      </a>
      {checkout && (
        <a className="text-link ml-5" href="#register/checkout">
          Criar conta
        </a>
      )}
    </section>
  )
}

export default function Checkout({ auth, cart }: { auth: Auth; cart: Cart }) {
  const store = useStoreInfo()
  const [recipientName, setRecipientName] = useState(auth.session?.user.name ?? '')
  const [method, setMethod] = useState<'PICKUP' | 'DELIVERY'>('PICKUP')
  const [zone, setZone] = useState<'CENTRAL' | 'NEIGHBORHOODS'>('CENTRAL')
  const [address, setAddress] = useState('')
  const [review, setReview] = useState<{ value: Review; request: CheckoutRequest } | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)
  const options = useApi<DeliveryOptions>('/api/checkout/options', revision)
  const title = useRef<HTMLHeadingElement>(null)
  const generation = useRef(0)
  const submitting = useRef(false)
  const mounted = useRef(true)
  const signature = JSON.stringify(cart.items)
  const userId = auth.session?.user.id
  useEffect(() => {
    mounted.current = true
    title.current?.focus()
    window.scrollTo(0, 0)
    return () => {
      mounted.current = false
      generation.current++
    }
  }, [])
  useEffect(() => {
    generation.current++
    setReview(null)
  }, [signature, userId])
  useEffect(() => {
    setRecipientName(auth.session?.user.name ?? '')
  }, [userId])
  function edit() {
    generation.current++
    setReview(null)
    setError('')
  }
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!auth.session || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    setReview(null)
    const current = ++generation.current
    const request: CheckoutRequest = {
      items: cart.items.map((item) => ({ variantId: item.variantId, quantity: item.quantity })),
      fulfillmentMethod: method,
      recipientName,
      deliveryZone: method === 'DELIVERY' ? zone : null,
      deliveryAddress: method === 'DELIVERY' ? address : null,
    }
    try {
      const value = await orderRequest<Review>('/api/checkout/review', postOptions(auth.session.csrfToken, request))
      if (mounted.current && current === generation.current) setReview({ value, request })
    } catch (error) {
      if (mounted.current && current === generation.current)
        setError(error instanceof Error ? error.message : 'Falha ao revisar o pedido.')
      if (error instanceof OrderError && error.status === 401) void auth.refresh()
    } finally {
      submitting.current = false
      if (mounted.current) setBusy(false)
    }
  }
  async function confirm() {
    if (!review || !auth.session || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    const session = auth.session
    try {
      const key = confirmationKey(session.user.id)
      let order: Order
      try {
        order = await orderRequest<Order>(
          '/api/orders',
          postOptions(session.csrfToken, { ...review.request, reviewHash: review.value.reviewHash }, key),
        )
      } catch (error) {
        if (error instanceof OrderError && (error.code === 'IDEMPOTENCY_CONFLICT' || error.code === 'NETWORK_ERROR'))
          order = await orderRequest<Order>(`/api/orders/by-key/${key}`)
        else throw error
      }
      clearConfirmationKey(session.user.id)
      cart.consume(order.items)
      if (mounted.current) window.location.hash = `order/${order.id}`
    } catch (error) {
      if (mounted.current) {
        setError(error instanceof Error ? error.message : 'Não foi possível confirmar o pedido.')
        if (
          error instanceof OrderError &&
          ['CHECKOUT_CHANGED', 'INSUFFICIENT_STOCK', 'ITEM_UNAVAILABLE'].includes(error.code)
        )
          setReview(null)
      }
      if (error instanceof OrderError && error.status === 401) void auth.refresh()
    } finally {
      submitting.current = false
      if (mounted.current) setBusy(false)
    }
  }
  return (
    <main className="shell py-10 md:py-16">
      <a href="#cart" className="text-link">
        ← Voltar ao carrinho
      </a>
      <p className="eyebrow mt-8">Sua próxima história</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        Revisar pedido
      </h1>
      {store.data?.demo && (
        <p className="mt-4 text-sm text-stone-600">Ambiente de demonstração. Nenhuma cobrança real será realizada.</p>
      )}
      {error && (
        <p role="alert" className="form-error mt-6">
          {error}
        </p>
      )}
      {auth.status !== 'authenticated' ? (
        <AccountGate auth={auth} checkout />
      ) : auth.session.user.emailVerified === false ? (
        <EmailNotice auth={auth} action="fechar o pedido" />
      ) : cart.items.length === 0 ? (
        <section className="notice mt-8">
          <p>Adicione uma peça ao carrinho para continuar.</p>
          <a className="button mt-5" href="#catalog">
            Explorar coleção
          </a>
        </section>
      ) : (
        <>
          <form className="checkout-form mt-8" onSubmit={(event) => void submit(event)}>
            <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
              <legend className="display-title mb-6 text-2xl">Como você quer receber?</legend>
              <label className="filter-label">
                Nome do destinatário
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
                <label htmlFor="checkout-method">Recebimento</label>
                <select
                  id="checkout-method"
                  className="field"
                  value={method}
                  onChange={(event) => {
                    edit()
                    setMethod(event.target.value as 'PICKUP' | 'DELIVERY')
                  }}
                >
                  <option value="PICKUP">Retirada na loja — grátis</option>
                  <option value="DELIVERY">Entrega local</option>
                </select>
              </div>
              {method === 'PICKUP' ? (
                <p className="text-sm leading-relaxed text-stone-600">
                  Retirada gratuita após o pedido estar pronto. Preparação prevista: 1 dia útil após a aprovação do
                  pagamento.
                </p>
              ) : (
                <>
                  <div className="filter-label">
                    <label htmlFor="checkout-zone">Zona de entrega</label>
                    <select
                      id="checkout-zone"
                      className="field"
                      value={zone}
                      onChange={(event) => {
                        edit()
                        setZone(event.target.value as 'CENTRAL' | 'NEIGHBORHOODS')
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
                  <p className="text-sm leading-relaxed text-stone-600">
                    Entrega local: Centro em 1 dia útil e Bairros em 2 dias úteis após a preparação. Fora dessas zonas,
                    selecione retirada.
                  </p>
                </>
              )}
              <button className="button justify-self-start" type="submit">
                {busy ? 'Conferindo…' : 'Revisar preços e disponibilidade'}
              </button>
            </fieldset>
          </form>
          {review && (
            <section className="checkout-review mt-8" aria-label="Revisão do pedido">
              <h2 className="display-title text-2xl">Confira suas escolhas</h2>
              <ul className="mt-6">
                {review.value.items.map((item) => (
                  <li className="review-line" key={item.variantId}>
                    <div>
                      <p className="font-semibold">{item.productName}</p>
                      <p className="mt-2 text-sm text-stone-600">
                        {dimension(item.widthCm)} × {dimension(item.heightCm)} cm · {item.finish} · Medidas{' '}
                        {item.measurementReference === 'INTERNAL' ? 'internas' : 'externas'}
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
                  <dd>{currency(review.value.subtotal)}</dd>
                </div>
                <div>
                  <dt>{review.value.fulfillmentMethod === 'PICKUP' ? 'Retirada' : 'Entrega'}</dt>
                  <dd>{currency(review.value.shippingFee)}</dd>
                </div>
                <div className="order-grand-total">
                  <dt>Total do pedido</dt>
                  <dd>{currency(review.value.total)}</dd>
                </div>
              </dl>
              <p className="mt-5 text-sm leading-relaxed text-stone-600">
                Ao confirmar, os itens serão reservados por 30 minutos e o pedido ficará aguardando pagamento. Nenhum
                valor será cobrado nesta etapa.
              </p>
              <p className="mt-3 text-sm leading-relaxed text-stone-600">
                Você pode desistir da compra em até 7 dias depois de receber o pedido. Veja a{' '}
                <a className="inline-link" href="#trocas">
                  política de trocas e devoluções
                </a>
                .
              </p>
              <button className="button mt-6" disabled={busy} onClick={() => void confirm()}>
                {busy ? 'Confirmando…' : 'Confirmar pedido e reservar itens'}
              </button>
            </section>
          )}
          {options.error && (
            <p className="mt-5 text-sm text-stone-600">
              As taxas serão conferidas na revisão.{' '}
              <button className="text-link" onClick={() => setRevision((value) => value + 1)}>
                Consultar taxas novamente
              </button>
            </p>
          )}
        </>
      )}
    </main>
  )
}
