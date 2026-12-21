CREATE ROLE otp_app LOGIN PASSWORD 'otp_test_password';
CREATE ROLE otp_cdc LOGIN REPLICATION PASSWORD 'otp_cdc_test_password';
GRANT CONNECT ON DATABASE otp_management TO otp_app;
GRANT CONNECT ON DATABASE otp_management TO otp_cdc;
