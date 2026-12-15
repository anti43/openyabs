#!/usr/bin/env bash
# Prepares a local MySQL server (e.g. "sudo apt-get install mysql-server" in WSL)
# for YaBS: database yabs (utf8mb4), user yabs with password yabs.
#
# Usage:  sudo bash tools/mysql-setup.sh [dbname] [user] [password]
#
# The user also gets the rights on the databases yabs_it_* that the test
# AppOnMySQLTest creates, so it can run with
#   YABS_TEST_MYSQL='jdbc:mysql://127.0.0.1:3306/?user=yabs&password=yabs'
# Run it again at any time: it changes nothing that is already set up, but
# resets the password.
set -euo pipefail

DB="${1:-yabs}"
DBUSER="${2:-yabs}"
DBPASS="${3:-yabs}"

if [ "$(id -u)" -ne 0 ]; then
    echo "Please run with sudo (MySQL on Ubuntu lets root log in by socket)." >&2
    exit 1
fi

# WSL often runs without systemd: start the server if it is not running
if ! mysqladmin ping --silent 2>/dev/null; then
    echo "Starting MySQL ..."
    service mysql start
    for _ in $(seq 1 30); do
        mysqladmin ping --silent 2>/dev/null && break
        sleep 1
    done
fi
mysqladmin ping --silent || { echo "MySQL does not answer." >&2; exit 1; }

mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS \`${DB}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- localhost (socket) and 127.0.0.1 (TCP, what JDBC uses); % for Windows host -> WSL
CREATE USER IF NOT EXISTS '${DBUSER}'@'localhost' IDENTIFIED BY '${DBPASS}';
CREATE USER IF NOT EXISTS '${DBUSER}'@'127.0.0.1' IDENTIFIED BY '${DBPASS}';
CREATE USER IF NOT EXISTS '${DBUSER}'@'%'         IDENTIFIED BY '${DBPASS}';
ALTER USER '${DBUSER}'@'localhost' IDENTIFIED BY '${DBPASS}';
ALTER USER '${DBUSER}'@'127.0.0.1' IDENTIFIED BY '${DBPASS}';
ALTER USER '${DBUSER}'@'%'         IDENTIFIED BY '${DBPASS}';

GRANT ALL PRIVILEGES ON \`${DB}\`.*        TO '${DBUSER}'@'localhost', '${DBUSER}'@'127.0.0.1', '${DBUSER}'@'%';
GRANT ALL PRIVILEGES ON \`yabs\_it\_%\`.*  TO '${DBUSER}'@'localhost', '${DBUSER}'@'127.0.0.1', '${DBUSER}'@'%';
FLUSH PRIVILEGES;

-- YaBS creates triggers (search index, trash bin); with binary logging on
-- (default in MySQL 8) a user without SUPER needs this to create them
SET PERSIST log_bin_trust_function_creators = 1;
SQL

# Optional: reach the server from Windows (YaBS running on the Windows side)
CNF=/etc/mysql/mysql.conf.d/mysqld.cnf
if [ -f "$CNF" ] && grep -qE '^\s*bind-address\s*=\s*127\.0\.0\.1' "$CNF"; then
    echo "Note: MySQL listens on 127.0.0.1 only. With WSL2 localhost forwarding this"
    echo "      usually works from Windows too; otherwise set bind-address = 0.0.0.0 in"
    echo "      $CNF and run: sudo service mysql restart"
fi

echo
echo "Check:"
mysql -h127.0.0.1 -u"${DBUSER}" -p"${DBPASS}" -e "SELECT CURRENT_USER(), @@version; SHOW DATABASES;" 2>/dev/null

cat <<EOF

Done. In the YaBS database wizard choose MySQL and enter:
  Server:   127.0.0.1:3306
  Database: ${DB}
  User:     ${DBUSER}
  Password: ${DBPASS}
The database exists already: answer "yes" when YaBS asks whether you created it.
EOF
