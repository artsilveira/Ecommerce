BEGIN;

CREATE TABLE public.categories (
    id bigint NOT NULL,
    name character varying(100) NOT NULL,
    slug character varying(120) NOT NULL,
    is_active boolean DEFAULT true NOT NULL
);

ALTER TABLE public.categories ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.categories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.counter_sale_items (
    id bigint NOT NULL,
    counter_sale_id bigint NOT NULL,
    product_variant_id bigint NOT NULL,
    product_name character varying(160) NOT NULL,
    sku character varying(80) NOT NULL,
    finish character varying(120) NOT NULL,
    width_cm numeric(8,2) NOT NULL,
    height_cm numeric(8,2) NOT NULL,
    measurement_reference character varying(20) NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(12,2) NOT NULL,
    line_total numeric(12,2) GENERATED ALWAYS AS (((quantity)::numeric * unit_price)) STORED,
    CONSTRAINT counter_sale_items_measurement_reference_check CHECK (((measurement_reference)::text = ANY ((ARRAY['INTERNAL'::character varying, 'EXTERNAL'::character varying])::text[]))),
    CONSTRAINT counter_sale_items_quantity_check CHECK ((quantity > 0)),
    CONSTRAINT counter_sale_items_unit_price_check CHECK ((unit_price > (0)::numeric))
);

ALTER TABLE public.counter_sale_items ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.counter_sale_items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.counter_sales (
    id bigint NOT NULL,
    performed_by bigint NOT NULL,
    customer_name character varying(150),
    payment_method character varying(20) NOT NULL,
    total numeric(12,2) NOT NULL,
    notes character varying(500),
    idempotency_key uuid NOT NULL,
    request_hash character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT counter_sales_customer_name_check CHECK (((customer_name IS NULL) OR (length(TRIM(BOTH FROM customer_name)) > 0))),
    CONSTRAINT counter_sales_notes_check CHECK (((notes IS NULL) OR (length(TRIM(BOTH FROM notes)) > 0))),
    CONSTRAINT counter_sales_payment_method_check CHECK (((payment_method)::text = ANY ((ARRAY['CASH'::character varying, 'PIX'::character varying, 'CARD'::character varying])::text[]))),
    CONSTRAINT counter_sales_total_check CHECK ((total > (0)::numeric))
);

ALTER TABLE public.counter_sales ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.counter_sales_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.custom_order_history (
    id bigint NOT NULL,
    custom_order_id bigint NOT NULL,
    performed_by bigint,
    previous_status character varying(30),
    new_status character varying(30) NOT NULL,
    reason text NOT NULL,
    operation_key uuid NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT custom_order_history_new_status_check CHECK (((new_status)::text = ANY ((ARRAY['AWAITING_DEPOSIT'::character varying, 'IN_PRODUCTION'::character varying, 'AWAITING_BALANCE'::character varying, 'READY_FOR_PICKUP'::character varying, 'READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT custom_order_history_previous_status_check CHECK (((previous_status IS NULL) OR ((previous_status)::text = ANY ((ARRAY['AWAITING_DEPOSIT'::character varying, 'IN_PRODUCTION'::character varying, 'AWAITING_BALANCE'::character varying, 'READY_FOR_PICKUP'::character varying, 'READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying])::text[])))),
    CONSTRAINT custom_order_history_reason_check CHECK ((length(TRIM(BOTH FROM reason)) > 0)),
    CONSTRAINT custom_order_history_status_change_check CHECK ((((previous_status IS NULL) AND ((new_status)::text = 'AWAITING_DEPOSIT'::text)) OR ((previous_status IS NOT NULL) AND ((previous_status)::text <> (new_status)::text))))
);

ALTER TABLE public.custom_order_history ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.custom_order_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.custom_order_payments (
    id bigint NOT NULL,
    custom_order_id bigint NOT NULL,
    installment_type character varying(20) NOT NULL,
    payment_method character varying(20) NOT NULL,
    status character varying(20) NOT NULL,
    amount numeric(12,2) NOT NULL,
    idempotency_key uuid NOT NULL,
    request_hash character varying(64) NOT NULL,
    failure_code character varying(50),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT custom_order_payments_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT custom_order_payments_failure_check CHECK (((((status)::text = 'APPROVED'::text) AND (failure_code IS NULL)) OR (((status)::text = 'DECLINED'::text) AND (failure_code IS NOT NULL) AND (length(TRIM(BOTH FROM failure_code)) > 0)))),
    CONSTRAINT custom_order_payments_installment_type_check CHECK (((installment_type)::text = ANY ((ARRAY['DEPOSIT'::character varying, 'BALANCE'::character varying])::text[]))),
    CONSTRAINT custom_order_payments_payment_method_check CHECK (((payment_method)::text = ANY ((ARRAY['PIX'::character varying, 'CARD'::character varying])::text[]))),
    CONSTRAINT custom_order_payments_status_check CHECK (((status)::text = ANY ((ARRAY['APPROVED'::character varying, 'DECLINED'::character varying])::text[])))
);

ALTER TABLE public.custom_order_payments ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.custom_order_payments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.custom_orders (
    id bigint NOT NULL,
    quote_id bigint NOT NULL,
    quote_revision_id bigint NOT NULL,
    status character varying(30) DEFAULT 'AWAITING_DEPOSIT'::character varying NOT NULL,
    fulfillment_method character varying(20) NOT NULL,
    recipient_name character varying(150) NOT NULL,
    delivery_address text,
    delivery_zone character varying(30),
    production_price numeric(12,2) NOT NULL,
    shipping_fee numeric(12,2) DEFAULT 0 NOT NULL,
    total numeric(12,2) NOT NULL,
    deposit_percentage numeric(5,2) NOT NULL,
    deposit_amount numeric(12,2) GENERATED ALWAYS AS (round(((total * deposit_percentage) / (100)::numeric), 2)) STORED,
    balance_amount numeric(12,2) GENERATED ALWAYS AS ((total - round(((total * deposit_percentage) / (100)::numeric), 2))) STORED,
    production_days integer NOT NULL,
    accepted_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    production_started_at timestamp with time zone,
    idempotency_key uuid,
    request_hash character varying(64),
    CONSTRAINT custom_orders_amounts_check CHECK ((((deposit_amount IS NULL) AND (balance_amount IS NULL)) OR ((deposit_amount > (0)::numeric) AND (balance_amount >= (0)::numeric) AND ((deposit_amount + balance_amount) = total)))),
    CONSTRAINT custom_orders_deposit_percentage_check CHECK (((deposit_percentage > (0)::numeric) AND (deposit_percentage <= (100)::numeric))),
    CONSTRAINT custom_orders_fulfillment_check CHECK (((((fulfillment_method)::text = 'PICKUP'::text) AND (delivery_address IS NULL) AND (delivery_zone IS NULL) AND (shipping_fee = (0)::numeric)) OR (((fulfillment_method)::text = 'DELIVERY'::text) AND (delivery_address IS NOT NULL) AND (length(TRIM(BOTH FROM delivery_address)) > 0) AND (delivery_zone IS NOT NULL) AND ((delivery_zone)::text = ANY ((ARRAY['CENTRAL'::character varying, 'NEIGHBORHOODS'::character varying])::text[]))))),
    CONSTRAINT custom_orders_fulfillment_method_check CHECK (((fulfillment_method)::text = ANY ((ARRAY['PICKUP'::character varying, 'DELIVERY'::character varying])::text[]))),
    CONSTRAINT custom_orders_production_days_check CHECK ((production_days > 0)),
    CONSTRAINT custom_orders_production_price_check CHECK ((production_price > (0)::numeric)),
    CONSTRAINT custom_orders_production_start_check CHECK (((production_started_at IS NULL) OR (production_started_at >= accepted_at))),
    CONSTRAINT custom_orders_recipient_name_check CHECK ((length(TRIM(BOTH FROM recipient_name)) > 0)),
    CONSTRAINT custom_orders_request_hash_check CHECK (((request_hash IS NULL) OR (length((request_hash)::text) = 64))),
    CONSTRAINT custom_orders_shipping_fee_check CHECK ((shipping_fee >= (0)::numeric)),
    CONSTRAINT custom_orders_status_check CHECK (((status)::text = ANY ((ARRAY['AWAITING_DEPOSIT'::character varying, 'IN_PRODUCTION'::character varying, 'AWAITING_BALANCE'::character varying, 'READY_FOR_PICKUP'::character varying, 'READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT custom_orders_status_fulfillment_check CHECK (((((status)::text <> 'READY_FOR_PICKUP'::text) OR ((fulfillment_method)::text = 'PICKUP'::text)) AND (((status)::text <> ALL ((ARRAY['READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying])::text[])) OR ((fulfillment_method)::text = 'DELIVERY'::text)))),
    CONSTRAINT custom_orders_total_check CHECK ((total = (production_price + shipping_fee)))
);

ALTER TABLE public.custom_orders ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.custom_orders_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.order_history (
    id bigint NOT NULL,
    order_id bigint NOT NULL,
    performed_by bigint,
    previous_status character varying(30),
    new_status character varying(30) NOT NULL,
    reason text NOT NULL,
    operation_key uuid NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT order_history_new_status_check CHECK (((new_status)::text = ANY ((ARRAY['PENDING_PAYMENT'::character varying, 'CONFIRMED'::character varying, 'PREPARING'::character varying, 'READY_FOR_PICKUP'::character varying, 'READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT order_history_previous_status_check CHECK (((previous_status IS NULL) OR ((previous_status)::text = ANY ((ARRAY['PENDING_PAYMENT'::character varying, 'CONFIRMED'::character varying, 'PREPARING'::character varying, 'READY_FOR_PICKUP'::character varying, 'READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying, 'EXPIRED'::character varying])::text[])))),
    CONSTRAINT order_history_reason_check CHECK ((length(TRIM(BOTH FROM reason)) > 0)),
    CONSTRAINT order_history_status_change_check CHECK ((((previous_status IS NULL) AND ((new_status)::text = 'PENDING_PAYMENT'::text)) OR ((previous_status IS NOT NULL) AND ((previous_status)::text <> (new_status)::text))))
);

ALTER TABLE public.order_history ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.order_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.order_items (
    id bigint NOT NULL,
    order_id bigint NOT NULL,
    product_variant_id bigint NOT NULL,
    product_name character varying(160) NOT NULL,
    sku character varying(80) NOT NULL,
    material character varying(120) NOT NULL,
    finish character varying(120) NOT NULL,
    width_cm numeric(8,2) NOT NULL,
    height_cm numeric(8,2) NOT NULL,
    measurement_reference character varying(20) NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(12,2) NOT NULL,
    line_total numeric(12,2) GENERATED ALWAYS AS (((quantity)::numeric * unit_price)) STORED,
    CONSTRAINT order_items_height_cm_check CHECK ((height_cm > (0)::numeric)),
    CONSTRAINT order_items_measurement_reference_check CHECK (((measurement_reference)::text = ANY ((ARRAY['INTERNAL'::character varying, 'EXTERNAL'::character varying])::text[]))),
    CONSTRAINT order_items_quantity_check CHECK ((quantity > 0)),
    CONSTRAINT order_items_unit_price_check CHECK ((unit_price > (0)::numeric)),
    CONSTRAINT order_items_width_cm_check CHECK ((width_cm > (0)::numeric))
);

ALTER TABLE public.order_items ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.order_items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.orders (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    status character varying(30) DEFAULT 'PENDING_PAYMENT'::character varying NOT NULL,
    fulfillment_method character varying(20) NOT NULL,
    recipient_name character varying(150) NOT NULL,
    delivery_address text,
    delivery_zone character varying(30),
    subtotal numeric(12,2) NOT NULL,
    shipping_fee numeric(12,2) DEFAULT 0 NOT NULL,
    total numeric(12,2) NOT NULL,
    idempotency_key uuid NOT NULL,
    request_hash character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    reservation_expires_at timestamp with time zone DEFAULT (CURRENT_TIMESTAMP + '00:30:00'::interval) NOT NULL,
    CONSTRAINT orders_fulfillment_check CHECK (((((fulfillment_method)::text = 'PICKUP'::text) AND (delivery_address IS NULL) AND (delivery_zone IS NULL) AND (shipping_fee = (0)::numeric)) OR (((fulfillment_method)::text = 'DELIVERY'::text) AND (delivery_address IS NOT NULL) AND (length(TRIM(BOTH FROM delivery_address)) > 0) AND (delivery_zone IS NOT NULL) AND ((delivery_zone)::text = ANY ((ARRAY['CENTRAL'::character varying, 'NEIGHBORHOODS'::character varying])::text[]))))),
    CONSTRAINT orders_fulfillment_method_check CHECK (((fulfillment_method)::text = ANY ((ARRAY['PICKUP'::character varying, 'DELIVERY'::character varying])::text[]))),
    CONSTRAINT orders_recipient_name_check CHECK ((length(TRIM(BOTH FROM recipient_name)) > 0)),
    CONSTRAINT orders_reservation_expiration_check CHECK ((reservation_expires_at > created_at)),
    CONSTRAINT orders_shipping_fee_check CHECK ((shipping_fee >= (0)::numeric)),
    CONSTRAINT orders_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING_PAYMENT'::character varying, 'CONFIRMED'::character varying, 'PREPARING'::character varying, 'READY_FOR_PICKUP'::character varying, 'READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT orders_status_fulfillment_check CHECK (((((status)::text <> 'READY_FOR_PICKUP'::text) OR ((fulfillment_method)::text = 'PICKUP'::text)) AND (((status)::text <> ALL ((ARRAY['READY_FOR_DELIVERY'::character varying, 'OUT_FOR_DELIVERY'::character varying])::text[])) OR ((fulfillment_method)::text = 'DELIVERY'::text)))),
    CONSTRAINT orders_subtotal_check CHECK ((subtotal > (0)::numeric)),
    CONSTRAINT orders_total_check CHECK ((total = (subtotal + shipping_fee)))
);

ALTER TABLE public.orders ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.orders_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.password_reset_tokens (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    token_hash character varying(64) NOT NULL,
    requested_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    used_at timestamp with time zone,
    invalidated_at timestamp with time zone,
    CONSTRAINT password_reset_tokens_expiration_check CHECK ((expires_at > requested_at)),
    CONSTRAINT password_reset_tokens_invalidated_check CHECK (((invalidated_at IS NULL) OR (invalidated_at >= requested_at))),
    CONSTRAINT password_reset_tokens_single_end_check CHECK (((used_at IS NULL) OR (invalidated_at IS NULL))),
    CONSTRAINT password_reset_tokens_token_hash_check CHECK (((token_hash)::text ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT password_reset_tokens_used_check CHECK (((used_at IS NULL) OR (used_at >= requested_at)))
);

ALTER TABLE public.password_reset_tokens ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.password_reset_tokens_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.payment_attempts (
    id bigint NOT NULL,
    order_id bigint NOT NULL,
    payment_method character varying(20) NOT NULL,
    status character varying(20) NOT NULL,
    amount numeric(12,2) NOT NULL,
    idempotency_key uuid NOT NULL,
    request_hash character varying(64) NOT NULL,
    failure_code character varying(50),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT payment_attempts_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT payment_attempts_failure_check CHECK (((((status)::text = 'APPROVED'::text) AND (failure_code IS NULL)) OR (((status)::text = 'DECLINED'::text) AND (failure_code IS NOT NULL) AND (length(TRIM(BOTH FROM failure_code)) > 0)))),
    CONSTRAINT payment_attempts_payment_method_check CHECK (((payment_method)::text = ANY ((ARRAY['PIX'::character varying, 'CARD'::character varying])::text[]))),
    CONSTRAINT payment_attempts_status_check CHECK (((status)::text = ANY ((ARRAY['APPROVED'::character varying, 'DECLINED'::character varying])::text[])))
);

ALTER TABLE public.payment_attempts ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.payment_attempts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.product_images (
    id bigint NOT NULL,
    product_id bigint NOT NULL,
    image_url text NOT NULL,
    alt_text character varying(250) NOT NULL,
    display_order integer NOT NULL,
    CONSTRAINT product_images_display_order_check CHECK ((display_order >= 0))
);

ALTER TABLE public.product_images ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.product_images_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.product_variants (
    id bigint NOT NULL,
    product_id bigint NOT NULL,
    sku character varying(80) NOT NULL,
    width_cm numeric(8,2) NOT NULL,
    height_cm numeric(8,2) NOT NULL,
    measurement_reference character varying(20) NOT NULL,
    finish character varying(120) NOT NULL,
    price numeric(12,2) NOT NULL,
    stock_quantity integer DEFAULT 0 NOT NULL,
    reserved_quantity integer DEFAULT 0 NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    CONSTRAINT product_variants_check CHECK (((reserved_quantity >= 0) AND (reserved_quantity <= stock_quantity))),
    CONSTRAINT product_variants_height_cm_check CHECK ((height_cm > (0)::numeric)),
    CONSTRAINT product_variants_measurement_reference_check CHECK (((measurement_reference)::text = ANY ((ARRAY['INTERNAL'::character varying, 'EXTERNAL'::character varying])::text[]))),
    CONSTRAINT product_variants_price_check CHECK ((price > (0)::numeric)),
    CONSTRAINT product_variants_stock_quantity_check CHECK ((stock_quantity >= 0)),
    CONSTRAINT product_variants_width_cm_check CHECK ((width_cm > (0)::numeric))
);

ALTER TABLE public.product_variants ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.product_variants_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.products (
    id bigint NOT NULL,
    category_id bigint NOT NULL,
    name character varying(160) NOT NULL,
    slug character varying(180) NOT NULL,
    description text NOT NULL,
    material character varying(120) NOT NULL,
    is_featured boolean DEFAULT false NOT NULL,
    is_active boolean DEFAULT false NOT NULL
);

ALTER TABLE public.products ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.products_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.quote_revisions (
    id bigint NOT NULL,
    quote_id bigint NOT NULL,
    created_by bigint NOT NULL,
    revision_number integer NOT NULL,
    specifications text NOT NULL,
    cost_breakdown text NOT NULL,
    production_price numeric(12,2) NOT NULL,
    production_days integer NOT NULL,
    deposit_percentage numeric(5,2) DEFAULT 50.00 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    valid_until timestamp with time zone DEFAULT (CURRENT_TIMESTAMP + '7 days'::interval) NOT NULL,
    CONSTRAINT quote_revisions_cost_breakdown_check CHECK ((length(TRIM(BOTH FROM cost_breakdown)) > 0)),
    CONSTRAINT quote_revisions_deposit_percentage_check CHECK (((deposit_percentage > (0)::numeric) AND (deposit_percentage <= (100)::numeric))),
    CONSTRAINT quote_revisions_production_days_check CHECK ((production_days > 0)),
    CONSTRAINT quote_revisions_production_price_check CHECK ((production_price > (0)::numeric)),
    CONSTRAINT quote_revisions_revision_number_check CHECK ((revision_number > 0)),
    CONSTRAINT quote_revisions_specifications_check CHECK ((length(TRIM(BOTH FROM specifications)) > 0)),
    CONSTRAINT quote_revisions_validity_check CHECK ((valid_until > created_at))
);

ALTER TABLE public.quote_revisions ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.quote_revisions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.quotes (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    product_type character varying(20) NOT NULL,
    width_cm numeric(8,2) NOT NULL,
    height_cm numeric(8,2) NOT NULL,
    measurement_reference character varying(20) NOT NULL,
    desired_finish character varying(120) NOT NULL,
    requires_printing boolean DEFAULT false NOT NULL,
    notes text DEFAULT ''::text NOT NULL,
    status character varying(20) DEFAULT 'RECEIVED'::character varying NOT NULL,
    cancellation_reason text,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    idempotency_key uuid,
    CONSTRAINT quotes_cancellation_reason_check CHECK (((((status)::text = 'CANCELLED'::text) AND (cancellation_reason IS NOT NULL) AND (length(TRIM(BOTH FROM cancellation_reason)) > 0)) OR (((status)::text <> 'CANCELLED'::text) AND (cancellation_reason IS NULL)))),
    CONSTRAINT quotes_desired_finish_check CHECK ((length(TRIM(BOTH FROM desired_finish)) > 0)),
    CONSTRAINT quotes_height_cm_check CHECK ((height_cm > (0)::numeric)),
    CONSTRAINT quotes_measurement_reference_check CHECK (((measurement_reference)::text = ANY ((ARRAY['INTERNAL'::character varying, 'EXTERNAL'::character varying])::text[]))),
    CONSTRAINT quotes_printing_check CHECK ((((product_type)::text <> 'MIRROR'::text) OR (requires_printing = false))),
    CONSTRAINT quotes_product_type_check CHECK (((product_type)::text = ANY ((ARRAY['FRAME'::character varying, 'ARTWORK'::character varying, 'MIRROR'::character varying])::text[]))),
    CONSTRAINT quotes_status_check CHECK (((status)::text = ANY ((ARRAY['RECEIVED'::character varying, 'UNDER_REVIEW'::character varying, 'RESPONDED'::character varying, 'APPROVED'::character varying, 'EXPIRED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT quotes_width_cm_check CHECK ((width_cm > (0)::numeric))
);

ALTER TABLE public.quotes ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.quotes_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.refunds (
    id bigint NOT NULL,
    payment_attempt_id bigint,
    custom_order_payment_id bigint,
    support_request_id bigint,
    performed_by bigint NOT NULL,
    amount numeric(12,2) NOT NULL,
    reason text NOT NULL,
    status character varying(20) NOT NULL,
    failure_code character varying(50),
    idempotency_key uuid NOT NULL,
    request_hash character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT refunds_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT refunds_failure_check CHECK (((((status)::text = 'APPROVED'::text) AND (failure_code IS NULL)) OR (((status)::text = 'DECLINED'::text) AND (failure_code IS NOT NULL) AND (length(TRIM(BOTH FROM failure_code)) > 0)))),
    CONSTRAINT refunds_payment_target_check CHECK ((((payment_attempt_id IS NOT NULL) AND (custom_order_payment_id IS NULL)) OR ((payment_attempt_id IS NULL) AND (custom_order_payment_id IS NOT NULL)))),
    CONSTRAINT refunds_reason_check CHECK ((length(TRIM(BOTH FROM reason)) > 0)),
    CONSTRAINT refunds_status_check CHECK (((status)::text = ANY ((ARRAY['APPROVED'::character varying, 'DECLINED'::character varying])::text[])))
);

ALTER TABLE public.refunds ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.refunds_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.sessions (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    token_hash character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    CONSTRAINT sessions_expiration_check CHECK ((expires_at > created_at)),
    CONSTRAINT sessions_revocation_check CHECK (((revoked_at IS NULL) OR (revoked_at >= created_at)))
);

ALTER TABLE public.sessions ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.sessions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.stock_movements (
    id bigint NOT NULL,
    product_variant_id bigint NOT NULL,
    order_id bigint,
    performed_by bigint,
    movement_type character varying(30) NOT NULL,
    stock_delta integer NOT NULL,
    reserved_delta integer NOT NULL,
    reason text NOT NULL,
    operation_key uuid NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    counter_sale_id bigint,
    CONSTRAINT stock_movements_counter_sale_check CHECK (((((movement_type)::text = 'COUNTER_SALE'::text) = (counter_sale_id IS NOT NULL)) AND ((counter_sale_id IS NULL) OR (order_id IS NULL)))),
    CONSTRAINT stock_movements_movement_type_check CHECK (((movement_type)::text = ANY ((ARRAY['INITIAL_STOCK'::character varying, 'RESTOCK'::character varying, 'RESERVATION'::character varying, 'RESERVATION_RELEASE'::character varying, 'SALE'::character varying, 'RETURN'::character varying, 'ADJUSTMENT'::character varying, 'COUNTER_SALE'::character varying])::text[]))),
    CONSTRAINT stock_movements_nonzero_check CHECK (((stock_delta <> 0) OR (reserved_delta <> 0))),
    CONSTRAINT stock_movements_reason_check CHECK ((length(TRIM(BOTH FROM reason)) > 0)),
    CONSTRAINT stock_movements_type_check CHECK (((((movement_type)::text = ANY ((ARRAY['INITIAL_STOCK'::character varying, 'RESTOCK'::character varying, 'RETURN'::character varying])::text[])) AND (stock_delta > 0) AND (reserved_delta = 0)) OR (((movement_type)::text = 'RESERVATION'::text) AND (stock_delta = 0) AND (reserved_delta > 0)) OR (((movement_type)::text = 'RESERVATION_RELEASE'::text) AND (stock_delta = 0) AND (reserved_delta < 0)) OR (((movement_type)::text = 'SALE'::text) AND (stock_delta < 0) AND (reserved_delta = stock_delta)) OR (((movement_type)::text = 'ADJUSTMENT'::text) AND (stock_delta <> 0) AND (reserved_delta = 0)) OR (((movement_type)::text = 'COUNTER_SALE'::text) AND (stock_delta < 0) AND (reserved_delta = 0))))
);

ALTER TABLE public.stock_movements ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.stock_movements_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.support_requests (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    order_id bigint,
    custom_order_id bigint,
    request_type character varying(20) NOT NULL,
    description text NOT NULL,
    status character varying(20) DEFAULT 'OPEN'::character varying NOT NULL,
    resolution text,
    resolved_by bigint,
    resolved_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    idempotency_key uuid,
    request_hash character varying(64),
    decision_key uuid,
    decision_hash character varying(64),
    CONSTRAINT support_requests_description_check CHECK ((length(TRIM(BOTH FROM description)) > 0)),
    CONSTRAINT support_requests_request_type_check CHECK (((request_type)::text = ANY ((ARRAY['EXCHANGE'::character varying, 'DAMAGE'::character varying, 'CANCELLATION'::character varying, 'CHANGE'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT support_requests_resolution_check CHECK (((((status)::text = ANY ((ARRAY['OPEN'::character varying, 'UNDER_REVIEW'::character varying])::text[])) AND (resolution IS NULL) AND (resolved_by IS NULL) AND (resolved_at IS NULL)) OR (((status)::text = ANY ((ARRAY['RESOLVED'::character varying, 'REJECTED'::character varying])::text[])) AND (resolution IS NOT NULL) AND (length(TRIM(BOTH FROM resolution)) > 0) AND (resolved_by IS NOT NULL) AND (resolved_at IS NOT NULL) AND (resolved_at >= created_at)))),
    CONSTRAINT support_requests_status_check CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'UNDER_REVIEW'::character varying, 'RESOLVED'::character varying, 'REJECTED'::character varying])::text[]))),
    CONSTRAINT support_requests_target_check CHECK ((((order_id IS NOT NULL) AND (custom_order_id IS NULL)) OR ((order_id IS NULL) AND (custom_order_id IS NOT NULL))))
);

ALTER TABLE public.support_requests ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.support_requests_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.users (
    id bigint NOT NULL,
    name character varying(150) NOT NULL,
    email character varying(254) NOT NULL,
    password_hash text NOT NULL,
    role character varying(20) DEFAULT 'CUSTOMER'::character varying NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT users_email_not_blank CHECK ((length(TRIM(BOTH FROM email)) > 0)),
    CONSTRAINT users_name_not_blank CHECK ((length(TRIM(BOTH FROM name)) > 0)),
    CONSTRAINT users_password_hash_not_blank CHECK ((length(TRIM(BOTH FROM password_hash)) > 0)),
    CONSTRAINT users_role_check CHECK (((role)::text = ANY ((ARRAY['CUSTOMER'::character varying, 'ADMIN'::character varying])::text[])))
);

ALTER TABLE public.users ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.users_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE ONLY public.categories
    ADD CONSTRAINT categories_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.categories
    ADD CONSTRAINT categories_slug_key UNIQUE (slug);

ALTER TABLE ONLY public.counter_sale_items
    ADD CONSTRAINT counter_sale_items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.counter_sale_items
    ADD CONSTRAINT counter_sale_items_sale_variant_key UNIQUE (counter_sale_id, product_variant_id);

ALTER TABLE ONLY public.counter_sales
    ADD CONSTRAINT counter_sales_idempotency_key_key UNIQUE (idempotency_key);

ALTER TABLE ONLY public.counter_sales
    ADD CONSTRAINT counter_sales_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.custom_order_history
    ADD CONSTRAINT custom_order_history_operation_key_key UNIQUE (operation_key);

ALTER TABLE ONLY public.custom_order_history
    ADD CONSTRAINT custom_order_history_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.custom_order_payments
    ADD CONSTRAINT custom_order_payments_idempotency_key UNIQUE (custom_order_id, idempotency_key);

ALTER TABLE ONLY public.custom_order_payments
    ADD CONSTRAINT custom_order_payments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.custom_orders
    ADD CONSTRAINT custom_orders_idempotency_key_key UNIQUE (idempotency_key);

ALTER TABLE ONLY public.custom_orders
    ADD CONSTRAINT custom_orders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.custom_orders
    ADD CONSTRAINT custom_orders_quote_id_key UNIQUE (quote_id);

ALTER TABLE ONLY public.order_history
    ADD CONSTRAINT order_history_operation_key_key UNIQUE (operation_key);

ALTER TABLE ONLY public.order_history
    ADD CONSTRAINT order_history_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT order_items_order_variant_key UNIQUE (order_id, product_variant_id);

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT order_items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_user_idempotency_key UNIQUE (user_id, idempotency_key);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_token_hash_key UNIQUE (token_hash);

ALTER TABLE ONLY public.payment_attempts
    ADD CONSTRAINT payment_attempts_idempotency_key UNIQUE (order_id, idempotency_key);

ALTER TABLE ONLY public.payment_attempts
    ADD CONSTRAINT payment_attempts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.product_images
    ADD CONSTRAINT product_images_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.product_images
    ADD CONSTRAINT product_images_product_order_key UNIQUE (product_id, display_order);

ALTER TABLE ONLY public.product_variants
    ADD CONSTRAINT product_variants_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.product_variants
    ADD CONSTRAINT product_variants_sku_key UNIQUE (sku);

ALTER TABLE ONLY public.products
    ADD CONSTRAINT products_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.products
    ADD CONSTRAINT products_slug_key UNIQUE (slug);

ALTER TABLE ONLY public.quote_revisions
    ADD CONSTRAINT quote_revisions_number_key UNIQUE (quote_id, revision_number);

ALTER TABLE ONLY public.quote_revisions
    ADD CONSTRAINT quote_revisions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.quote_revisions
    ADD CONSTRAINT quote_revisions_quote_id_id_key UNIQUE (quote_id, id);

ALTER TABLE ONLY public.quotes
    ADD CONSTRAINT quotes_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.quotes
    ADD CONSTRAINT quotes_user_idempotency_key UNIQUE (user_id, idempotency_key);

ALTER TABLE ONLY public.refunds
    ADD CONSTRAINT refunds_idempotency_key_key UNIQUE (idempotency_key);

ALTER TABLE ONLY public.refunds
    ADD CONSTRAINT refunds_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.sessions
    ADD CONSTRAINT sessions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.sessions
    ADD CONSTRAINT sessions_token_hash_key UNIQUE (token_hash);

ALTER TABLE ONLY public.stock_movements
    ADD CONSTRAINT stock_movements_operation_key_key UNIQUE (operation_key);

ALTER TABLE ONLY public.stock_movements
    ADD CONSTRAINT stock_movements_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.support_requests
    ADD CONSTRAINT support_requests_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);

CREATE INDEX idx_counter_sale_items_product_variant_id ON public.counter_sale_items USING btree (product_variant_id);

CREATE INDEX idx_counter_sales_created_at ON public.counter_sales USING btree (created_at DESC, id DESC);

CREATE INDEX idx_custom_order_history_order ON public.custom_order_history USING btree (custom_order_id, created_at);

CREATE INDEX idx_custom_order_history_order_created_at ON public.custom_order_history USING btree (custom_order_id, created_at, id);

CREATE UNIQUE INDEX idx_custom_order_payments_one_approval ON public.custom_order_payments USING btree (custom_order_id, installment_type) WHERE ((status)::text = 'APPROVED'::text);

CREATE INDEX idx_custom_order_payments_order_created_at ON public.custom_order_payments USING btree (custom_order_id, created_at DESC);

CREATE INDEX idx_custom_orders_status ON public.custom_orders USING btree (status, id DESC);

CREATE INDEX idx_custom_orders_status_accepted_at ON public.custom_orders USING btree (status, accepted_at);

CREATE INDEX idx_order_history_order_created_at ON public.order_history USING btree (order_id, created_at, id);

CREATE INDEX idx_order_items_product_variant_id ON public.order_items USING btree (product_variant_id);

CREATE INDEX idx_orders_pending_expiration ON public.orders USING btree (reservation_expires_at) WHERE ((status)::text = 'PENDING_PAYMENT'::text);

CREATE INDEX idx_orders_user_created_at ON public.orders USING btree (user_id, created_at DESC);

CREATE INDEX idx_password_reset_tokens_user_requested_at ON public.password_reset_tokens USING btree (user_id, requested_at DESC);

CREATE UNIQUE INDEX idx_payment_attempts_one_approval ON public.payment_attempts USING btree (order_id) WHERE ((status)::text = 'APPROVED'::text);

CREATE INDEX idx_payment_attempts_order_created_at ON public.payment_attempts USING btree (order_id, created_at DESC);

CREATE INDEX idx_product_variants_product_id ON public.product_variants USING btree (product_id);

CREATE INDEX idx_products_category_id ON public.products USING btree (category_id);

CREATE INDEX idx_quotes_status_created_at ON public.quotes USING btree (status, created_at);

CREATE INDEX idx_quotes_user_created_at ON public.quotes USING btree (user_id, created_at DESC);

CREATE INDEX idx_refunds_custom_order_payment_id ON public.refunds USING btree (custom_order_payment_id);

CREATE UNIQUE INDEX idx_refunds_one_approved_custom_order_payment ON public.refunds USING btree (custom_order_payment_id) WHERE ((custom_order_payment_id IS NOT NULL) AND ((status)::text = 'APPROVED'::text));

CREATE UNIQUE INDEX idx_refunds_one_approved_payment_attempt ON public.refunds USING btree (payment_attempt_id) WHERE ((payment_attempt_id IS NOT NULL) AND ((status)::text = 'APPROVED'::text));

CREATE INDEX idx_refunds_payment_attempt_id ON public.refunds USING btree (payment_attempt_id);

CREATE INDEX idx_refunds_support_request_id ON public.refunds USING btree (support_request_id);

CREATE INDEX idx_sessions_expires_at ON public.sessions USING btree (expires_at);

CREATE INDEX idx_sessions_user_id ON public.sessions USING btree (user_id);

CREATE INDEX idx_stock_movements_counter_sale_id ON public.stock_movements USING btree (counter_sale_id);

CREATE INDEX idx_stock_movements_order_id ON public.stock_movements USING btree (order_id);

CREATE INDEX idx_stock_movements_variant_created_at ON public.stock_movements USING btree (product_variant_id, created_at DESC);

CREATE INDEX idx_support_requests_custom_order_id ON public.support_requests USING btree (custom_order_id);

CREATE UNIQUE INDEX idx_support_requests_decision_key ON public.support_requests USING btree (decision_key);

CREATE UNIQUE INDEX idx_support_requests_one_open_custom_order ON public.support_requests USING btree (custom_order_id) WHERE ((custom_order_id IS NOT NULL) AND ((status)::text = ANY ((ARRAY['OPEN'::character varying, 'UNDER_REVIEW'::character varying])::text[])));

CREATE UNIQUE INDEX idx_support_requests_one_open_order ON public.support_requests USING btree (order_id) WHERE ((order_id IS NOT NULL) AND ((status)::text = ANY ((ARRAY['OPEN'::character varying, 'UNDER_REVIEW'::character varying])::text[])));

CREATE INDEX idx_support_requests_order_id ON public.support_requests USING btree (order_id);

CREATE INDEX idx_support_requests_status_created_at ON public.support_requests USING btree (status, created_at);

CREATE INDEX idx_support_requests_user_created_at ON public.support_requests USING btree (user_id, created_at DESC);

CREATE UNIQUE INDEX idx_support_requests_user_idempotency_key ON public.support_requests USING btree (user_id, idempotency_key);

CREATE UNIQUE INDEX users_email_unique ON public.users USING btree (lower(TRIM(BOTH FROM email)));

ALTER TABLE ONLY public.counter_sale_items
    ADD CONSTRAINT counter_sale_items_counter_sale_id_fkey FOREIGN KEY (counter_sale_id) REFERENCES public.counter_sales(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.counter_sale_items
    ADD CONSTRAINT counter_sale_items_product_variant_id_fkey FOREIGN KEY (product_variant_id) REFERENCES public.product_variants(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.counter_sales
    ADD CONSTRAINT counter_sales_performed_by_fkey FOREIGN KEY (performed_by) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.custom_order_history
    ADD CONSTRAINT custom_order_history_order_fkey FOREIGN KEY (custom_order_id) REFERENCES public.custom_orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.custom_order_history
    ADD CONSTRAINT custom_order_history_performed_by_fkey FOREIGN KEY (performed_by) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.custom_order_payments
    ADD CONSTRAINT custom_order_payments_order_fkey FOREIGN KEY (custom_order_id) REFERENCES public.custom_orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.custom_orders
    ADD CONSTRAINT custom_orders_revision_fkey FOREIGN KEY (quote_id, quote_revision_id) REFERENCES public.quote_revisions(quote_id, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.order_history
    ADD CONSTRAINT order_history_order_fkey FOREIGN KEY (order_id) REFERENCES public.orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.order_history
    ADD CONSTRAINT order_history_performed_by_fkey FOREIGN KEY (performed_by) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT order_items_order_id_fkey FOREIGN KEY (order_id) REFERENCES public.orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT order_items_product_variant_id_fkey FOREIGN KEY (product_variant_id) REFERENCES public.product_variants(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.payment_attempts
    ADD CONSTRAINT payment_attempts_order_id_fkey FOREIGN KEY (order_id) REFERENCES public.orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.product_images
    ADD CONSTRAINT product_images_product_id_fkey FOREIGN KEY (product_id) REFERENCES public.products(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.product_variants
    ADD CONSTRAINT product_variants_product_id_fkey FOREIGN KEY (product_id) REFERENCES public.products(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.products
    ADD CONSTRAINT products_category_id_fkey FOREIGN KEY (category_id) REFERENCES public.categories(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.quote_revisions
    ADD CONSTRAINT quote_revisions_created_by_fkey FOREIGN KEY (created_by) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.quote_revisions
    ADD CONSTRAINT quote_revisions_quote_fkey FOREIGN KEY (quote_id) REFERENCES public.quotes(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.quotes
    ADD CONSTRAINT quotes_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.refunds
    ADD CONSTRAINT refunds_custom_order_payment_fkey FOREIGN KEY (custom_order_payment_id) REFERENCES public.custom_order_payments(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.refunds
    ADD CONSTRAINT refunds_payment_attempt_fkey FOREIGN KEY (payment_attempt_id) REFERENCES public.payment_attempts(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.refunds
    ADD CONSTRAINT refunds_performed_by_fkey FOREIGN KEY (performed_by) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.refunds
    ADD CONSTRAINT refunds_support_request_fkey FOREIGN KEY (support_request_id) REFERENCES public.support_requests(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.sessions
    ADD CONSTRAINT sessions_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.stock_movements
    ADD CONSTRAINT stock_movements_counter_sale_id_fkey FOREIGN KEY (counter_sale_id) REFERENCES public.counter_sales(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.stock_movements
    ADD CONSTRAINT stock_movements_order_fkey FOREIGN KEY (order_id) REFERENCES public.orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.stock_movements
    ADD CONSTRAINT stock_movements_performed_by_fkey FOREIGN KEY (performed_by) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.stock_movements
    ADD CONSTRAINT stock_movements_variant_fkey FOREIGN KEY (product_variant_id) REFERENCES public.product_variants(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.support_requests
    ADD CONSTRAINT support_requests_custom_order_fkey FOREIGN KEY (custom_order_id) REFERENCES public.custom_orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.support_requests
    ADD CONSTRAINT support_requests_order_fkey FOREIGN KEY (order_id) REFERENCES public.orders(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.support_requests
    ADD CONSTRAINT support_requests_resolved_by_fkey FOREIGN KEY (resolved_by) REFERENCES public.users(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.support_requests
    ADD CONSTRAINT support_requests_user_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE RESTRICT;

GRANT USAGE ON SCHEMA public TO ecommerce_app;

GRANT SELECT ON TABLE public.categories TO ecommerce_app;

GRANT INSERT(name),UPDATE(name) ON TABLE public.categories TO ecommerce_app;

GRANT INSERT(slug),UPDATE(slug) ON TABLE public.categories TO ecommerce_app;

GRANT INSERT(is_active),UPDATE(is_active) ON TABLE public.categories TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.categories_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(counter_sale_id) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(product_variant_id) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(product_name) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(sku) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(finish) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(width_cm) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(height_cm) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(measurement_reference) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(quantity) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT INSERT(unit_price) ON TABLE public.counter_sale_items TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.counter_sale_items_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.counter_sales TO ecommerce_app;

GRANT INSERT(performed_by) ON TABLE public.counter_sales TO ecommerce_app;

GRANT INSERT(customer_name) ON TABLE public.counter_sales TO ecommerce_app;

GRANT INSERT(payment_method) ON TABLE public.counter_sales TO ecommerce_app;

GRANT INSERT(total) ON TABLE public.counter_sales TO ecommerce_app;

GRANT INSERT(notes) ON TABLE public.counter_sales TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.counter_sales TO ecommerce_app;

GRANT INSERT(request_hash) ON TABLE public.counter_sales TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.counter_sales_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.custom_order_history TO ecommerce_app;

GRANT INSERT(custom_order_id) ON TABLE public.custom_order_history TO ecommerce_app;

GRANT INSERT(performed_by) ON TABLE public.custom_order_history TO ecommerce_app;

GRANT INSERT(previous_status) ON TABLE public.custom_order_history TO ecommerce_app;

GRANT INSERT(new_status) ON TABLE public.custom_order_history TO ecommerce_app;

GRANT INSERT(reason) ON TABLE public.custom_order_history TO ecommerce_app;

GRANT INSERT(operation_key) ON TABLE public.custom_order_history TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.custom_order_history_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(custom_order_id) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(installment_type) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(payment_method) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(status) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(amount) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(request_hash) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT INSERT(failure_code) ON TABLE public.custom_order_payments TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.custom_order_payments_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(quote_id) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(quote_revision_id) ON TABLE public.custom_orders TO ecommerce_app;

GRANT UPDATE(status) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(fulfillment_method) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(recipient_name) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(delivery_address) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(delivery_zone) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(production_price) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(shipping_fee) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(total) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(deposit_percentage) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(production_days) ON TABLE public.custom_orders TO ecommerce_app;

GRANT UPDATE(production_started_at) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.custom_orders TO ecommerce_app;

GRANT INSERT(request_hash) ON TABLE public.custom_orders TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.custom_orders_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.order_history TO ecommerce_app;

GRANT INSERT(order_id) ON TABLE public.order_history TO ecommerce_app;

GRANT INSERT(performed_by) ON TABLE public.order_history TO ecommerce_app;

GRANT INSERT(previous_status) ON TABLE public.order_history TO ecommerce_app;

GRANT INSERT(new_status) ON TABLE public.order_history TO ecommerce_app;

GRANT INSERT(reason) ON TABLE public.order_history TO ecommerce_app;

GRANT INSERT(operation_key) ON TABLE public.order_history TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.order_history_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(order_id) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(product_variant_id) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(product_name) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(sku) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(material) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(finish) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(width_cm) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(height_cm) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(measurement_reference) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(quantity) ON TABLE public.order_items TO ecommerce_app;

GRANT INSERT(unit_price) ON TABLE public.order_items TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.order_items_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(user_id) ON TABLE public.orders TO ecommerce_app;

GRANT UPDATE(status) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(fulfillment_method) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(recipient_name) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(delivery_address) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(delivery_zone) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(subtotal) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(shipping_fee) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(total) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.orders TO ecommerce_app;

GRANT INSERT(request_hash) ON TABLE public.orders TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.orders_id_seq TO ecommerce_app;

GRANT DELETE ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT SELECT(id) ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT SELECT(user_id),INSERT(user_id) ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT SELECT(token_hash),INSERT(token_hash) ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT SELECT(requested_at) ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT SELECT(expires_at),INSERT(expires_at) ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT SELECT(used_at),UPDATE(used_at) ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT SELECT(invalidated_at),UPDATE(invalidated_at) ON TABLE public.password_reset_tokens TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.password_reset_tokens_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.payment_attempts TO ecommerce_app;

GRANT INSERT(order_id) ON TABLE public.payment_attempts TO ecommerce_app;

GRANT INSERT(payment_method) ON TABLE public.payment_attempts TO ecommerce_app;

GRANT INSERT(status) ON TABLE public.payment_attempts TO ecommerce_app;

GRANT INSERT(amount) ON TABLE public.payment_attempts TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.payment_attempts TO ecommerce_app;

GRANT INSERT(request_hash) ON TABLE public.payment_attempts TO ecommerce_app;

GRANT INSERT(failure_code) ON TABLE public.payment_attempts TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.payment_attempts_id_seq TO ecommerce_app;

GRANT SELECT,DELETE ON TABLE public.product_images TO ecommerce_app;

GRANT INSERT(product_id) ON TABLE public.product_images TO ecommerce_app;

GRANT INSERT(image_url) ON TABLE public.product_images TO ecommerce_app;

GRANT INSERT(alt_text) ON TABLE public.product_images TO ecommerce_app;

GRANT INSERT(display_order),UPDATE(display_order) ON TABLE public.product_images TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.product_images_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(product_id) ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(sku) ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(width_cm),UPDATE(width_cm) ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(height_cm),UPDATE(height_cm) ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(measurement_reference),UPDATE(measurement_reference) ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(finish),UPDATE(finish) ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(price),UPDATE(price) ON TABLE public.product_variants TO ecommerce_app;

GRANT UPDATE(stock_quantity) ON TABLE public.product_variants TO ecommerce_app;

GRANT UPDATE(reserved_quantity) ON TABLE public.product_variants TO ecommerce_app;

GRANT INSERT(is_active),UPDATE(is_active) ON TABLE public.product_variants TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.product_variants_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.products TO ecommerce_app;

GRANT INSERT(category_id),UPDATE(category_id) ON TABLE public.products TO ecommerce_app;

GRANT INSERT(name),UPDATE(name) ON TABLE public.products TO ecommerce_app;

GRANT INSERT(slug),UPDATE(slug) ON TABLE public.products TO ecommerce_app;

GRANT INSERT(description),UPDATE(description) ON TABLE public.products TO ecommerce_app;

GRANT INSERT(material),UPDATE(material) ON TABLE public.products TO ecommerce_app;

GRANT INSERT(is_featured),UPDATE(is_featured) ON TABLE public.products TO ecommerce_app;

GRANT INSERT(is_active),UPDATE(is_active) ON TABLE public.products TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.products_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(quote_id) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(created_by) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(revision_number) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(specifications) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(cost_breakdown) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(production_price) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(production_days) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(deposit_percentage) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(created_at) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT INSERT(valid_until) ON TABLE public.quote_revisions TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.quote_revisions_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(user_id) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(product_type) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(width_cm) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(height_cm) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(measurement_reference) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(desired_finish) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(requires_printing) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(notes) ON TABLE public.quotes TO ecommerce_app;

GRANT UPDATE(status) ON TABLE public.quotes TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.quotes TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.quotes_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(payment_attempt_id) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(custom_order_payment_id) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(support_request_id) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(performed_by) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(amount) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(reason) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(status) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(failure_code) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.refunds TO ecommerce_app;

GRANT INSERT(request_hash) ON TABLE public.refunds TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.refunds_id_seq TO ecommerce_app;

GRANT DELETE ON TABLE public.sessions TO ecommerce_app;

GRANT SELECT(user_id),INSERT(user_id) ON TABLE public.sessions TO ecommerce_app;

GRANT SELECT(token_hash),INSERT(token_hash) ON TABLE public.sessions TO ecommerce_app;

GRANT SELECT(expires_at),INSERT(expires_at) ON TABLE public.sessions TO ecommerce_app;

GRANT SELECT(revoked_at),UPDATE(revoked_at) ON TABLE public.sessions TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.sessions_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(product_variant_id) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(order_id) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(performed_by) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(movement_type) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(stock_delta) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(reserved_delta) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(reason) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(operation_key) ON TABLE public.stock_movements TO ecommerce_app;

GRANT INSERT(counter_sale_id) ON TABLE public.stock_movements TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.stock_movements_id_seq TO ecommerce_app;

GRANT SELECT ON TABLE public.support_requests TO ecommerce_app;

GRANT INSERT(user_id) ON TABLE public.support_requests TO ecommerce_app;

GRANT INSERT(order_id) ON TABLE public.support_requests TO ecommerce_app;

GRANT INSERT(custom_order_id) ON TABLE public.support_requests TO ecommerce_app;

GRANT INSERT(request_type) ON TABLE public.support_requests TO ecommerce_app;

GRANT INSERT(description) ON TABLE public.support_requests TO ecommerce_app;

GRANT UPDATE(status) ON TABLE public.support_requests TO ecommerce_app;

GRANT UPDATE(resolution) ON TABLE public.support_requests TO ecommerce_app;

GRANT UPDATE(resolved_by) ON TABLE public.support_requests TO ecommerce_app;

GRANT UPDATE(resolved_at) ON TABLE public.support_requests TO ecommerce_app;

GRANT INSERT(idempotency_key) ON TABLE public.support_requests TO ecommerce_app;

GRANT INSERT(request_hash) ON TABLE public.support_requests TO ecommerce_app;

GRANT UPDATE(decision_key) ON TABLE public.support_requests TO ecommerce_app;

GRANT UPDATE(decision_hash) ON TABLE public.support_requests TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.support_requests_id_seq TO ecommerce_app;

GRANT SELECT(id) ON TABLE public.users TO ecommerce_app;

GRANT SELECT(name),INSERT(name) ON TABLE public.users TO ecommerce_app;

GRANT SELECT(email),INSERT(email) ON TABLE public.users TO ecommerce_app;

GRANT SELECT(password_hash),INSERT(password_hash),UPDATE(password_hash) ON TABLE public.users TO ecommerce_app;

GRANT SELECT(role) ON TABLE public.users TO ecommerce_app;

GRANT SELECT(is_active) ON TABLE public.users TO ecommerce_app;

GRANT USAGE ON SEQUENCE public.users_id_seq TO ecommerce_app;

COMMIT;
