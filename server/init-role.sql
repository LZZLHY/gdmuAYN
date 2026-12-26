\getenv app_password CAMPUS_DB_PASSWORD
CREATE ROLE campus LOGIN PASSWORD :'app_password';
GRANT CONNECT ON DATABASE campus TO campus;
GRANT USAGE, CREATE ON SCHEMA public TO campus;
