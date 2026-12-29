import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { AccountGate } from './Checkout'
import { currency, dimension } from './api'
import { OrderError, orderRequest, useOrderData } from './orders'
import {
  decimalText,
  preparePhoto,
  references,
  requestOptions,
  skuFormat,
  slugify,
  validDecimal,
  validImageUrl,
} from './catalog'
import type { CatalogCategory, CatalogProduct, CatalogProductList, CatalogVariant, VariantResult } from './catalog'

type Session = NonNullable<Auth['session']>
const message = (error: unknown) => (error instanceof Error ? error.message : 'Não foi possível concluir a operação.')
function denied(auth: Auth, error: unknown) {
  if (error instanceof OrderError && (error.status === 401 || error.status === 403)) void auth.refresh()
}
const situation = (active: boolean) => (active ? 'À venda' : 'Fora do catálogo')

function CategoryRow({ auth, category, onSaved }: { auth: Auth; category: CatalogCategory; onSaved: () => void }) {
  const [name, setName] = useState(category.name)
  const [slug, setSlug] = useState(category.slug)
  const [active, setActive] = useState(category.active)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [saved, setSaved] = useState(false)
  async function save(event: FormEvent) {
    event.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    setSaved(false)
    try {
      await orderRequest(
        `/api/admin/catalog/categories/${category.id}`,
        requestOptions('PUT', auth.session!.csrfToken, { name: name.trim(), slug: slug.trim(), active }),
      )
      setSaved(true)
      onSaved()
    } catch (error) {
      setError(message(error))
      denied(auth, error)
    } finally {
      setBusy(false)
    }
  }
  return (
    <li>
      <form onSubmit={(event) => void save(event)}>
        <fieldset disabled={busy} className="grid gap-4 border-0 p-0 sm:grid-cols-2">
          <label className="filter-label">
            Nome da categoria
            <input
              className="field"
              required
              maxLength={100}
              value={name}
              onChange={(event) => setName(event.target.value)}
            />
          </label>
          <label className="filter-label">
            Endereço (slug)
            <input
              className="field"
              required
              maxLength={120}
              pattern="[a-z0-9]+(-[a-z0-9]+)*"
              value={slug}
              onChange={(event) => setSlug(event.target.value)}
            />
          </label>
          <label className="inventory-checkbox">
            <input type="checkbox" checked={active} onChange={(event) => setActive(event.target.checked)} />
            Categoria ativa na loja
          </label>
          <p className="text-sm text-stone-600">{category.productCount} produtos vinculados</p>
          <button className="button sm:col-span-2" type="submit">
            {busy ? 'Salvando…' : 'Salvar categoria'}
          </button>
        </fieldset>
        {error && (
          <p role="alert" className="form-error mt-4">
            {error}
          </p>
        )}
        {saved && (
          <p role="status" className="form-success mt-4">
            Categoria atualizada.
          </p>
        )}
      </form>
    </li>
  )
}

function Categories({
  auth,
  categories,
  onChange,
}: {
  auth: Auth
  categories: ReturnType<typeof useOrderData<{ items: CatalogCategory[] }>>
  onChange: () => void
}) {
  const [name, setName] = useState('')
  const [slug, setSlug] = useState('')
  const [slugEdited, setSlugEdited] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  async function create(event: FormEvent) {
    event.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await orderRequest(
        '/api/admin/catalog/categories',
        requestOptions('POST', auth.session!.csrfToken, { name: name.trim(), slug: slug.trim(), active: true }),
      )
      setName('')
      setSlug('')
      setSlugEdited(false)
      setNotice('Categoria criada.')
      onChange()
    } catch (error) {
      setError(message(error))
      denied(auth, error)
    } finally {
      setBusy(false)
    }
  }
  return (
    <section className="admin-card mt-8" aria-labelledby="categories-title">
      <h2 id="categories-title" className="display-title text-2xl">
        Categorias
      </h2>
      <p className="mt-3 text-sm text-stone-600">
        Categoria inativa some da loja junto com os produtos dela. Categorias não são excluídas, para preservar o
        histórico.
      </p>
      {categories.loading ? (
        <p role="status" className="mt-6">
          Carregando categorias…
        </p>
      ) : categories.error ? (
        <p role="alert" className="notice mt-6">
          {categories.error.message}
        </p>
      ) : (
        <ul className="admin-history mt-6">
          {categories.data?.items.map((category) => (
            <CategoryRow
              key={`${category.id}-${category.name}-${category.slug}-${category.active}`}
              auth={auth}
              category={category}
              onSaved={onChange}
            />
          ))}
        </ul>
      )}
      <form className="mt-8" onSubmit={(event) => void create(event)}>
        <h3 className="font-semibold">Nova categoria</h3>
        <fieldset disabled={busy} className="mt-4 grid gap-4 border-0 p-0 sm:grid-cols-2">
          <label className="filter-label">
            Nome da nova categoria
            <input
              className="field"
              required
              maxLength={100}
              value={name}
              onChange={(event) => {
                setName(event.target.value)
                if (!slugEdited) setSlug(slugify(event.target.value).slice(0, 120))
              }}
            />
          </label>
          <label className="filter-label">
            Endereço da nova categoria
            <input
              className="field"
              required
              maxLength={120}
              pattern="[a-z0-9]+(-[a-z0-9]+)*"
              value={slug}
              onChange={(event) => {
                setSlug(event.target.value)
                setSlugEdited(true)
              }}
            />
          </label>
          <button className="button sm:col-span-2" type="submit">
            {busy ? 'Criando…' : 'Criar categoria'}
          </button>
        </fieldset>
        {error && (
          <p role="alert" className="form-error mt-4">
            {error}
          </p>
        )}
        {notice && (
          <p role="status" className="form-success mt-4">
            {notice}
          </p>
        )}
      </form>
    </section>
  )
}

function ProductList({ auth, categories }: { auth: Auth; categories: CatalogCategory[] }) {
  const [query, setQuery] = useState('')
  const [category, setCategory] = useState('')
  const [status, setStatus] = useState('')
  const [applied, setApplied] = useState({ q: '', category: '', status: '' })
  const [page, setPage] = useState(1)
  const params = new URLSearchParams({ page: String(page) })
  if (applied.q) params.set('q', applied.q)
  if (applied.category) params.set('categoryId', applied.category)
  if (applied.status) params.set('status', applied.status)
  const resource = useOrderData<CatalogProductList>(`/api/admin/catalog/products?${params}`, auth.session!.user.id)
  useEffect(() => {
    denied(auth, resource.error)
  }, [resource.error, auth.refresh])
  function filter(event: FormEvent) {
    event.preventDefault()
    setApplied({ q: query.trim(), category, status })
    setPage(1)
  }
  return (
    <section className="mt-8" aria-labelledby="products-title">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <h2 id="products-title" className="display-title text-2xl">
          Produtos
        </h2>
        <a className="button" href="#admin/catalog/new">
          Cadastrar produto
        </a>
      </div>
      <form className="filter-panel mt-6 flex flex-wrap items-end gap-5" onSubmit={filter}>
        <label className="filter-label flex-1">
          Buscar nome ou SKU
          <input
            className="field"
            type="search"
            maxLength={160}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </label>
        <label className="filter-label">
          Categoria
          <select className="field" value={category} onChange={(event) => setCategory(event.target.value)}>
            <option value="">Todas</option>
            {categories.map((item) => (
              <option key={item.id} value={item.id}>
                {item.name}
              </option>
            ))}
          </select>
        </label>
        <label className="filter-label">
          Situação
          <select className="field" value={status} onChange={(event) => setStatus(event.target.value)}>
            <option value="">Todas</option>
            <option value="ACTIVE">À venda</option>
            <option value="INACTIVE">Fora do catálogo</option>
          </select>
        </label>
        <button type="submit" className="button">
          Filtrar produtos
        </button>
      </form>
      {resource.loading ? (
        <p role="status" className="mt-8">
          Carregando produtos…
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
                {resource.data.items.map((item) => (
                  <li key={item.id}>
                    <a href={`#admin/catalog/product/${item.id}`}>
                      <p className="eyebrow">
                        {item.categoryName}
                        {!item.categoryActive && ' (categoria inativa)'}
                      </p>
                      <h3 className="display-title mt-3 text-2xl">{item.name}</h3>
                      <p className="mt-3 text-sm">
                        {situation(item.active)}
                        {item.featured && ' · Destaque'}
                      </p>
                      <p className="mt-2 text-sm">
                        {item.activeVariantCount} de {item.variantCount} variações ativas · {item.imageCount} imagens
                      </p>
                      <p className="mt-2 text-sm">
                        {item.startingPrice != null ? `A partir de ${currency(item.startingPrice)}` : 'Sem preço ativo'}
                      </p>
                      <span className="text-link mt-4 inline-block">Editar produto →</span>
                    </a>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice mt-6">Nenhum produto encontrado para os filtros selecionados.</p>
            )}
            <nav aria-label="Paginação de produtos" className="mt-8 flex items-center justify-center gap-6">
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
    </section>
  )
}

function ProductFields({
  auth,
  categories,
  product,
  onSaved,
}: {
  auth: Auth
  categories: CatalogCategory[]
  product?: CatalogProduct
  onSaved: (product: CatalogProduct) => void
}) {
  const [categoryId, setCategoryId] = useState(
    String(product?.categoryId ?? categories.find((item) => item.active)?.id ?? ''),
  )
  const [name, setName] = useState(product?.name ?? '')
  const [slug, setSlug] = useState(product?.slug ?? '')
  const [slugEdited, setSlugEdited] = useState(Boolean(product))
  const [description, setDescription] = useState(product?.description ?? '')
  const [material, setMaterial] = useState(product?.material ?? '')
  const [featured, setFeatured] = useState(product?.featured ?? false)
  const [active, setActive] = useState(product?.active ?? false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  async function save(event: FormEvent) {
    event.preventDefault()
    if (busy) return
    if (!categoryId) {
      setError('Escolha uma categoria.')
      return
    }
    setBusy(true)
    setError('')
    setNotice('')
    const body = {
      categoryId: Number(categoryId),
      name: name.trim(),
      slug: slug.trim(),
      description: description.trim(),
      material: material.trim(),
      featured,
      ...(product ? { active } : {}),
    }
    try {
      const saved = await orderRequest<CatalogProduct>(
        product ? `/api/admin/catalog/products/${product.id}` : '/api/admin/catalog/products',
        requestOptions(product ? 'PUT' : 'POST', auth.session!.csrfToken, body),
      )
      setNotice('Produto salvo.')
      onSaved(saved)
    } catch (error) {
      setError(message(error))
      denied(auth, error)
    } finally {
      setBusy(false)
    }
  }
  return (
    <form className="admin-card mt-8" onSubmit={(event) => void save(event)} aria-labelledby="product-form-title">
      <h2 id="product-form-title" className="display-title text-2xl">
        {product ? 'Dados do produto' : 'Novo produto'}
      </h2>
      {!product && (
        <p className="mt-3 text-sm text-stone-600">
          O produto é criado fora do catálogo. Depois de cadastrar ao menos uma variação, marque "Produto à venda".
        </p>
      )}
      <fieldset disabled={busy} className="mt-6 grid gap-5 border-0 p-0 sm:grid-cols-2">
        <label className="filter-label">
          Categoria do produto
          <select className="field" required value={categoryId} onChange={(event) => setCategoryId(event.target.value)}>
            <option value="" disabled>
              Escolha
            </option>
            {categories.map((item) => (
              <option key={item.id} value={item.id}>
                {item.name}
                {!item.active && ' (inativa)'}
              </option>
            ))}
          </select>
        </label>
        <label className="filter-label">
          Nome do produto
          <input
            className="field"
            required
            maxLength={160}
            value={name}
            onChange={(event) => {
              setName(event.target.value)
              if (!slugEdited) setSlug(slugify(event.target.value))
            }}
          />
        </label>
        <label className="filter-label sm:col-span-2">
          Endereço do produto no site
          <input
            className="field"
            required
            maxLength={180}
            pattern="[a-z0-9]+(-[a-z0-9]+)*"
            value={slug}
            onChange={(event) => {
              setSlug(event.target.value)
              setSlugEdited(true)
            }}
          />
          <span className="text-xs text-stone-600">
            Preenchido sozinho a partir do nome. Só mude se quiser outro endereço.
          </span>
        </label>
        <label className="filter-label sm:col-span-2">
          Descrição
          <textarea
            className="field min-h-32"
            required
            maxLength={5000}
            value={description}
            onChange={(event) => setDescription(event.target.value)}
          />
        </label>
        <label className="filter-label sm:col-span-2">
          Material
          <input
            className="field"
            required
            maxLength={120}
            value={material}
            onChange={(event) => setMaterial(event.target.value)}
          />
        </label>
        <label className="inventory-checkbox">
          <input type="checkbox" checked={featured} onChange={(event) => setFeatured(event.target.checked)} />
          Mostrar nos destaques da página inicial
        </label>
        {product && (
          <label className="inventory-checkbox">
            <input type="checkbox" checked={active} onChange={(event) => setActive(event.target.checked)} />
            Produto à venda
          </label>
        )}
        <button className="button sm:col-span-2" type="submit">
          {busy ? 'Salvando…' : product ? 'Salvar produto' : 'Criar produto'}
        </button>
      </fieldset>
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
    </form>
  )
}

function VariantFields({
  widthCm,
  heightCm,
  reference,
  finish,
  price,
  active,
  set,
}: {
  widthCm: string
  heightCm: string
  reference: string
  finish: string
  price: string
  active: boolean
  set: (field: string, value: string | boolean) => void
}) {
  return (
    <>
      <label className="filter-label">
        Largura (cm)
        <input
          className="field"
          required
          inputMode="decimal"
          value={widthCm}
          onChange={(event) => set('widthCm', event.target.value)}
        />
      </label>
      <label className="filter-label">
        Altura (cm)
        <input
          className="field"
          required
          inputMode="decimal"
          value={heightCm}
          onChange={(event) => set('heightCm', event.target.value)}
        />
      </label>
      <label className="filter-label">
        Referência da medida
        <select className="field" value={reference} onChange={(event) => set('reference', event.target.value)}>
          {Object.entries(references).map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </select>
      </label>
      <label className="filter-label">
        Acabamento
        <input
          className="field"
          required
          maxLength={120}
          value={finish}
          onChange={(event) => set('finish', event.target.value)}
        />
      </label>
      <label className="filter-label">
        Preço (R$)
        <input
          className="field"
          required
          inputMode="decimal"
          value={price}
          onChange={(event) => set('price', event.target.value)}
        />
      </label>
      <label className="inventory-checkbox self-end">
        <input type="checkbox" checked={active} onChange={(event) => set('active', event.target.checked)} />
        Variação ativa
      </label>
    </>
  )
}
function variantBody(values: {
  widthCm: string
  heightCm: string
  reference: string
  finish: string
  price: string
  active: boolean
}) {
  if (![values.widthCm, values.heightCm, values.price].every(validDecimal))
    throw new Error('Informe largura, altura e preço positivos, com até duas casas decimais.')
  return {
    widthCm: Number(decimalText(values.widthCm)),
    heightCm: Number(decimalText(values.heightCm)),
    measurementReference: values.reference,
    finish: values.finish.trim(),
    price: Number(decimalText(values.price)),
    active: values.active,
  }
}

function VariantRow({
  auth,
  variant,
  onSaved,
}: {
  auth: Auth
  variant: CatalogVariant
  onSaved: (product: CatalogProduct) => void
}) {
  const [values, setValues] = useState({
    widthCm: String(variant.widthCm),
    heightCm: String(variant.heightCm),
    reference: variant.measurementReference,
    finish: variant.finish,
    price: Number(variant.price).toFixed(2).replace('.', ','),
    active: variant.active,
  })
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  async function save(event: FormEvent) {
    event.preventDefault()
    if (busy) return
    setError('')
    setNotice('')
    let body: object
    try {
      body = variantBody(values)
    } catch (error) {
      setError(message(error))
      return
    }
    setBusy(true)
    try {
      onSaved(
        await orderRequest<CatalogProduct>(
          `/api/admin/catalog/variants/${variant.id}`,
          requestOptions('PUT', auth.session!.csrfToken, body),
        ),
      )
      setNotice('Variação salva.')
    } catch (error) {
      setError(message(error))
      denied(auth, error)
    } finally {
      setBusy(false)
    }
  }
  return (
    <li>
      <p className="eyebrow break-words">{variant.sku}</p>
      <p className="mt-2 text-sm">
        {dimension(variant.widthCm)} × {dimension(variant.heightCm)} cm · {currency(variant.price)} ·{' '}
        {variant.active ? 'Ativa' : 'Inativa'}
      </p>
      <p className="mt-2 text-sm">
        Estoque físico {variant.stockQuantity} · Reservado {variant.reservedQuantity} · Disponível{' '}
        {variant.availableQuantity}
      </p>
      <a className="text-link mt-2 inline-block" href={`#admin/inventory/${variant.id}`}>
        Ajustar estoque →
      </a>
      <form className="mt-5" onSubmit={(event) => void save(event)} aria-label={`Editar variação ${variant.sku}`}>
        <fieldset disabled={busy} className="grid gap-4 border-0 p-0 sm:grid-cols-2">
          <VariantFields {...values} set={(field, value) => setValues((current) => ({ ...current, [field]: value }))} />
          <button className="button sm:col-span-2" type="submit">
            {busy ? 'Salvando…' : 'Salvar variação'}
          </button>
        </fieldset>
        {error && (
          <p role="alert" className="form-error mt-4">
            {error}
          </p>
        )}
        {notice && (
          <p role="status" className="form-success mt-4">
            {notice}
          </p>
        )}
      </form>
    </li>
  )
}

function NewVariant({
  auth,
  product,
  onSaved,
}: {
  auth: Auth
  product: CatalogProduct
  onSaved: (product: CatalogProduct) => void
}) {
  const empty = {
    sku: '',
    initialStock: '0',
    widthCm: '',
    heightCm: '',
    reference: 'INTERNAL',
    finish: '',
    price: '',
    active: true,
  }
  const [values, setValues] = useState(empty)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const key = useRef<string | null>(null)
  const submitting = useRef(false)
  async function create(event: FormEvent) {
    event.preventDefault()
    if (submitting.current) return
    setError('')
    setNotice('')
    let body: object
    try {
      if (!/^[A-Z0-9]+(-[A-Z0-9]+)*$/.test(values.sku) || values.sku.length > 80)
        throw new Error('Informe o código do modelo com letras, números e hífens. Exemplo: CLASSICA-30X40-PRETA.')
      if (!/^(0|[1-9][0-9]{0,6})$/.test(values.initialStock) || Number(values.initialStock) > 1000000)
        throw new Error('Informe o estoque inicial como número inteiro de 0 a 1000000.')
      body = { sku: values.sku, initialStock: Number(values.initialStock), ...variantBody(values) }
    } catch (error) {
      setError(message(error))
      return
    }
    submitting.current = true
    setBusy(true)
    key.current ??= crypto.randomUUID()
    try {
      const result = await orderRequest<VariantResult>(
        `/api/admin/catalog/products/${product.id}/variants`,
        requestOptions('POST', auth.session!.csrfToken, body, key.current),
      )
      key.current = null
      setValues(empty)
      onSaved(result.product)
      setNotice(
        result.replayed
          ? 'Variação já estava cadastrada. Nenhum estoque adicional foi lançado.'
          : 'Variação cadastrada.',
      )
    } catch (error) {
      setError(message(error))
      denied(auth, error)
      if (!(error instanceof OrderError && error.code === 'NETWORK_ERROR')) key.current = null
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  return (
    <form className="admin-card mt-6" onSubmit={(event) => void create(event)} aria-labelledby="new-variant-title">
      <h3 id="new-variant-title" className="display-title text-xl">
        Nova variação
      </h3>
      <p className="mt-3 text-sm text-stone-600">
        O código serve para achar este modelo no estoque e no balcão, e não muda depois. Para mudar a quantidade mais
        tarde, use Ajustar estoque.
      </p>
      <fieldset disabled={busy} className="mt-5 grid gap-4 border-0 p-0 sm:grid-cols-2">
        <label className="filter-label">
          Código do modelo (ex.: DOURADA-30X40)
          <input
            className="field"
            required
            maxLength={80}
            value={values.sku}
            onChange={(event) => {
              const sku = skuFormat(event.target.value)
              setValues((current) => ({ ...current, sku }))
            }}
          />
        </label>
        <label className="filter-label">
          Estoque inicial
          <input
            className="field"
            required
            inputMode="numeric"
            value={values.initialStock}
            onChange={(event) => {
              const initialStock = event.target.value
              setValues((current) => ({ ...current, initialStock }))
            }}
          />
        </label>
        <VariantFields {...values} set={(field, value) => setValues((current) => ({ ...current, [field]: value }))} />
        <button className="button sm:col-span-2" type="submit">
          {busy ? 'Cadastrando…' : 'Cadastrar variação'}
        </button>
      </fieldset>
      {error && (
        <p role="alert" className="form-error mt-4">
          {error}
        </p>
      )}
      {notice && (
        <p role="status" className="form-success mt-4">
          {notice}
        </p>
      )}
    </form>
  )
}

function Images({
  auth,
  product,
  onSaved,
}: {
  auth: Auth
  product: CatalogProduct
  onSaved: (product: CatalogProduct) => void
}) {
  const [imageUrl, setImageUrl] = useState('')
  const [photo, setPhoto] = useState<Blob | null>(null)
  const [photoError, setPhotoError] = useState('')
  const [preparing, setPreparing] = useState(false)
  const [sending, setSending] = useState(false)
  const [preview, setPreview] = useState('')
  const [altText, setAltText] = useState('')
  const [busy, setBusy] = useState(false)
  const photoInput = useRef<HTMLInputElement>(null)
  useEffect(() => {
    if (!photo) {
      setPreview('')
      return
    }
    const url = URL.createObjectURL(photo)
    setPreview(url)
    return () => URL.revokeObjectURL(url)
  }, [photo])
  const [removing, setRemoving] = useState<number | null>(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  async function run(path: string, options: RequestInit, done: string) {
    if (busy) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      onSaved(await orderRequest<CatalogProduct>(path, options))
      setNotice(done)
      return true
    } catch (error) {
      setError(message(error))
      denied(auth, error)
      return false
    } finally {
      setBusy(false)
    }
  }
  async function choose(file: File | undefined) {
    setPhoto(null)
    setPhotoError('')
    setImageUrl('')
    if (!file) return
    setPreparing(true)
    try {
      setPhoto(await preparePhoto(file))
    } catch (error) {
      setPhotoError(message(error))
      if (photoInput.current) photoInput.current.value = ''
    } finally {
      setPreparing(false)
    }
  }
  async function upload(blob: Blob) {
    try {
      const result = await orderRequest<{ imageUrl: string }>('/api/admin/uploads/products', {
        method: 'POST',
        headers: { 'Content-Type': 'image/jpeg', 'X-CSRF-Token': auth.session!.csrfToken },
        body: blob,
      })
      return result.imageUrl
    } catch (error) {
      if (error instanceof OrderError && error.status === 0) {
        throw new Error('Não foi possível enviar a foto. Confira a internet e tente novamente.')
      }
      throw error
    }
  }
  async function add(event: FormEvent) {
    event.preventDefault()
    if (busy) return
    if (preparing) return
    if (!photo && !imageUrl.trim()) {
      setError('Escolha uma foto do computador ou do celular.')
      return
    }
    if (!photo && !validImageUrl(imageUrl)) {
      setError('Use um endereço que comece com https:// ou um caminho do site que comece com /, sem espaços.')
      return
    }
    let url = imageUrl.trim()
    if (photo) {
      setBusy(true)
      setSending(true)
      setError('')
      setNotice('')
      try {
        url = await upload(photo)
      } catch (error) {
        setError(message(error))
        denied(auth, error)
        return
      } finally {
        setBusy(false)
        setSending(false)
      }
    }
    if (
      await run(
        `/api/admin/catalog/products/${product.id}/images`,
        requestOptions('POST', auth.session!.csrfToken, { imageUrl: url, altText: altText.trim() }),
        'Foto adicionada.',
      )
    ) {
      setImageUrl('')
      setAltText('')
      setPhoto(null)
      if (photoInput.current) photoInput.current.value = ''
    }
  }
  const csrf = auth.session!.csrfToken
  return (
    <section className="admin-card mt-8" aria-labelledby="images-title">
      <h2 id="images-title" className="display-title text-2xl">
        Imagens
      </h2>
      <p className="mt-3 text-sm text-stone-600">
        A primeira foto aparece no catálogo. Até 12 fotos por produto. Escolha uma foto do computador ou do celular: ela
        é reduzida automaticamente antes de ir para o site.
      </p>
      {error && (
        <p role="alert" className="form-error mt-4">
          {error}
        </p>
      )}
      {notice && (
        <p role="status" className="form-success mt-4">
          {notice}
        </p>
      )}
      {product.images.length ? (
        <ol className="admin-history mt-6">
          {product.images.map((image, index) => (
            <li key={image.id} className="flex flex-wrap items-center gap-5">
              <img className="h-20 w-20 object-cover" src={image.imageUrl} alt={image.altText} loading="lazy" />
              <div className="min-w-0 flex-1">
                <p className="break-words text-sm font-semibold">
                  {index + 1}. {image.altText}
                </p>
                {!image.imageUrl.startsWith('/uploads/') && (
                  <p className="mt-1 break-words text-xs text-stone-600">{image.imageUrl}</p>
                )}
                <div className="mt-3 flex flex-wrap gap-4">
                  <button
                    className="text-link"
                    disabled={busy || index === 0}
                    onClick={() =>
                      void run(
                        `/api/admin/catalog/images/${image.id}/move-up`,
                        requestOptions('POST', csrf),
                        'Ordem atualizada.',
                      )
                    }
                    aria-label={`Subir imagem ${index + 1}`}
                  >
                    ↑ Subir
                  </button>
                  <button
                    className="text-link"
                    disabled={busy || index === product.images.length - 1}
                    onClick={() =>
                      void run(
                        `/api/admin/catalog/images/${image.id}/move-down`,
                        requestOptions('POST', csrf),
                        'Ordem atualizada.',
                      )
                    }
                    aria-label={`Descer imagem ${index + 1}`}
                  >
                    ↓ Descer
                  </button>
                  {removing === image.id ? (
                    <>
                      <button
                        className="text-link"
                        disabled={busy}
                        onClick={() =>
                          void run(
                            `/api/admin/catalog/images/${image.id}`,
                            requestOptions('DELETE', csrf),
                            'Imagem removida.',
                          ).then(() => setRemoving(null))
                        }
                      >
                        Confirmar remoção
                      </button>
                      <button className="text-link" disabled={busy} onClick={() => setRemoving(null)}>
                        Manter imagem
                      </button>
                    </>
                  ) : (
                    <button
                      className="text-link"
                      disabled={busy}
                      onClick={() => setRemoving(image.id)}
                      aria-label={`Remover imagem ${index + 1}`}
                    >
                      Remover
                    </button>
                  )}
                </div>
              </div>
            </li>
          ))}
        </ol>
      ) : (
        <p className="mt-6">Nenhuma imagem cadastrada. A loja mostra uma ilustração no lugar.</p>
      )}
      <form className="mt-8" onSubmit={(event) => void add(event)}>
        <fieldset disabled={busy || product.images.length >= 12} className="grid gap-4 border-0 p-0 sm:grid-cols-2">
          <div className="filter-label">
            <label htmlFor="product-photo">Foto</label>
            <input
              id="product-photo"
              ref={photoInput}
              className="field"
              type="file"
              accept="image/*"
              aria-describedby={photoError ? 'photo-error' : undefined}
              onChange={(event) => void choose(event.target.files?.[0])}
            />
            {preparing && (
              <p role="status" className="text-sm text-stone-600">
                Preparando a foto…
              </p>
            )}
            {photoError && (
              <p id="photo-error" role="alert" className="form-error">
                {photoError}
              </p>
            )}
          </div>
          <div className="filter-label">
            <label htmlFor="photo-description">Descrição da foto (obrigatória)</label>
            <input
              id="photo-description"
              aria-describedby="photo-description-help"
              className="field"
              required
              maxLength={250}
              placeholder="Moldura preta vista de frente"
              value={altText}
              onChange={(event) => setAltText(event.target.value)}
            />
            <p id="photo-description-help" className="text-stone-600">
              Diga o que aparece na foto. Esse texto é lido para quem não enxerga e aparece se a foto não abrir.
            </p>
          </div>
          {preview && <img className="h-32 w-32 object-cover sm:col-span-2" src={preview} alt="Foto escolhida" />}
          <details className="text-sm sm:col-span-2">
            <summary className="cursor-pointer text-stone-600">Usar o endereço de uma imagem da internet</summary>
            <label className="filter-label mt-3">
              Endereço da imagem
              <input
                className="field"
                maxLength={2000}
                placeholder="https://"
                value={imageUrl}
                disabled={Boolean(photo)}
                onChange={(event) => setImageUrl(event.target.value)}
              />
            </label>
          </details>
          <button className="button sm:col-span-2" type="submit">
            {sending ? 'Enviando foto…' : busy ? 'Salvando…' : 'Adicionar foto'}
          </button>
        </fieldset>
      </form>
    </section>
  )
}

function ProductEditor({ auth, id, categories }: { auth: Auth; id: string; categories: CatalogCategory[] }) {
  const resource = useOrderData<CatalogProduct>(`/api/admin/catalog/products/${id}`, auth.session!.user.id)
  useEffect(() => {
    denied(auth, resource.error)
  }, [resource.error, auth.refresh])
  if (resource.loading)
    return (
      <p className="mt-8" role="status">
        Carregando produto…
      </p>
    )
  if (resource.error || !resource.data)
    return (
      <div className="notice mt-8">
        <p role="alert">{resource.error?.message ?? 'Produto indisponível.'}</p>
        <button className="button mt-5" onClick={resource.refresh}>
          Tentar novamente
        </button>
      </div>
    )
  const product = resource.data
  const version = `${product.name}|${product.slug}|${product.categoryId}|${product.description}|${product.material}|${product.featured}|${product.active}`
  return (
    <>
      <section className="admin-card mt-8">
        <p className="eyebrow">
          {product.categoryName}
          {!product.categoryActive && ' (categoria inativa)'}
        </p>
        <p className="display-title mt-3 text-3xl">{product.name}</p>
        <p className="mt-3">
          {situation(product.active)}
          {product.featured && ' · Destaque'}
        </p>
        {product.active && product.categoryActive && (
          <a className="text-link mt-4 inline-block" href={`#product/${product.id}`}>
            Ver na loja →
          </a>
        )}
        {product.active && !product.categoryActive && (
          <p className="notice mt-4">A categoria está inativa, então o produto não aparece na loja.</p>
        )}
      </section>
      <ProductFields key={version} auth={auth} categories={categories} product={product} onSaved={resource.replace} />
      <section className="mt-8" aria-labelledby="variants-title">
        <h2 id="variants-title" className="display-title text-2xl">
          Variações
        </h2>
        <p className="mt-3 text-sm text-stone-600">
          Cada variação tem SKU, medidas, acabamento, preço e estoque próprios. Mudar o preço não altera pedidos já
          feitos.
        </p>
        {product.variants.length ? (
          <ul className="admin-history mt-6">
            {product.variants.map((variant) => (
              <VariantRow
                key={`${variant.id}-${variant.price}-${variant.active}-${variant.finish}-${variant.widthCm}-${variant.heightCm}-${variant.measurementReference}`}
                auth={auth}
                variant={variant}
                onSaved={resource.replace}
              />
            ))}
          </ul>
        ) : (
          <p className="notice mt-6">
            Nenhuma variação cadastrada. O produto só pode ir à venda com ao menos uma variação ativa.
          </p>
        )}
        <NewVariant auth={auth} product={product} onSaved={resource.replace} />
      </section>
      <Images auth={auth} product={product} onSaved={resource.replace} />
    </>
  )
}

function Catalog({ auth, id, create }: { auth: Auth; id?: string; create: boolean }) {
  const categories = useOrderData<{ items: CatalogCategory[] }>('/api/admin/catalog/categories', auth.session!.user.id)
  useEffect(() => {
    denied(auth, categories.error)
  }, [categories.error, auth.refresh])
  const items = categories.data?.items ?? []
  if ((create || id) && categories.loading)
    return (
      <p className="mt-8" role="status">
        Carregando categorias…
      </p>
    )
  if (create)
    return items.length ? (
      <ProductFields
        auth={auth}
        categories={items}
        onSaved={(product) => {
          window.location.hash = `#admin/catalog/product/${product.id}`
        }}
      />
    ) : (
      <p className="notice mt-8">Crie uma categoria antes de cadastrar produtos.</p>
    )
  if (id) return <ProductEditor key={id} auth={auth} id={id} categories={items} />
  return (
    <>
      <ProductList auth={auth} categories={items} />
      <Categories auth={auth} categories={categories} onChange={categories.refresh} />
    </>
  )
}

export default function CatalogAdmin({ auth, id, create }: { auth: Auth; id?: string; create: boolean }) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id, create])
  const session: Session | null = auth.session ?? null
  return (
    <main className="shell py-10 md:py-16">
      <a className="text-link" href={id || create ? '#admin/catalog' : '#admin/orders'}>
        {id || create ? '← Catálogo da loja' : '← Pedidos da loja'}
      </a>
      <p className="eyebrow mt-8">Administração · Catálogo</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {create ? 'Cadastrar produto' : id ? `Editar produto #${id}` : 'Catálogo da loja'}
      </h1>
      {auth.status !== 'authenticated' ? (
        <AccountGate auth={auth} />
      ) : session?.user.role !== 'ADMIN' ? (
        <p role="alert" className="notice mt-8">
          Acesso restrito à administração.
        </p>
      ) : (
        <Catalog key={session.user.id} auth={auth} id={id} create={create} />
      )}
    </main>
  )
}
