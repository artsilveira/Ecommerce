-- Executar no pgAdmin em casa_das_molduras com conexão de proprietário.
-- Complementa CHECKOUT-GRANTS.sql e PAYMENT-GRANTS.sql.
-- Leitura necessária para histórico e recuperação idempotente dos ajustes.
GRANT SELECT ON TABLE public.stock_movements TO ecommerce_app;
