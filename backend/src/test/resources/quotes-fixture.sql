-- Disposable PostgreSQL fixture for QuoteRepositoryIntegrationTest only.
CREATE TABLE public.users (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, name varchar(150) NOT NULL, email varchar(254) NOT NULL);
CREATE TABLE public.quotes (id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
user_id bigint NOT NULL,
product_type varchar(20) NOT NULL,
width_cm numeric(8,2) NOT NULL,
height_cm numeric(8,2) NOT NULL,
measurement_reference varchar(20) NOT NULL,
desired_finish varchar(120) NOT NULL,
requires_printing boolean DEFAULT false NOT NULL,
notes text DEFAULT ''::text NOT NULL,
status varchar(20) DEFAULT 'RECEIVED'::character varying NOT NULL,
cancellation_reason text,
created_at timestamptz DEFAULT CURRENT_TIMESTAMP NOT NULL,
CHECK ((height_cm > (0)::numeric)),
PRIMARY KEY (id),
FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
CHECK (((product_type)::text = ANY ((ARRAY['FRAME'::character varying, 'ARTWORK'::character varying, 'MIRROR'::character varying])::text[]))),
CHECK ((width_cm > (0)::numeric)),
CHECK (((measurement_reference)::text = ANY ((ARRAY['INTERNAL'::character varying, 'EXTERNAL'::character varying])::text[]))),
CHECK ((length(TRIM(BOTH FROM desired_finish)) > 0)),
CHECK (((status)::text = ANY ((ARRAY['RECEIVED'::character varying, 'UNDER_REVIEW'::character varying, 'RESPONDED'::character varying, 'APPROVED'::character varying, 'EXPIRED'::character varying, 'CANCELLED'::character varying])::text[]))),
CHECK (((((status)::text = 'CANCELLED'::text) AND (cancellation_reason IS NOT NULL) AND (length(TRIM(BOTH FROM cancellation_reason)) > 0)) OR (((status)::text <> 'CANCELLED'::text) AND (cancellation_reason IS NULL)))),
CHECK ((((product_type)::text <> 'MIRROR'::text) OR (requires_printing = false))));
CREATE ROLE ecommerce_app LOGIN;
GRANT SELECT (id,name,email) ON public.users TO ecommerce_app;
