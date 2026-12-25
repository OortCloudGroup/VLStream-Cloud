#!/bin/sh
# The MySQL entrypoint sources files that are not executable, so shell options
# set here stay in effect for the entrypoint. It already runs with -e, and -u
# would make its own optional variables fatal, so only -e is set here.
set -e

: "${WVP_MYSQL_DATABASE:=ry-wvp}"

MYSQL_PWD="${MYSQL_ROOT_PASSWORD}" mysql --protocol=socket -uroot "${WVP_MYSQL_DATABASE}" \
  < /docker-entrypoint-initdb.d/21-ry-wvp.sql.inc
