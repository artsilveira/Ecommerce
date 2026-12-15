import type { Order } from './orders'

export interface PaymentAttempt { id: number; orderId: number; paymentMethod: 'PIX' | 'CARD'; status: 'APPROVED' | 'DECLINED'; amount: number; failureCode?: string; createdAt: string }
export interface PaymentSubmission { payment: PaymentAttempt; order: Order; replayed: boolean }
const storageName = (userId: number, orderId: number) => `casa.payment.key.${userId}.${orderId}`
export function paymentKey(userId: number, orderId: number) {
  try {
    const name = storageName(userId, orderId)
    let key = sessionStorage.getItem(name)
    if (!key || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(key)) { key = crypto.randomUUID(); sessionStorage.setItem(name, key) }
    return key
  } catch { throw new Error('Permita o armazenamento temporário do navegador para simular o pagamento com proteção contra duplicidade.') }
}
export function clearPaymentKey(userId: number, orderId: number) { try { sessionStorage.removeItem(storageName(userId, orderId)) } catch { /* Preserve replay protection if the storage cannot be modified. */ } }
