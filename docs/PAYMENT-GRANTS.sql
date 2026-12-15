-- Executar no pgAdmin, no banco casa_das_molduras como proprietário.
-- Complementa CHECKOUT-GRANTS.sql para pagamentos exclusivamente simulados.
GRANT SELECT ON TABLE public.payment_attempts TO ecommerce_app;
GRANT INSERT (order_id, payment_method, status, amount, idempotency_key, request_hash, failure_code)
    ON TABLE public.payment_attempts TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.payment_attempts_id_seq TO ecommerce_app;
GRANT UPDATE (stock_quantity) ON TABLE public.product_variants TO ecommerce_app;
