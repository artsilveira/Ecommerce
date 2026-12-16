BEGIN;
CREATE TABLE public.counter_sales (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    performed_by bigint NOT NULL REFERENCES public.users(id) ON DELETE RESTRICT,
    customer_name varchar(150),
    payment_method varchar(20) NOT NULL,
    total numeric(12,2) NOT NULL,
    notes varchar(500),
    idempotency_key uuid NOT NULL,
    request_hash varchar(64) NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT counter_sales_payment_method_check CHECK (payment_method IN ('CASH', 'PIX', 'CARD')),
    CONSTRAINT counter_sales_total_check CHECK (total > 0),
    CONSTRAINT counter_sales_customer_name_check CHECK (customer_name IS NULL OR length(trim(customer_name)) > 0),
    CONSTRAINT counter_sales_notes_check CHECK (notes IS NULL OR length(trim(notes)) > 0),
    CONSTRAINT counter_sales_idempotency_key_key UNIQUE (idempotency_key)
);
CREATE INDEX idx_counter_sales_created_at ON public.counter_sales (created_at DESC, id DESC);
CREATE TABLE public.counter_sale_items (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    counter_sale_id bigint NOT NULL REFERENCES public.counter_sales(id) ON DELETE RESTRICT,
    product_variant_id bigint NOT NULL REFERENCES public.product_variants(id) ON DELETE RESTRICT,
    product_name varchar(160) NOT NULL,
    sku varchar(80) NOT NULL,
    finish varchar(120) NOT NULL,
    width_cm numeric(8,2) NOT NULL,
    height_cm numeric(8,2) NOT NULL,
    measurement_reference varchar(20) NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(12,2) NOT NULL,
    line_total numeric(12,2) GENERATED ALWAYS AS (quantity * unit_price) STORED,
    CONSTRAINT counter_sale_items_quantity_check CHECK (quantity > 0),
    CONSTRAINT counter_sale_items_unit_price_check CHECK (unit_price > 0),
    CONSTRAINT counter_sale_items_measurement_reference_check CHECK (measurement_reference IN ('INTERNAL', 'EXTERNAL')),
    CONSTRAINT counter_sale_items_sale_variant_key UNIQUE (counter_sale_id, product_variant_id)
);
CREATE INDEX idx_counter_sale_items_product_variant_id ON public.counter_sale_items (product_variant_id);
ALTER TABLE public.stock_movements ADD COLUMN counter_sale_id bigint REFERENCES public.counter_sales(id) ON DELETE RESTRICT;
CREATE INDEX idx_stock_movements_counter_sale_id ON public.stock_movements (counter_sale_id);
ALTER TABLE public.stock_movements DROP CONSTRAINT stock_movements_movement_type_check;
ALTER TABLE public.stock_movements ADD CONSTRAINT stock_movements_movement_type_check CHECK (movement_type IN ('INITIAL_STOCK', 'RESTOCK', 'RESERVATION', 'RESERVATION_RELEASE', 'SALE', 'RETURN', 'ADJUSTMENT', 'COUNTER_SALE'));
ALTER TABLE public.stock_movements DROP CONSTRAINT stock_movements_type_check;
ALTER TABLE public.stock_movements ADD CONSTRAINT stock_movements_type_check CHECK (
    (movement_type IN ('INITIAL_STOCK', 'RESTOCK', 'RETURN') AND stock_delta > 0 AND reserved_delta = 0)
    OR (movement_type = 'RESERVATION' AND stock_delta = 0 AND reserved_delta > 0)
    OR (movement_type = 'RESERVATION_RELEASE' AND stock_delta = 0 AND reserved_delta < 0)
    OR (movement_type = 'SALE' AND stock_delta < 0 AND reserved_delta = stock_delta)
    OR (movement_type = 'ADJUSTMENT' AND stock_delta <> 0 AND reserved_delta = 0)
    OR (movement_type = 'COUNTER_SALE' AND stock_delta < 0 AND reserved_delta = 0));
ALTER TABLE public.stock_movements ADD CONSTRAINT stock_movements_counter_sale_check CHECK ((movement_type = 'COUNTER_SALE') = (counter_sale_id IS NOT NULL) AND (counter_sale_id IS NULL OR order_id IS NULL));
GRANT SELECT ON public.counter_sales, public.counter_sale_items TO ecommerce_app;
GRANT INSERT (performed_by, customer_name, payment_method, total, notes, idempotency_key, request_hash) ON public.counter_sales TO ecommerce_app;
GRANT INSERT (counter_sale_id, product_variant_id, product_name, sku, finish, width_cm, height_cm, measurement_reference, quantity, unit_price) ON public.counter_sale_items TO ecommerce_app;
GRANT INSERT (counter_sale_id) ON public.stock_movements TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.counter_sales_id_seq, public.counter_sale_items_id_seq TO ecommerce_app;
COMMIT;
