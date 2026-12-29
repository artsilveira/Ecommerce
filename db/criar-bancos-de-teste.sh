#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

export PGHOST="${PGHOST:-127.0.0.1}"
export PGPORT="${PGPORT:-55443}"
export PGUSER="${PGUSER:-postgres}"
export PGOPTIONS="-c client_min_messages=warning"

psql=(psql -X -q -v ON_ERROR_STOP=1)
bancos=(
    catalog_test
    checkout_test
    counter_sales_test
    custom_orders_test
    email_verification_test
    inventory_test
    mercado_pago_test
    password_reset_test
    proposals_test
    quotes_test
    retention_test
    sessions_test
    store_notifications_test
    support_requests_test
)

"${psql[@]}" -d postgres <<'SQL'
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'ecommerce_app') THEN
        CREATE ROLE ecommerce_app LOGIN;
    END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'test_owner') THEN
        CREATE ROLE test_owner LOGIN SUPERUSER;
    END IF;
END
$$;
SQL

for banco in casa_template "${bancos[@]}"; do
    "${psql[@]}" -d postgres -c "DROP DATABASE IF EXISTS $banco"
done

"${psql[@]}" -d postgres -c "CREATE DATABASE casa_template OWNER test_owner"
for script in [0-9][0-9][0-9]-*.sql; do
    "${psql[@]}" -d casa_template -f "$script"
done

for banco in "${bancos[@]}"; do
    "${psql[@]}" -d postgres -c "CREATE DATABASE $banco TEMPLATE casa_template OWNER test_owner"
done

echo "Bancos de teste criados a partir de $(ls [0-9][0-9][0-9]-*.sql | wc -l) scripts."
