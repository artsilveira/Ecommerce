-- Executar no pgAdmin, conectado ao banco casa_das_molduras como proprietário.
-- Permissões adicionais para checkout, cancelamento e expiração de reservas.
GRANT SELECT ON TABLE public.orders, public.order_items TO ecommerce_app;
GRANT INSERT (user_id, fulfillment_method, recipient_name, delivery_zone, delivery_address, subtotal, shipping_fee, total, idempotency_key, request_hash)
    ON TABLE public.orders TO ecommerce_app;
GRANT UPDATE (status) ON TABLE public.orders TO ecommerce_app;
GRANT INSERT (order_id, product_variant_id, product_name, sku, material, finish, width_cm, height_cm, measurement_reference, quantity, unit_price)
    ON TABLE public.order_items TO ecommerce_app;
GRANT UPDATE (reserved_quantity) ON TABLE public.product_variants TO ecommerce_app;
GRANT INSERT (product_variant_id, order_id, performed_by, movement_type, stock_delta, reserved_delta, reason, operation_key)
    ON TABLE public.stock_movements TO ecommerce_app;
GRANT INSERT (order_id, performed_by, previous_status, new_status, reason, operation_key)
    ON TABLE public.order_history TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.orders_id_seq, public.order_items_id_seq,
    public.stock_movements_id_seq, public.order_history_id_seq TO ecommerce_app;
