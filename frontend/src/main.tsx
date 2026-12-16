import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import './styles.css'

const paymentReturn = /^\/pagamento\/(\d+)\/?$/.exec(window.location.pathname)
const customOrderReturn = /^\/pagamento\/encomenda\/(\d+)\/?$/.exec(window.location.pathname)
if (paymentReturn) window.history.replaceState(null, '', `/#order/${paymentReturn[1]}`)
else if (customOrderReturn) window.history.replaceState(null, '', `/#custom-order/${customOrderReturn[1]}`)

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
