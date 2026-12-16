import { useEffect, useState } from 'react'

export interface FaqItem {
  question: string
  answer: string
}
export interface StoreInfo {
  name: string
  tagline?: string
  description?: string
  email?: string
  address?: string
  phone?: string
  phoneUrl?: string
  whatsappUrl?: string
  instagramUrl?: string
  mapUrl?: string
  hours?: string
  faq: FaqItem[]
}
type StoreState = { data: StoreInfo | null; loading: boolean; error: boolean }

let request: Promise<StoreInfo> | null = null

function loadStore() {
  request ??= fetch('/api/store', { credentials: 'same-origin' })
    .then((response) => {
      if (!response.ok) throw new Error(String(response.status))
      return response.json() as Promise<StoreInfo>
    })
    .catch((error) => {
      request = null
      throw error
    })
  return request
}

export function useStoreInfo(revision = 0) {
  const [state, setState] = useState<StoreState>({ data: null, loading: true, error: false })
  useEffect(() => {
    let active = true
    setState((current) => ({ data: current.data, loading: true, error: false }))
    loadStore()
      .then((data) => {
        if (active) setState({ data, loading: false, error: false })
      })
      .catch(() => {
        if (active) setState({ data: null, loading: false, error: true })
      })
    return () => {
      active = false
    }
  }, [revision])
  return state
}
