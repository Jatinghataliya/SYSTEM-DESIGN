#!/bin/sh
set -eu

psql --set=ON_ERROR_STOP=1 \
    --username "$POSTGRES_USER" \
    --dbname "$POSTGRES_DB" \
    --set=otp_app_password="$OTP_DB_PASSWORD" \
    --set=otp_migrator_password="$OTP_FLYWAY_PASSWORD" \
    --set=otp_cdc_password="$OTP_CDC_PASSWORD" \
    --set=delivery_app_password="$DELIVERY_DB_PASSWORD" \
    --set=delivery_migrator_password="$DELIVERY_FLYWAY_PASSWORD" <<'SQL'
CREATE ROLE otp_app LOGIN PASSWORD :'otp_app_password';
CREATE ROLE otp_migrator LOGIN PASSWORD :'otp_migrator_password';
CREATE ROLE otp_cdc LOGIN REPLICATION PASSWORD :'otp_cdc_password';
CREATE ROLE delivery_app LOGIN PASSWORD :'delivery_app_password';
CREATE ROLE delivery_migrator LOGIN PASSWORD :'delivery_migrator_password';

CREATE DATABASE otp_management OWNER otp_migrator;
CREATE DATABASE otp_delivery OWNER delivery_migrator;

GRANT CONNECT ON DATABASE otp_management TO otp_app, otp_cdc;
GRANT CONNECT ON DATABASE otp_delivery TO delivery_app;
SQL
