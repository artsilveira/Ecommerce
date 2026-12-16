import { useEffect, useState } from 'react'

export interface Category {
  id: number
  name: string
  slug: string
}
export interface ProductSummary {
  id: number
  name: string
  slug: string
  category: Category
  startingPrice: number
  available: boolean
  featured: boolean
}
export interface ProductPage {
  items: ProductSummary[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface Variant {
  id: number
  sku: string
  widthCm: number
  heightCm: number
  measurementReference: string
  finish: string
  price: number
  availableQuantity: number
}
export interface ProductDetail {
  id: number
  name: string
  description: string
  material: string
  category: Category
  featured: boolean
  variants: Variant[]
  images: { id: number; imageUrl: string; altText: string; displayOrder: number }[]
}
type Resource<T> = { data: T | null; loading: boolean; error: string | null }

export function useApi<T>(path: string, revision = 0): Resource<T> {
  const [state, setState] = useState<Resource<T>>({ data: null, loading: true, error: null })
  useEffect(() => {
    const controller = new AbortController()
    setState({ data: null, loading: true, error: null })
    async function load() {
      try {
        const response = await fetch(path, { signal: controller.signal, credentials: 'same-origin' })
        if (!response.ok) {
          throw new Error(
            response.status === 404
              ? 'Produto não encontrado.'
              : 'Não foi possível carregar os dados. Confira se o backend está em execução e tente novamente.',
          )
        }
        const data = (await response.json()) as T
        if (!controller.signal.aborted) setState({ data, loading: false, error: null })
      } catch (error) {
        if (!controller.signal.aborted)
          setState({
            data: null,
            loading: false,
            error: error instanceof Error ? error.message : 'Falha ao carregar os dados.',
          })
      }
    }
    void load()
    return () => controller.abort()
  }, [path, revision])
  return state
}
export const currency = (value: number) =>
  new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' }).format(value)
export const dimension = (value: number) => new Intl.NumberFormat('pt-BR', { maximumFractionDigits: 2 }).format(value)
