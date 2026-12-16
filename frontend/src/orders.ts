import { useEffect, useRef, useState } from 'react'

export interface CheckoutItem {
  variantId: number
  quantity: number
}
export interface CheckoutRequest {
  items: CheckoutItem[]
  fulfillmentMethod: 'PICKUP' | 'DELIVERY'
  recipientName: string
  deliveryZone: 'CENTRAL' | 'NEIGHBORHOODS' | null
  deliveryAddress: string | null
}
export interface OrderLine {
  variantId: number
  productName: string
  sku: string
  material: string
  finish: string
  widthCm: number
  heightCm: number
  measurementReference: string
  quantity: number
  unitPrice: number
  lineTotal: number
}
export interface Review extends Omit<CheckoutRequest, 'items'> {
  items: OrderLine[]
  subtotal: number
  shippingFee: number
  total: number
  reviewHash: string
}
export interface Order extends Omit<Review, 'reviewHash'> {
  id: number
  status: string
  createdAt: string
  reservationExpiresAt: string
}
export interface DeliveryOptions {
  pickupFee: number
  centralFee: number
  neighborhoodsFee: number
}
export class OrderError extends Error {
  constructor(
    public status: number,
    public code: string,
    message: string,
  ) {
    super(message)
  }
}
export async function orderRequest<T>(path: string, options: RequestInit = {}): Promise<T> {
  let response: Response
  try {
    response = await fetch(path, { ...options, credentials: 'same-origin', cache: 'no-store' })
  } catch {
    throw new OrderError(
      0,
      'NETWORK_ERROR',
      'Não foi possível confirmar a resposta do servidor. Tente novamente; a mesma confirmação será reutilizada para evitar duplicidade.',
    )
  }
  if (!response.ok) {
    const body = (await response.json().catch(() => ({}))) as { error?: string; message?: string }
    throw new OrderError(
      response.status,
      body.error ?? 'UNKNOWN_ERROR',
      body.message ?? 'Não foi possível concluir a operação. Tente novamente.',
    )
  }
  return (await response.json()) as T
}
export function postOptions(csrfToken: string, body?: object, key?: string): RequestInit {
  return {
    method: 'POST',
    headers: {
      'X-CSRF-Token': csrfToken,
      ...(body ? { 'Content-Type': 'application/json; charset=utf-8' } : {}),
      ...(key ? { 'Idempotency-Key': key } : {}),
    },
    ...(body ? { body: JSON.stringify(body) } : {}),
  }
}
export function confirmationKey(userId: number) {
  const name = `casa.checkout.key.${userId}`
  try {
    let key = sessionStorage.getItem(name)
    if (!key || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(key)) {
      key = crypto.randomUUID()
      sessionStorage.setItem(name, key)
    }
    return key
  } catch {
    throw new Error(
      'Permita o armazenamento temporário do navegador para confirmar o pedido com proteção contra duplicidade.',
    )
  }
}
export function clearConfirmationKey(userId: number) {
  try {
    sessionStorage.removeItem(`casa.checkout.key.${userId}`)
  } catch {}
}
export function useOrderData<T>(path: string, userId?: number) {
  const [revision, setRevision] = useState(0)
  const generation = useRef(0)
  const [state, setState] = useState<{ data: T | null; error: OrderError | null; loading: boolean }>({
    data: null,
    error: null,
    loading: true,
  })
  useEffect(() => {
    let active = true
    const current = ++generation.current
    setState({ data: null, error: null, loading: true })
    if (userId)
      void orderRequest<T>(path)
        .then((data) => {
          if (active && current === generation.current) setState({ data, error: null, loading: false })
        })
        .catch((error) => {
          if (active && current === generation.current) setState({ data: null, error, loading: false })
        })
    return () => {
      active = false
    }
  }, [path, revision, userId])
  return {
    ...state,
    refresh: () => setRevision((value) => value + 1),
    replace: (data: T) => {
      generation.current++
      setState({ data, error: null, loading: false })
    },
  }
}
export const orderStatus: Record<string, string> = {
  PENDING_PAYMENT: 'Aguardando pagamento',
  CONFIRMED: 'Confirmado',
  PREPARING: 'Em preparação',
  READY_FOR_PICKUP: 'Pronto para retirada',
  READY_FOR_DELIVERY: 'Pronto para entrega',
  OUT_FOR_DELIVERY: 'Em entrega',
  COMPLETED: 'Concluído',
  CANCELLED: 'Cancelado',
  EXPIRED: 'Reserva expirada',
}
export const orderDate = (value: string) =>
  new Intl.DateTimeFormat('pt-BR', { dateStyle: 'short', timeStyle: 'short', timeZone: 'America/Sao_Paulo' }).format(
    new Date(value),
  )
