#!/usr/bin/env python3
"""
Real MySQL 8.0+ security & workflow integration test for plugins/pruefung/specs/schema/bridge_mysql.sql.
Runs with binary logging enabled and WITHOUT log_bin_trust_function_creators (proving Stored Procedures only!).
Verifies BOTH Mode 1 and Mode 2 isolation, zero base-table privileges, one-time/expiry activation,
revocation, resumable chunked upload, conflict detection, and full admin remote purge.
"""
import hashlib
import os
import pathlib
import subprocess

SCHEMA_SQL = pathlib.Path(__file__).resolve().parents[1] / "schema" / "bridge_mysql.sql"

MY_HOST = os.environ.get("MYSQL_HOST", "127.0.0.1")
MY_PORT = os.environ.get("MYSQL_PORT", "3306")
MY_DB = os.environ.get("MYSQL_DATABASE", "pruef_bridge")
MY_ADMIN_USER = os.environ.get("MYSQL_USER", "root")
MY_ADMIN_PW = os.environ.get("MYSQL_PASSWORD", "rootpw")


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def run_mysql(sql: str, user: str = MY_ADMIN_USER, password: str = MY_ADMIN_PW, file_path: pathlib.Path = None):
    env = os.environ.copy()
    env["MYSQL_PWD"] = password
    cmd = [
        "mysql",
        "-h", MY_HOST,
        "-P", MY_PORT,
        "-u", user,
        "-N", "-B",
        MY_DB,
    ]
    if file_path is not None:
        with open(file_path, "rb") as f:
            return subprocess.run(cmd, env=env, stdin=f, capture_output=True, text=True)
    cmd.extend(["-e", sql])
    return subprocess.run(cmd, env=env, capture_output=True, text=True)


def must_ok(res, label: str) -> str:
    if res.returncode != 0:
        raise AssertionError(f"[{label}] expected success, failed:\nSTDOUT: {res.stdout}\nSTDERR: {res.stderr}")
    return res.stdout.strip()


def must_fail(res, label: str, expected_substr: str = ""):
    if res.returncode == 0:
        raise AssertionError(f"[{label}] expected failure, but succeeded with: {res.stdout!r}")
    combined = (res.stdout + "\n" + res.stderr).lower()
    if expected_substr and expected_substr.lower() not in combined:
        raise AssertionError(f"[{label}] expected error containing {expected_substr!r}, got:\n{combined}")


def main():
    print("Applying bridge_mysql.sql ...")
    must_ok(run_mysql("", file_path=SCHEMA_SQL), "apply mysql schema")

    # Verify zero Stored Functions were created (only Procedures!)
    fn_count = must_ok(
        run_mysql(f"SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA = '{MY_DB}' AND ROUTINE_TYPE = 'FUNCTION';"),
        "verify zero stored functions",
    )
    assert fn_count == "0", f"Expected 0 stored functions in MySQL bridge, found {fn_count}"

    setup_users_sql = f"""
    CREATE USER IF NOT EXISTS 'pruef_bridge_tablet'@'%' IDENTIFIED BY 'tablet_m2_pw';
    CREATE USER IF NOT EXISTS 'tablet_m1_a'@'%' IDENTIFIED BY 'tablet_m1_a_pw';
    CREATE USER IF NOT EXISTS 'tablet_m1_b'@'%' IDENTIFIED BY 'tablet_m1_b_pw';
    """
    must_ok(run_mysql(setup_users_sql), "create tablet mysql users")

    procs = [
        "bridge_activate_device",
        "bridge_get_active_rule_package",
        "bridge_list_active_instruments",
        "bridge_list_available_orders",
        "bridge_reserve_order",
        "bridge_sync_intermediate",
        "bridge_put_chunk",
        "bridge_list_uploaded_chunks",
        "bridge_put_audit_event",
        "bridge_finalize_upload",
    ]
    grant_stmts = []
    for u in ["pruef_bridge_tablet", "tablet_m1_a", "tablet_m1_b"]:
        for p in procs:
            grant_stmts.append(f"GRANT EXECUTE ON PROCEDURE `{MY_DB}`.`{p}` TO '{u}'@'%';")
    grant_stmts.append("FLUSH PRIVILEGES;")
    must_ok(run_mysql("\n".join(grant_stmts)), "grant execute only on 10 tablet procedures")

    # 1. Verify ZERO direct table access and ZERO bridge_purge_order access
    for user, pw in [("pruef_bridge_tablet", "tablet_m2_pw"), ("tablet_m1_a", "tablet_m1_a_pw")]:
        must_fail(run_mysql("SELECT * FROM bridge_devices;", user, pw), f"{user} select devices", "denied")
        must_fail(run_mysql("SELECT * FROM bridge_orders;", user, pw), f"{user} select orders", "denied")
        must_fail(run_mysql("DELETE FROM bridge_orders;", user, pw), f"{user} delete orders", "denied")
        must_fail(run_mysql("CALL bridge_purge_order('ord-1');", user, pw), f"{user} call purge", "denied")
    print("[OK] 1. Base-table privilege denial & purge denial verified on MySQL 8 (Mode 1 & Mode 2)")

    st_a = "setup_token_tablet_a_32bytes_1234"
    st_b = "setup_token_tablet_b_32bytes_5678"
    st_exp = "setup_token_expired_32bytes_0000"
    st_m1 = "setup_token_mode1_a_32bytes_9999"

    tok_a = "device_token_tablet_a_secret_256bit"
    tok_b = "device_token_tablet_b_secret_256bit"
    tok_m1 = "device_token_mode1_a_secret_256bit"

    seed_sql = f"""
    INSERT INTO bridge_devices (device_id, label, auth_mode, db_login, setup_token_hash, setup_expires_at)
    VALUES
      ('dev-a', 'Tablet A (M2)', 'mode2', NULL, '{sha256_hex(st_a.encode())}', DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 15 MINUTE)),
      ('dev-b', 'Tablet B (M2)', 'mode2', NULL, '{sha256_hex(st_b.encode())}', DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 15 MINUTE)),
      ('dev-exp', 'Expired Tablet', 'mode2', NULL, '{sha256_hex(st_exp.encode())}', DATE_SUB(CURRENT_TIMESTAMP(3), INTERVAL 1 MINUTE)),
      ('dev-m1', 'Tablet M1A', 'mode1', 'tablet_m1_a', '{sha256_hex(st_m1.encode())}', DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 15 MINUTE));

    INSERT INTO bridge_orders (order_id, status, order_snapshot_json)
    VALUES
      ('ord-1', 'bereitgestellt', '{{"objekt":"Objekt 1"}}'),
      ('ord-2', 'bereitgestellt', '{{"objekt":"Objekt 2"}}');
    """
    must_ok(run_mysql(seed_sql), "seed devices & orders")

    # 2. Activation: expired fails, valid succeeds once, replay fails, Mode 1 wrong login fails
    must_fail(
        run_mysql(f"CALL bridge_activate_device('dev-exp', '{st_exp}', '{sha256_hex(tok_a.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "expired setup token",
        "expired",
    )
    must_ok(
        run_mysql(f"CALL bridge_activate_device('dev-a', '{st_a}', '{sha256_hex(tok_a.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "activate dev-a",
    )
    must_fail(
        run_mysql(f"CALL bridge_activate_device('dev-a', '{st_a}', '{sha256_hex(tok_a.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "replay setup token",
        "already consumed",
    )
    must_ok(
        run_mysql(f"CALL bridge_activate_device('dev-b', '{st_b}', '{sha256_hex(tok_b.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "activate dev-b",
    )
    must_fail(
        run_mysql(f"CALL bridge_activate_device('dev-m1', '{st_m1}', '{sha256_hex(tok_m1.encode())}');", "tablet_m1_b", "tablet_m1_b_pw"),
        "mode1 login mismatch activation",
        "login mismatch",
    )
    must_ok(
        run_mysql(f"CALL bridge_activate_device('dev-m1', '{st_m1}', '{sha256_hex(tok_m1.encode())}');", "tablet_m1_a", "tablet_m1_a_pw"),
        "activate dev-m1",
    )
    must_fail(
        run_mysql(f"CALL bridge_list_available_orders('dev-m1', '{tok_m1}');", "tablet_m1_b", "tablet_m1_b_pw"),
        "mode1 login mismatch routine call",
        "login mismatch",
    )
    print("[OK] 2. Atomic one-time QR activation, expiry, and Mode 1 login enforcement verified on MySQL 8")

    # 3. Cross-tablet isolation
    must_ok(
        run_mysql(f"CALL bridge_reserve_order('dev-a', '{tok_a}', 'ord-1');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "dev-a reserves ord-1",
    )
    b_orders = must_ok(
        run_mysql(f"CALL bridge_list_available_orders('dev-b', '{tok_b}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "dev-b lists orders",
    )
    assert "ord-1" not in b_orders, f"Tablet B must NOT see Tablet A's reserved order! Got: {b_orders}"
    assert "ord-2" in b_orders
    must_fail(
        run_mysql(f"CALL bridge_reserve_order('dev-b', '{tok_b}', 'ord-1');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "dev-b reserve ord-1 denied",
        "ORDER_NOT_AVAILABLE",
    )
    print("[OK] 3. Cross-tablet order isolation verified on MySQL 8")

    # 4. Sync, chunked upload, idempotent audit, finalize, conflict, revocation, purge
    must_ok(
        run_mysql(f"CALL bridge_sync_intermediate('dev-a', '{tok_a}', 'ord-1', '{{\"progress\":50}}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "intermediate sync",
    )
    chunk0 = b"MYSQL_PHOTO_CHUNK_ZERO"
    c0_sha = sha256_hex(chunk0)
    c0_hex = chunk0.hex()
    must_fail(
        run_mysql(
            f"CALL bridge_put_chunk('dev-a', '{tok_a}', 'ord-1', 'att-1', 0, 1, 'photo', 'image/jpeg', '{c0_sha}', '{'0'*64}', UNHEX('{c0_hex}'));",
            "pruef_bridge_tablet", "tablet_m2_pw",
        ),
        "bad chunk sha256 rejected",
        "CHUNK_CHECKSUM_MISMATCH",
    )
    for _ in range(2):
        must_ok(
            run_mysql(
                f"CALL bridge_put_chunk('dev-a', '{tok_a}', 'ord-1', 'att-1', 0, 1, 'photo', 'image/jpeg', '{c0_sha}', '{c0_sha}', UNHEX('{c0_hex}'));",
                "pruef_bridge_tablet", "tablet_m2_pw",
            ),
            "put chunk idempotent",
        )
    chunks_out = must_ok(
        run_mysql(f"CALL bridge_list_uploaded_chunks('dev-a', '{tok_a}', 'ord-1');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "list uploaded chunks",
    )
    assert "att-1\t0\t" in chunks_out, f"Unexpected chunks: {chunks_out}"

    for _ in range(2):
        must_ok(
            run_mysql(
                f"CALL bridge_put_audit_event('dev-a', '{tok_a}', 'evt-1', 'ord-1', CURRENT_TIMESTAMP(3), 'node', 'sk-1', 'r_iso', NULL, '> 500', NULL);",
                "pruef_bridge_tablet", "tablet_m2_pw",
            ),
            "put audit event idempotent",
        )

    manifest = '{"order_id":"ord-1","attachments":["att-1"]}'
    m_sha = sha256_hex(manifest.encode())
    fin = must_ok(
        run_mysql(
            f"CALL bridge_finalize_upload('dev-a', '{tok_a}', 'ord-1', '{{\"done\":true}}', '{manifest}', '{m_sha}');",
            "pruef_bridge_tablet", "tablet_m2_pw",
        ),
        "finalize ord-1",
    )
    assert fin == "hochgeladen", f"Expected hochgeladen, got {fin}"

    # Conflict test on ord-2
    must_ok(run_mysql(f"CALL bridge_reserve_order('dev-m1', '{tok_m1}', 'ord-2');", "tablet_m1_a", "tablet_m1_a_pw"), "m1 reserve ord-2")
    must_ok(run_mysql("UPDATE bridge_orders SET assigned_device_id = NULL, reservation_override_reason = 'Tablet defekt' WHERE order_id = 'ord-2';"), "office override")
    m2 = '{"order_id":"ord-2"}'
    m2_sha = sha256_hex(m2.encode())
    conflict = must_ok(
        run_mysql(
            f"CALL bridge_finalize_upload('dev-m1', '{tok_m1}', 'ord-2', '{{\"late\":true}}', '{m2}', '{m2_sha}');",
            "tablet_m1_a", "tablet_m1_a_pw",
        ),
        "late upload marks conflict",
    )
    assert conflict == "konflikt", f"Expected konflikt, got {conflict}"

    # Revoked device denial
    must_ok(run_mysql("UPDATE bridge_devices SET revoked_at = CURRENT_TIMESTAMP(3) WHERE device_id = 'dev-b';"), "revoke dev-b")
    must_fail(
        run_mysql(f"CALL bridge_list_available_orders('dev-b', '{tok_b}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "revoked dev-b denied",
        "AUTH_REVOKED",
    )

    # Admin remote purge
    must_ok(run_mysql("CALL bridge_purge_order('ord-1');"), "admin purge ord-1")
    rem_chunks = must_ok(run_mysql("SELECT COUNT(*) FROM bridge_order_chunks WHERE order_id = 'ord-1';"), "check chunks purged")
    rem_audit = must_ok(run_mysql("SELECT COUNT(*) FROM bridge_order_audit_events WHERE order_id = 'ord-1';"), "check audit purged")
    ord_state = must_ok(run_mysql("SELECT CONCAT(status, '|', IFNULL(payload_json,'NULL'), '|', IFNULL(order_snapshot_json,'NULL')) FROM bridge_orders WHERE order_id = 'ord-1';"), "check order purged")
    assert rem_chunks == "0" and rem_audit == "0", f"Remaining data after purge: chunks={rem_chunks}, audit={rem_audit}"
    assert ord_state == "bridge_bereinigt|NULL|NULL", f"Unexpected purged order state: {ord_state}"

    print("[OK] 4-6. Sync, chunked upload, conflict detection, revocation, and full remote purge verified on MySQL 8!")
    print("ALL MYSQL 8 BRIDGE SECURITY & WORKFLOW TESTS PASSED")


if __name__ == "__main__":
    main()
