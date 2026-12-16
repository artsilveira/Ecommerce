import type { Order } from './orders'

export interface PaymentAttempt {
  id: number
  orderId: number
  paymentMethod: 'PIX' | 'CARD' | 'WALLET'
  status: 'APPROVED' | 'DECLINED'
  amount: number
  failureCode?: string
  createdAt: string
  provider: 'SIMULATED' | 'MERCADO_PAGO'
}
export interface PaymentSubmission {
  payment: PaymentAttempt
  order: Order
  replayed: boolean
}
const storageName = (userId: number, orderId: number) => `casa.payment.key.${userId}.${orderId}`
export function paymentKey(userId: number, orderId: number) {
  try {
    const name = storageName(userId, orderId)
    let key = sessionStorage.getItem(name)
    if (!key || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(key)) {
      key = crypto.randomUUID()
      sessionStorage.setItem(name, key)
    }
    return key
  } catch {
    throw new Error(
      'Permita o armazenamento temporário do navegador para simular o pagamento com proteção contra duplicidade.',
    )
  }
}
export function clearPaymentKey(userId: number, orderId: number) {
  try {
    sessionStorage.removeItem(storageName(userId, orderId))
  } catch {}
}
export type PaymentProvider = 'SIMULATED' | 'MERCADO_PAGO'
let providerRequest: Promise<PaymentProvider> | null = null
export function loadPaymentProvider() {
  providerRequest ??= fetch('/api/payments/settings', { credentials: 'same-origin', cache: 'no-store' })
    .then((response) => (response.ok ? response.json() : Promise.reject(new Error(String(response.status)))))
    .then((body: { provider: PaymentProvider }) => body.provider)
    .catch((error) => {
      providerRequest = null
      throw error
    })
  return providerRequest
}
export const paymentMethodLabel = (payment: Pick<PaymentAttempt, 'paymentMethod' | 'provider'>) =>
  payment.paymentMethod === 'PIX'
    ? 'Pix'
    : payment.paymentMethod === 'WALLET'
      ? 'Saldo Mercado Pago'
      : payment.provider === 'MERCADO_PAGO'
        ? 'Cartão'
        : 'Cartão à vista'
