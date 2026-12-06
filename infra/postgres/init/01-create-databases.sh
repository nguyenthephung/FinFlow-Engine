#!/usr/bin/env bash
# Creates one database + one owning role per service (database-per-service pattern).
# Runs once, on first container start (empty data volume), via /docker-entrypoint-initdb.d.
set -euo pipefail

create_db() {
  local db="$1" role="$2" password="$3"
  echo ">> creating role '${role}' and database '${db}'"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-SQL
    CREATE ROLE ${role} LOGIN PASSWORD '${password}';
    CREATE DATABASE ${db} OWNER ${role} ENCODING 'UTF8' TEMPLATE template0;
    REVOKE ALL ON DATABASE ${db} FROM PUBLIC;
SQL
  # PG15+: public schema is owned by pg_database_owner, so the owning role can create objects.
}

create_db payment_db      payment_svc      "${PAYMENT_DB_PASSWORD:-payment_pw}"
create_db core_db         core_svc         "${CORE_DB_PASSWORD:-core_pw}"
create_db notification_db notification_svc "${NOTIFICATION_DB_PASSWORD:-notification_pw}"
create_db audit_db        audit_svc        "${AUDIT_DB_PASSWORD:-audit_pw}"

echo ">> FinFlow databases ready"
