#!/bin/sh
# The MySQL entrypoint sources files that are not executable, so shell options
# set here stay in effect for the entrypoint. It already runs with -e, and -u
# would make its own optional variables fatal, so only -e is set here.
set -e

: "${WVP_MYSQL_DATABASE:=ry-wvp}"
: "${WVP_MYSQL_USER:=wvp}"
: "${WVP_MYSQL_PASSWORD:=wvp}"

MYSQL_PWD="${MYSQL_ROOT_PASSWORD}" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS \`${WVP_MYSQL_DATABASE}\`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS '${WVP_MYSQL_USER}'@'%' IDENTIFIED BY '${WVP_MYSQL_PASSWORD}';
ALTER USER '${WVP_MYSQL_USER}'@'%' IDENTIFIED BY '${WVP_MYSQL_PASSWORD}';
GRANT ALL PRIVILEGES ON \`${WVP_MYSQL_DATABASE}\`.* TO '${WVP_MYSQL_USER}'@'%';
GRANT SELECT ON performance_schema.user_variables_by_thread TO '${WVP_MYSQL_USER}'@'%';
FLUSH PRIVILEGES;
SQL
