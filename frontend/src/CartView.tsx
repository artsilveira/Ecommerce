import { useEffect, useRef, useState } from 'react'
import { currency, dimension } from './api'
import { MAX_QUANTITY, currencyCents, toCents, useCartProducts } from './cart'
import type { Cart } from './cart'

export function QuantityInput({
  quantity,
  max,
  label,
  onChange,
}: {
  quantity: number
  max: number
  label: string
  onChange: (value: number) => void
}) {
  const [draft, setDraft] = useState(String(quantity))
  const [error, setError] = useState('')
  const limit = Math.min(MAX_QUANTITY, max)
  const id = `quantity-${label.replace(/[^a-zA-Z0-9-]/g, '-')}`
  useEffect(() => {
    setDraft(String(quantity))
    setError('')
  }, [quantity, max])
  function commit() {
    const value = Number(draft)
    if (!draft.trim() || !Number.isInteger(value) || value < 1 || value > limit) {
      setError(`Informe uma quantidade inteira de 1 a ${limit}.`)
      setDraft(String(quantity))
      return
    }
    setError('')
    onChange(value)
  }
  return (
    <div>
      <div className="quantity-control">
        <button
          type="button"
          aria-label={`Diminuir quantidade de ${label}`}
          disabled={quantity <= 1 || max === 0}
          onClick={() => onChange(Math.min(quantity - 1, limit))}
        >
          −
        </button>
        <label className="sr-only" htmlFor={id}>
          Quantidade de {label}
        </label>
        <input
          id={id}
          type="number"
          inputMode="numeric"
          min="1"
          max={limit}
          step="1"
          value={draft}
          disabled={max === 0}
          aria-invalid={Boolean(error)}
          aria-describedby={error ? `${id}-error` : undefined}
          onChange={(event) => setDraft(event.target.value)}
          onBlur={commit}
          onKeyDown={(event) => {
            if (event.key === 'Enter') {
              event.preventDefault()
              event.currentTarget.blur()
            }
          }}
        />
        <button
          type="button"
          aria-label={`Aumentar quantidade de ${label}`}
          disabled={quantity >= limit}
          onClick={() => onChange(quantity + 1)}
        >
          +
        </button>
      </div>
      {error && (
        <p id={`${id}-error`} role="alert" className="mt-2 text-xs text-red-900">
          {error}
        </p>
      )}
    </div>
  )
}

export default function CartView({ cart }: { cart: Cart }) {
  const { products, loading, refresh } = useCartProducts(cart.items)
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
    cart.clearMessage()
  }, [])
  const lines = cart.items.map((item) => {
    const result = products[item.productId]
    const product = result?.product
    const variant = product?.variants.find((variant) => variant.id === item.variantId)
    const subtotalCents = variant ? toCents(variant.price) * BigInt(item.quantity) : null
    return { item, result, product, variant, subtotalCents }
  })
  const canTotal = !loading && lines.every((line) => line.variant && !line.result?.error)
  const subtotalCents = lines.reduce((sum, line) => sum + (line.subtotalCents ?? 0n), 0n)
  const hasIssues = lines.some((line) => !line.variant || line.item.quantity > (line.variant?.availableQuantity ?? 0))
  const hasError = lines.some((line) => line.result?.error)
  return (
    <main className="shell py-10 md:py-16">
      <p className="eyebrow">Suas escolhas</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        Meu carrinho
      </h1>
      <p className="mt-4 text-sm text-stone-600">
        O carrinho não reserva estoque. Preço e disponibilidade serão confirmados na compra.
      </p>
      {cart.storageWarning && (
        <p role="alert" className="form-error mt-5">
          {cart.storageWarning}
        </p>
      )}
      <p role="status" className="mt-4 text-sm text-stone-700">
        {cart.message}
      </p>
      {cart.items.length === 0 ? (
        <section className="notice mt-8">
          <h2 className="display-title text-2xl">Seu carrinho está vazio</h2>
          <p className="mt-3 text-sm text-stone-600">Encontre a peça que vai fazer parte da sua história.</p>
          <a href="#catalog" className="button mt-6">
            Explorar a coleção
          </a>
        </section>
      ) : (
        <div className="cart-layout mt-8">
          <section aria-label="Itens do carrinho" aria-busy={loading}>
            {loading && (
              <p role="status" className="notice mb-5">
                Conferindo preços e disponibilidade…
              </p>
            )}
            {hasError && !loading && (
              <p role="alert" className="form-error mb-5">
                Não foi possível conferir alguns produtos. Seus itens foram mantidos. Tente atualizar o carrinho.
              </p>
            )}
            <ul className="cart-lines">
              {lines.map(({ item, result, product, variant, subtotalCents }) => (
                <li key={item.variantId} className="cart-line">
                  <div className="flex items-start justify-between gap-5">
                    <div>
                      <a href={`#product/${item.productId}`} className="display-title text-xl text-link">
                        {product?.name ?? `Produto #${item.productId}`}
                      </a>
                      {variant && (
                        <>
                          <p className="mt-3 text-sm text-stone-600">
                            {dimension(variant.widthCm)} × {dimension(variant.heightCm)} cm · {variant.finish}
                          </p>
                          <p className="mt-2 text-xs text-stone-600">
                            SKU: {variant.sku} · Medidas{' '}
                            {variant.measurementReference === 'INTERNAL' ? 'internas' : 'externas'}
                          </p>
                        </>
                      )}
                    </div>
                    <button
                      className="text-link shrink-0 py-1"
                      aria-label={`Remover ${variant?.sku ?? `variação ${item.variantId}`}`}
                      onClick={() => cart.remove(item.variantId)}
                    >
                      Remover
                    </button>
                  </div>
                  {!loading && !variant && !result?.error && (
                    <p role="alert" className="form-error mt-4">
                      Este produto ou variação não está mais disponível. Remova o item para continuar.
                    </p>
                  )}
                  {!loading && variant && (
                    <>
                      <div className="mt-6 flex flex-wrap items-center justify-between gap-5">
                        <div>
                          <p className="mb-2 text-xs text-stone-600">{currency(variant.price)} por unidade</p>
                          <QuantityInput
                            quantity={item.quantity}
                            max={variant.availableQuantity}
                            label={variant.sku}
                            onChange={(quantity) => cart.update(item.variantId, quantity, variant.availableQuantity)}
                          />
                        </div>
                        <p className="text-lg font-semibold" aria-label={`Subtotal de ${variant.sku}`}>
                          {currencyCents(subtotalCents ?? 0n)}
                        </p>
                      </div>
                      {item.quantity > variant.availableQuantity && (
                        <p role="alert" className="form-error mt-4">
                          {variant.availableQuantity === 0
                            ? 'Esta variação está esgotada. Remova o item ou escolha outra variação.'
                            : `Há apenas ${variant.availableQuantity} ${variant.availableQuantity === 1 ? 'unidade disponível' : 'unidades disponíveis'}. Ajuste a quantidade para continuar.`}
                        </p>
                      )}
                    </>
                  )}
                </li>
              ))}
            </ul>
            <div className="mt-6 flex flex-wrap justify-between gap-5">
              <a href="#catalog" className="text-link py-2">
                ← Continuar comprando
              </a>
              <button className="text-link py-2" disabled={loading} onClick={refresh}>
                Atualizar preços e estoque
              </button>
            </div>
          </section>
          <aside className="cart-summary" aria-label="Resumo do carrinho">
            <p className="eyebrow">Resumo</p>
            <h2 className="display-title mt-3 text-2xl">Seus próximos detalhes</h2>
            <div className="mt-6 flex justify-between gap-5 border-y border-stone-300 py-5">
              <span className="text-sm">
                {cart.count} {cart.count === 1 ? 'peça' : 'peças'}
              </span>
              <strong aria-label="Subtotal dos produtos">
                {canTotal ? currencyCents(subtotalCents) : 'A conferir'}
              </strong>
            </div>
            <p className="mt-5 text-xs leading-relaxed text-stone-600">Subtotal dos produtos. Frete não incluído.</p>
            {hasIssues && !loading && (
              <p className="mt-4 text-sm text-red-900">Revise os itens sinalizados antes da compra.</p>
            )}
            {canTotal && !hasIssues ? (
              <a href="#checkout" className="button mt-6 w-full">
                Ir para o checkout
              </a>
            ) : (
              <p className="mt-6 text-sm text-stone-600">Confira os itens para continuar.</p>
            )}
            <a href="#catalog" className="text-link mt-5 inline-block">
              Explorar mais peças
            </a>
          </aside>
        </div>
      )}
    </main>
  )
}
