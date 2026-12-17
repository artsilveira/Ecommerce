import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { currency, dimension, useApi } from './api'
import type { Category, ProductDetail, ProductPage, ProductSummary } from './api'
import Account from './Account'
import PasswordReset from './PasswordReset'
import { useAuth } from './auth'
import { MAX_QUANTITY, useCart } from './cart'
import type { Cart } from './cart'
import CartView, { QuantityInput } from './CartView'
import Checkout from './Checkout'
import AdminOrderPanel from './AdminOrderPanel'
import InventoryPanel from './InventoryPanel'
import CatalogAdmin from './CatalogAdmin'
import CounterSalePanel from './CounterSalePanel'
import PaymentAlerts from './PaymentAlerts'
import Quotes from './QuotePages'
import Orders from './OrderPages'
import CustomOrders from './CustomOrderPages'
import Support from './SupportPages'
import { About, Faq, Privacy, Returns, StoreFooter } from './StorePages'
import { useStoreInfo } from './store'
import ConfirmEmail from './EmailConfirmation'

const emptyFilters = { q: '', category: '', sort: 'id', minPrice: '', maxPrice: '' }
type Filters = typeof emptyFilters

function FrameArt({ kind = 'molduras' }: { kind?: string }) {
  return (
    <div
      className={`frame-art art-${kind}`}
      role="img"
      aria-label="Ilustração decorativa de uma peça emoldurada; não representa uma fotografia do produto"
    >
      <div className="art-frame">
        <div className="art-paper">
          <span className="art-shape" />
          <span className="art-line" />
          <span className="art-caption">CASA / COLLECTION</span>
        </div>
      </div>
    </div>
  )
}

function ProductCard({ product }: { product: ProductSummary }) {
  return (
    <a className="product-card group" href={`#product/${product.id}`}>
      <div className="relative overflow-hidden">
        <FrameArt kind={product.category.slug} />
        {product.featured && <span className="product-badge">Seleção da casa</span>}
        <span className="view-product">Conhecer a peça ↗</span>
      </div>
      <div className="pt-4">
        <p className="eyebrow">{product.category.name}</p>
        <h3 className="mt-2 text-lg leading-snug">{product.name}</h3>
        <div className="mt-3 flex flex-wrap items-end justify-between gap-2">
          <div>
            <span className="text-xs text-stone-600">A partir de</span>
            <p className="text-xl font-semibold">{currency(product.startingPrice)}</p>
          </div>
          <span className="text-xs text-stone-600">{product.available ? 'Disponível' : 'Esgotado'}</span>
        </div>
      </div>
    </a>
  )
}

function ProductView({ id, cart }: { id: string; cart: Cart }) {
  const [quantity, setQuantity] = useState(1)
  const [feedback, setFeedback] = useState('')
  const [revision, setRevision] = useState(0)
  const { data, loading, error } = useApi<ProductDetail>(`/api/products/${encodeURIComponent(id)}`, revision)
  const [selected, setSelected] = useState<number | null>(null)
  const [imageFailed, setImageFailed] = useState(false)
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [loading])
  if (loading)
    return (
      <main className="shell py-16" role="status">
        Carregando produto…
      </main>
    )
  if (error || !data)
    return (
      <main className="shell py-16">
        <a href="#catalog" className="text-link">
          ← Voltar ao catálogo
        </a>
        <p role="alert" className="my-6">
          {error}
        </p>
        <button className="button" onClick={() => setRevision((v) => v + 1)}>
          Tentar novamente
        </button>
      </main>
    )
  const variant = data.variants.find((item) => item.id === selected) ?? data.variants[0]
  return (
    <main className="shell py-8 md:py-14">
      <a href="#catalog" className="text-link">
        ← Voltar ao catálogo
      </a>
      <div className="mt-8 grid items-start gap-10 md:grid-cols-2 md:gap-16">
        <div>
          {data.images[0] && !imageFailed ? (
            <img
              className="detail-image"
              src={data.images[0].imageUrl}
              alt={data.images[0].altText || data.name}
              onError={() => setImageFailed(true)}
            />
          ) : (
            <>
              <FrameArt kind={data.category.slug} />
              <p className="mt-3 text-xs text-stone-600">
                Ilustração decorativa. Fotografia do produto ainda não cadastrada.
              </p>
            </>
          )}
        </div>
        <div>
          <p className="eyebrow">{data.category.name}</p>
          <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
            {data.name}
          </h1>
          <p className="mt-6 leading-relaxed text-stone-700">{data.description}</p>
          <p className="mt-4 text-sm">
            <strong>Material:</strong> {data.material}
          </p>
          <label htmlFor="variant" className="mt-8 block text-sm font-semibold">
            Medida e acabamento
          </label>
          <select
            id="variant"
            className="field mt-2 w-full"
            value={variant?.id ?? ''}
            onChange={(event) => {
              setSelected(Number(event.target.value))
              setQuantity(1)
              setFeedback('')
              cart.clearMessage()
            }}
          >
            {data.variants.map((item) => (
              <option key={item.id} value={item.id}>
                {dimension(item.widthCm)} × {dimension(item.heightCm)} cm — {item.finish}
              </option>
            ))}
          </select>
          {variant && (
            <div className="mt-6 border-y border-stone-300 py-6">
              <p className="text-3xl font-semibold">{currency(variant.price)}</p>
              <p className="mt-3 text-sm">
                {variant.availableQuantity > 0
                  ? `${variant.availableQuantity} unidades disponíveis`
                  : 'Variação esgotada'}
              </p>
              <p className="mt-3 text-sm text-stone-600">
                Medidas{' '}
                {variant.measurementReference === 'INTERNAL'
                  ? 'internas: área da imagem ou do espelho.'
                  : 'externas: dimensão total da peça.'}
              </p>
              <p className="mt-2 text-xs text-stone-600">SKU: {variant.sku}</p>
            </div>
          )}
          {variant && (
            <div className="mt-6">
              <QuantityInput
                quantity={quantity}
                max={Math.min(MAX_QUANTITY, variant.availableQuantity)}
                label="produto selecionado"
                onChange={setQuantity}
              />
              <button
                className="button mt-4 w-full"
                disabled={variant.availableQuantity === 0}
                onClick={() => {
                  const added = cart.add(data.id, variant.id, quantity, variant.availableQuantity)
                  setFeedback(
                    added
                      ? 'Adicionado ao carrinho.'
                      : 'Quantidade indisponível. Confira o estoque e os itens já adicionados ao carrinho.',
                  )
                }}
              >
                {variant.availableQuantity > 0 ? 'Adicionar ao carrinho' : 'Variação esgotada'}
              </button>
              <p role="status" className="mt-3 text-sm">
                {feedback && cart.message}
              </p>
              {feedback && (
                <a className="text-link mt-3 inline-block" href="#cart">
                  Ver meu carrinho →
                </a>
              )}
              {cart.storageWarning && (
                <p role="alert" className="form-error mt-4">
                  {cart.storageWarning}
                </p>
              )}
            </div>
          )}
        </div>
      </div>
    </main>
  )
}

function Catalog() {
  const [filters, setFilters] = useState<Filters>(emptyFilters)
  const [applied, setApplied] = useState<Filters>(emptyFilters)
  const [page, setPage] = useState(1)
  const [revision, setRevision] = useState(0)
  const categories = useApi<Category[]>('/api/categories', revision)
  const parameters = new URLSearchParams({ page: String(page), sort: applied.sort })
  for (const key of ['q', 'category', 'minPrice', 'maxPrice'] as const)
    if (applied[key].trim()) parameters.set(key, applied[key].trim())
  const products = useApi<ProductPage>(`/api/products?${parameters}`, revision)
  const heading = useRef<HTMLHeadingElement>(null)
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setApplied({ ...filters })
    setPage(1)
  }
  function chooseCategory(slug: string) {
    const next = { ...emptyFilters, category: slug }
    setFilters(next)
    setApplied(next)
    setPage(1)
    document.getElementById('catalog')?.scrollIntoView({ behavior: 'smooth' })
  }
  function changePage(next: number) {
    setPage(next)
    heading.current?.focus()
    document.getElementById('catalog')?.scrollIntoView()
  }
  return (
    <main>
      <section id="home" className="hero">
        <div className="shell grid items-center gap-8 py-12 md:grid-cols-2 md:py-20">
          <div className="hero-copy">
            <p className="eyebrow">Seus momentos, nossa arte.</p>
            <h1 className="display-title mt-5 text-5xl leading-[1.06] md:text-7xl">
              Uma nova moldura.
              <br />
              <em>Outro olhar.</em>
            </h1>
            <p className="mt-6 max-w-sm leading-relaxed text-stone-700">
              Peças que acolhem histórias e transformam os espaços. Encontre o acabamento que combina com o seu olhar.
            </p>
            <a className="button mt-8 inline-flex" href="#catalog">
              Explore a coleção <span aria-hidden="true">↗</span>
            </a>
            <p className="mt-8 text-xs tracking-widest text-stone-600 uppercase">Molduras · Quadros · Espelhos</p>
          </div>
          <div className="hero-gallery" aria-hidden="true">
            <FrameArt kind="quadros" />
            <div className="hero-small">
              <FrameArt kind="espelhos" />
            </div>
            <span className="gallery-note">
              Detalhes que fazem
              <br />
              parte da sua história.
            </span>
          </div>
        </div>
      </section>
      <section className="border-y border-stone-300 bg-[#fffcf7] py-5">
        <div className="shell grid gap-4 text-center text-xs tracking-wide sm:grid-cols-3">
          <p>ACABAMENTOS COM PERSONALIDADE</p>
          <p>MEDIDAS PARA CADA ESPAÇO</p>
          <p>CURADORIA CASA DAS MOLDURAS</p>
        </div>
      </section>
      <section className="shell py-12 md:py-16" aria-label="Categorias">
        <div className="mb-7 flex items-end justify-between gap-4">
          <h2 className="display-title text-3xl">O que faz a sua casa?</h2>
          <span className="hidden text-xs text-stone-600 sm:block">ENCONTRE A SUA PEÇA</span>
        </div>
        <div className="grid gap-4 sm:grid-cols-3">
          {(categories.data ?? []).map((category) => (
            <button className="category-tile" key={category.id} onClick={() => chooseCategory(category.slug)}>
              <span className="display-title text-2xl">{category.name}</span>
              <span aria-hidden="true">↗</span>
            </button>
          ))}
        </div>
        {categories.error && (
          <p role="alert" className="mt-4 text-sm">
            Não foi possível carregar as categorias.{' '}
            <button className="text-link" onClick={() => setRevision((v) => v + 1)}>
              Tentar novamente
            </button>
          </p>
        )}
      </section>
      <section id="catalog" className="shell pb-16 scroll-mt-6">
        <p className="eyebrow">Encontre o seu próximo detalhe</p>
        <h2 ref={heading} tabIndex={-1} className="display-title mt-3 text-4xl">
          Nossa coleção
        </h2>
        <form onSubmit={submit} className="filter-panel mt-8">
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-5">
            <label className="filter-label lg:col-span-2">
              Buscar produto
              <input
                className="field"
                type="search"
                maxLength={160}
                placeholder="O que você está procurando?"
                value={filters.q}
                onChange={(event) => setFilters({ ...filters, q: event.target.value })}
              />
            </label>
            <label className="filter-label">
              Categoria
              <select
                className="field"
                value={filters.category}
                onChange={(event) => setFilters({ ...filters, category: event.target.value })}
              >
                <option value="">Todas as categorias</option>
                {categories.data?.map((category) => (
                  <option key={category.id} value={category.slug}>
                    {category.name}
                  </option>
                ))}
              </select>
            </label>
            <label className="filter-label">
              Preço mínimo (R$)
              <input
                className="field"
                type="number"
                min="0"
                max="9999999999.99"
                step="0.01"
                placeholder="0,00"
                value={filters.minPrice}
                onChange={(event) => setFilters({ ...filters, minPrice: event.target.value })}
              />
            </label>
            <label className="filter-label">
              Preço máximo (R$)
              <input
                className="field"
                type="number"
                min={filters.minPrice || '0'}
                max="9999999999.99"
                step="0.01"
                placeholder="Sem limite"
                value={filters.maxPrice}
                onChange={(event) => setFilters({ ...filters, maxPrice: event.target.value })}
              />
            </label>
          </div>
          <div className="mt-4 flex flex-wrap items-end justify-between gap-4">
            <label className="filter-label">
              Ordenar por
              <select
                className="field"
                value={filters.sort}
                onChange={(event) => setFilters({ ...filters, sort: event.target.value })}
              >
                <option value="id">Ordem do catálogo</option>
                <option value="price_asc">Menor preço</option>
                <option value="price_desc">Maior preço</option>
              </select>
            </label>
            <div className="flex items-center gap-5">
              <button
                type="button"
                className="text-link"
                onClick={() => {
                  setFilters(emptyFilters)
                  setApplied(emptyFilters)
                  setPage(1)
                }}
              >
                Limpar filtros
              </button>
              <button className="button" type="submit">
                Aplicar filtros
              </button>
            </div>
          </div>
        </form>
        <div className="mt-8" aria-busy={products.loading}>
          {products.loading && (
            <p role="status" className="py-12">
              Carregando coleção…
            </p>
          )}
          {products.error && (
            <div role="alert" className="notice">
              <p>{products.error}</p>
              <button className="button mt-4" onClick={() => setRevision((v) => v + 1)}>
                Tentar novamente
              </button>
            </div>
          )}
          {products.data && (
            <>
              <p className="mb-6 text-sm text-stone-600" role="status">
                Página {products.data.page} · {products.data.items.length} produtos nesta página
              </p>
              {products.data.items.length === 0 ? (
                <p className="notice">Nenhum produto encontrado. Experimente outras categorias ou ajuste os filtros.</p>
              ) : (
                <div className="grid gap-x-6 gap-y-10 sm:grid-cols-2 lg:grid-cols-4">
                  {products.data.items.map((product) => (
                    <ProductCard key={product.id} product={product} />
                  ))}
                </div>
              )}
              <nav aria-label="Paginação do catálogo" className="mt-10 flex items-center justify-center gap-6">
                <button className="text-link" disabled={page === 1} onClick={() => changePage(page - 1)}>
                  ← Anterior
                </button>
                <span className="text-sm">Página {products.data.page}</span>
                <button className="text-link" disabled={!products.data.hasNext} onClick={() => changePage(page + 1)}>
                  Próxima →
                </button>
              </nav>
            </>
          )}
        </div>
      </section>
    </main>
  )
}

export default function App() {
  const auth = useAuth()
  const store = useStoreInfo()
  const cart = useCart()
  const [hash, setHash] = useState(window.location.hash)
  useEffect(() => {
    const onChange = () => setHash(window.location.hash)
    window.addEventListener('hashchange', onChange)
    return () => window.removeEventListener('hashchange', onChange)
  }, [])
  const productId = /^#product\/(\d+)$/.exec(hash)?.[1]
  const isCart = hash === '#cart'
  const isCheckout = hash === '#checkout'
  const orderId = /^#order\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const isOrders = hash === '#orders' || Boolean(orderId)
  const adminOrderId = /^#admin\/order\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const inventoryId = /^#admin\/inventory\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const isInventory = hash === '#admin/inventory' || Boolean(inventoryId)
  const quoteId = /^#quote\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const adminQuoteId = /^#admin\/quote\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const adminQuotes = hash === '#admin/quotes' || Boolean(adminQuoteId)
  const createQuote = hash === '#personalize'
  const isQuoteRoute = createQuote || hash === '#quotes' || Boolean(quoteId) || adminQuotes
  const customOrderId = /^#custom-order\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const adminCustomOrderId = /^#admin\/custom-order\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const adminCustomOrders = hash === '#admin/custom-orders' || Boolean(adminCustomOrderId)
  const isCustomOrderRoute = hash === '#custom-orders' || Boolean(customOrderId) || adminCustomOrders
  const supportId = /^#support\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const supportPreset = /^#support\/new\/(order|custom-order)\/([1-9][0-9]*)$/.exec(hash)
  const createSupport = hash === '#support/new' || Boolean(supportPreset)
  const adminSupportId = /^#admin\/support\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const adminSupport = hash === '#admin/support' || Boolean(adminSupportId)
  const isSupportRoute = hash === '#support' || Boolean(supportId) || createSupport || adminSupport
  const catalogProductId = /^#admin\/catalog\/product\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const catalogCreate = hash === '#admin/catalog/new'
  const isCatalog = hash === '#admin/catalog' || catalogCreate || Boolean(catalogProductId)
  const counterSaleId = /^#admin\/counter-sales\/([1-9][0-9]*)$/.exec(hash)?.[1]
  const counterSaleCreate = hash === '#admin/counter-sales/new'
  const isCounterSales = hash === '#admin/counter-sales' || counterSaleCreate || Boolean(counterSaleId)
  const isPaymentAlerts = hash === '#admin/payment-alerts'
  const isAdmin =
    isPaymentAlerts ||
    hash === '#admin/orders' ||
    Boolean(adminOrderId) ||
    isInventory ||
    adminQuotes ||
    adminCustomOrders ||
    adminSupport ||
    isCatalog ||
    isCounterSales
  const isAbout = hash === '#about'
  const isFaq = hash === '#faq'
  const isReturns = hash === '#trocas'
  const isPrivacy = hash === '#privacidade'
  const isPolicy = isReturns || isPrivacy
  const isForgotPassword = hash === '#forgot-password'
  const resetToken = /^#reset-password\/([A-Za-z0-9_-]{43})$/.exec(hash)?.[1]
  const confirmToken = /^#confirm-email\/([A-Za-z0-9_-]{43})$/.exec(hash)?.[1]
  const isConfirmEmail = hash.startsWith('#confirm-email')
  const isPasswordReset = isForgotPassword || hash === '#reset-password' || hash.startsWith('#reset-password/')
  const checkoutReturn = hash === '#login/checkout' || hash === '#register/checkout'
  const accountMode =
    hash === '#register' || hash === '#register/checkout'
      ? 'register'
      : hash === '#login' || hash === '#login/checkout'
        ? 'login'
        : hash === '#account'
          ? 'account'
          : null
  useEffect(() => {
    if (
      hash === '#account' ||
      isCheckout ||
      isOrders ||
      isAdmin ||
      isQuoteRoute ||
      isCustomOrderRoute ||
      isSupportRoute
    )
      void auth.refresh()
  }, [hash, isCheckout, isOrders, isAdmin, isQuoteRoute, isCustomOrderRoute, isSupportRoute, auth.refresh])
  useEffect(() => {
    if (
      !productId &&
      !accountMode &&
      !isCart &&
      !isCheckout &&
      !isOrders &&
      !isAdmin &&
      !isQuoteRoute &&
      !isCustomOrderRoute &&
      !isSupportRoute &&
      !isAbout &&
      !isFaq &&
      !isPolicy &&
      !isConfirmEmail &&
      !isPasswordReset
    ) {
      const frame = requestAnimationFrame(() =>
        document.getElementById(hash === '#catalog' ? 'catalog' : 'home')?.scrollIntoView(),
      )
      return () => cancelAnimationFrame(frame)
    }
  }, [
    hash,
    productId,
    accountMode,
    isCart,
    isCheckout,
    isOrders,
    isAdmin,
    isQuoteRoute,
    isCustomOrderRoute,
    isSupportRoute,
    isAbout,
    isFaq,
    isPolicy,
    isConfirmEmail,
    isPasswordReset,
  ])
  return (
    <>
      <a className="skip-link" href="#main-content">
        Pular para o conteúdo
      </a>
      <div className="announcement">
        CASA DAS MOLDURAS
        {store.data?.demo && (
          <>
            {' '}
            <span aria-hidden="true">/</span> AMBIENTE DE DEMONSTRAÇÃO
          </>
        )}
      </div>
      <header className="site-header">
        <div className="shell flex flex-wrap items-center justify-between gap-4 py-6">
          <a href="#home" className="brand" aria-label="Casa das Molduras — início">
            <span className="brand-house" aria-hidden="true">
              ⌂
            </span>
            <span>
              <strong>
                CASA <i>das</i>
              </strong>
              <span className="brand-subtitle">MOLDURAS</span>
            </span>
          </a>
          <nav aria-label="Navegação principal" className="flex flex-wrap gap-x-5 gap-y-3 text-sm">
            <a className="text-link" href="#home">
              Início
            </a>
            <a className="text-link" href="#catalog">
              Coleção
            </a>
            <a className="text-link" href="#personalize">
              Personalização
            </a>
            <a className="text-link" href="#about">
              Sobre
            </a>
            <a className="text-link" href={auth.status === 'authenticated' ? '#account' : '#login'}>
              {auth.status === 'authenticated' ? 'Minha conta' : 'Entrar'}
            </a>
            <a className="text-link" href="#cart">
              Carrinho ({cart.count})
            </a>
            {auth.session?.user.role === 'ADMIN' && (
              <a className="text-link" href="#admin/orders">
                Administração
              </a>
            )}
          </nav>
        </div>
      </header>
      <div id="main-content" tabIndex={-1}>
        <div
          hidden={Boolean(
            productId ||
            accountMode ||
            isCart ||
            isCheckout ||
            isOrders ||
            isAdmin ||
            isQuoteRoute ||
            isCustomOrderRoute ||
            isSupportRoute ||
            isAbout ||
            isFaq ||
            isPolicy ||
            isConfirmEmail ||
            isPasswordReset,
          )}
        >
          <Catalog />
        </div>
        {productId && <ProductView key={productId} id={productId} cart={cart} />}
        {accountMode && (
          <Account
            key={`${accountMode}-${checkoutReturn}`}
            auth={auth}
            mode={accountMode}
            checkoutReturn={checkoutReturn}
          />
        )}
        {isAbout && <About />}
        {isFaq && <Faq />}
        {isReturns && <Returns />}
        {isPrivacy && <Privacy />}
        {isConfirmEmail && <ConfirmEmail auth={auth} token={confirmToken ?? null} />}
        {isPasswordReset && (
          <PasswordReset
            key={isForgotPassword ? 'forgot' : 'reset'}
            auth={auth}
            token={isForgotPassword ? undefined : (resetToken ?? null)}
          />
        )}
        {isCart && <CartView cart={cart} />}
        {isCheckout && <Checkout auth={auth} cart={cart} />}
        {isOrders && <Orders auth={auth} id={orderId} />}
        {isSupportRoute ? (
          <Support
            auth={auth}
            id={adminSupport ? adminSupportId : supportId}
            admin={adminSupport}
            create={createSupport}
            preset={
              supportPreset ? `${supportPreset[1] === 'order' ? 'order' : 'custom'}:${supportPreset[2]}` : undefined
            }
          />
        ) : isCustomOrderRoute ? (
          <CustomOrders
            auth={auth}
            id={adminCustomOrders ? adminCustomOrderId : customOrderId}
            admin={adminCustomOrders}
          />
        ) : isQuoteRoute ? (
          <Quotes auth={auth} id={adminQuotes ? adminQuoteId : quoteId} admin={adminQuotes} create={createQuote} />
        ) : isPaymentAlerts ? (
          <PaymentAlerts auth={auth} />
        ) : isCounterSales ? (
          <CounterSalePanel auth={auth} id={counterSaleId} create={counterSaleCreate} />
        ) : isCatalog ? (
          <CatalogAdmin auth={auth} id={catalogProductId} create={catalogCreate} />
        ) : isInventory ? (
          <InventoryPanel auth={auth} id={inventoryId} />
        ) : (
          isAdmin && <AdminOrderPanel auth={auth} id={adminOrderId} />
        )}
      </div>
      <StoreFooter />
    </>
  )
}
