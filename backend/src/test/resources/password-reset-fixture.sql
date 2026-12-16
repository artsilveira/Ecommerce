CREATE TABLE public.users (id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
name character varying(150) NOT NULL,
email character varying(254) NOT NULL,
password_hash text NOT NULL,
role character varying(20) NOT NULL DEFAULT 'CUSTOMER'::character varying,
is_active boolean NOT NULL DEFAULT true,
created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
CONSTRAINT users_pkey PRIMARY KEY (id),
CONSTRAINT users_role_check CHECK (((role)::text = ANY ((ARRAY['CUSTOMER'::character varying, 'ADMIN'::character varying])::text[]))),
CONSTRAINT users_password_hash_check CHECK ((length(TRIM(BOTH FROM password_hash)) > 0)));
CREATE UNIQUE INDEX users_email_unique ON public.users USING btree (lower(TRIM(BOTH FROM email)));
CREATE TABLE public.sessions (id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
user_id bigint NOT NULL,
token_hash character varying(64) NOT NULL,
created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
expires_at timestamp with time zone NOT NULL,
revoked_at timestamp with time zone,
CONSTRAINT sessions_pkey PRIMARY KEY (id),
CONSTRAINT sessions_token_hash_key UNIQUE (token_hash),
CONSTRAINT sessions_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
CONSTRAINT sessions_expiration_check CHECK ((expires_at > created_at)),
CONSTRAINT sessions_revocation_check CHECK (((revoked_at IS NULL) OR (revoked_at >= created_at))));
GRANT INSERT (name, email, password_hash) ON TABLE public.users TO ecommerce_app;
GRANT SELECT (id, name, email, role) ON TABLE public.users TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.users_id_seq TO ecommerce_app;
GRANT SELECT (password_hash, is_active) ON TABLE public.users TO ecommerce_app;
GRANT SELECT (user_id, token_hash, expires_at, revoked_at) ON TABLE public.sessions TO ecommerce_app;
GRANT INSERT (user_id, token_hash, expires_at) ON TABLE public.sessions TO ecommerce_app;
GRANT UPDATE (revoked_at) ON TABLE public.sessions TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.sessions_id_seq TO ecommerce_app;
