import { useEffect, useRef, useState } from 'react'
import type { ProductDetail } from './api'

export const CART_KEY = 'casa.cart.v1'
export const MAX_QUANTITY = 99
const MAX_LINES = 100
export interface CartItem {
  productId: number
  variantId: number
  quantity: number
}
const positiveId = (value: unknown): value is number =>
  typeof value === 'number' && Number.isSafeInteger(value) && value > 0

function readCart(): { items: CartItem[]; warning: string } {
  try {
    const raw = localStorage.getItem(CART_KEY)
    if (!raw) return { items: [], warning: '' }
    const parsed: unknown = JSON.parse(raw)
    if (
      !parsed ||
      typeof parsed !== 'object' ||
      !('version' in parsed) ||
      parsed.version !== 1 ||
      !('items' in parsed) ||
      !Array.isArray(parsed.items) ||
      parsed.items.length > MAX_LINES
    )
      throw Error()
    const items: CartItem[] = []
    const seen = new Set<number>()
    for (const item of parsed.items) {
      if (
        !item ||
        typeof item !== 'object' ||
        !positiveId(item.productId) ||
        !positiveId(item.variantId) ||
        !positiveId(item.quantity) ||
        item.quantity > MAX_QUANTITY ||
        seen.has(item.variantId)
      )
        throw Error()
      seen.add(item.variantId)
      items.push({ productId: item.productId, variantId: item.variantId, quantity: item.quantity })
    }
    return { items, warning: '' }
  } catch {
    return {
      items: [],
      warning: 'Não foi possível recuperar o carrinho salvo. Você pode adicionar os produtos novamente.',
    }
  }
}

export function useCart() {
  const [initial] = useState(readCart)
  const [items, setItems] = useState(initial.items)
  const itemsRef = useRef(items)
  const [storageWarning, setStorageWarning] = useState(initial.warning)
  const [message, setMessage] = useState('')
  useEffect(() => {
    function synchronize(event: StorageEvent) {
      if (event.key !== CART_KEY && event.key !== null) return
      const latest = readCart()
      itemsRef.current = latest.items
      setItems(latest.items)
      setStorageWarning(latest.warning)
      setMessage('Carrinho atualizado em outra aba.')
    }
    window.addEventListener('storage', synchronize)
    return () => window.removeEventListener('storage', synchronize)
  }, [])

  function persist(next: CartItem[]) {
    itemsRef.current = next
    setItems(next)
    try {
      localStorage.setItem(CART_KEY, JSON.stringify({ version: 1, items: next }))
      setStorageWarning('')
    } catch {
      setStorageWarning(
        'O navegador não permitiu salvar o carrinho. Os itens serão mantidos apenas nesta página enquanto ela estiver aberta.',
      )
    }
  }
  function add(productId: number, variantId: number, quantity: number, availableQuantity: number) {
    const current = itemsRef.current
    const existing = current.find((item) => item.variantId === variantId)
    const total = (existing?.quantity ?? 0) + quantity
    if (
      !positiveId(productId) ||
      !positiveId(variantId) ||
      !positiveId(quantity) ||
      total > Math.min(MAX_QUANTITY, availableQuantity)
    ) {
      setMessage('Quantidade indisponível. Confira o estoque e os itens já adicionados ao carrinho.')
      return false
    }
    if (!existing && current.length >= MAX_LINES) {
      setMessage('O carrinho atingiu o limite de 100 variações. Remova um item para continuar.')
      return false
    }
    persist(
      existing
        ? current.map((item) => (item.variantId === variantId ? { ...item, quantity: total } : item))
        : [...current, { productId, variantId, quantity }],
    )
    setMessage(`${quantity === 1 ? 'Peça adicionada' : 'Peças adicionadas'} ao carrinho.`)
    return true
  }
  function update(variantId: number, quantity: number, availableQuantity: number) {
    if (!positiveId(quantity) || quantity > Math.min(MAX_QUANTITY, availableQuantity)) return
    persist(itemsRef.current.map((item) => (item.variantId === variantId ? { ...item, quantity } : item)))
    setMessage('Quantidade atualizada.')
  }
  function remove(variantId: number) {
    persist(itemsRef.current.filter((item) => item.variantId !== variantId))
    setMessage('Item removido do carrinho.')
  }
  function consume(lines: { variantId: number; quantity: number }[]) {
    const purchased = new Map(lines.map((line) => [line.variantId, line.quantity]))
    persist(
      itemsRef.current
        .map((item) => ({ ...item, quantity: Math.max(0, item.quantity - (purchased.get(item.variantId) ?? 0)) }))
        .filter((item) => item.quantity > 0),
    )
    setMessage('Itens confirmados no pedido.')
  }
  return {
    items,
    add,
    update,
    remove,
    consume,
    storageWarning,
    message,
    clearMessage: () => setMessage(''),
    count: items.reduce((sum, item) => sum + item.quantity, 0),
  }
}
export type Cart = ReturnType<typeof useCart>

interface ProductResult {
  product: ProductDetail | null
  unavailable: boolean
  error: boolean
}
export function useCartProducts(items: CartItem[]) {
  const ids = [...new Set(items.map((item) => item.productId))].sort((a, b) => a - b).join(',')
  const [revision, setRevision] = useState(0)
  const [state, setState] = useState<{ ids: string; products: Record<number, ProductResult>; loading: boolean }>({
    ids: '',
    products: {},
    loading: true,
  })
  useEffect(() => {
    const controller = new AbortController()
    setState({ ids, products: {}, loading: true })
    async function load() {
      const entries = await Promise.all(
        (ids ? ids.split(',').map(Number) : []).map(async (id) => {
          try {
            const response = await fetch(`/api/products/${id}`, {
              signal: controller.signal,
              credentials: 'same-origin',
              cache: 'no-store',
            })
            if (response.status === 404) return [id, { product: null, unavailable: true, error: false }] as const
            if (!response.ok) throw Error()
            return [
              id,
              { product: (await response.json()) as ProductDetail, unavailable: false, error: false },
            ] as const
          } catch {
            return [id, { product: null, unavailable: false, error: true }] as const
          }
        }),
      )
      if (!controller.signal.aborted) setState({ ids, products: Object.fromEntries(entries), loading: false })
    }
    void load()
    return () => controller.abort()
  }, [ids, revision])
  return {
    products: state.ids === ids ? state.products : {},
    loading: state.ids !== ids || state.loading,
    refresh: () => setRevision((value) => value + 1),
  }
}

export const toCents = (price: number) => BigInt(Math.round(price * 100))
export function currencyCents(cents: bigint) {
  const fraction = (cents % 100n).toString().padStart(2, '0')
  return new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' })
    .formatToParts(cents / 100n)
    .map((part) => (part.type === 'fraction' ? fraction : part.value))
    .join('')
}
