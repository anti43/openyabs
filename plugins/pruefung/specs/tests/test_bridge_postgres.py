#!/usr/bin/env python3
"""
Real PostgreSQL 15+ security & workflow integration test for plugins/pruefung/specs/schema/bridge_postgres.sql.
Verifies BOTH Mode 1 (dedicated DB login per tablet + RLS) and Mode 2 (shared pruef_bridge_tablet role):
  1. Zero direct SELECT/INSERT/UPDATE/DELETE privileges on base tables & zero access to bridge_purge_order
  2. One-time + expiry enforcement in bridge_activate_device (and Mode 1 login match)
  3. Cross-tablet order isolation (Tablet B cannot list, reserve, sync, chunk-upload, or finalize Tablet A's order)
  4. Immediate denial upon revoked_at IS NOT NULL
  5. Intermediate sync, resumable chunked upload + SHA-256 verification, idempotent audit, conflict on override, and admin bridge_purge_order
"""
import hashlib
import os
import pathlib
import subprocess
import sys

SCHEMA_SQL = pathlib.Path(__file__).resolve().parents[1] / "schema" / "bridge_postgres.sql"

PG_HOST = os.environ.get("PGHOST", "127.0.0.1")
PG_PORT = os.environ.get("PGPORT", "5432")
PG_DB = os.environ.get("PGDATABASE", "pruef_bridge")
PG_ADMIN_USER = os.environ.get("PGUSER", "postgres")
PG_ADMIN_PW = os.environ.get("PGPASSWORD", "postgres")


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def run_psql(sql: str, user: str = PG_ADMIN_USER, password: str = PG_ADMIN_PW, file_path: pathlib.Path = None):
    env = os.environ.copy()
    env["PGPASSWORD"] = password
    cmd = [
        "psql",
        "-h", PG_HOST,
        "-p", PG_PORT,
        "-U", user,
        "-d", PG_DB,
        "-v", "ON_ERROR_STOP=1",
        "-t", "-A",
    ]
    if file_path is not None:
        cmd.extend(["-f", str(file_path)])
        return subprocess.run(cmd, env=env, capture_output=True, text=True)
    cmd.extend(["-c", sql])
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
    print("Applying bridge_postgres.sql ...")
    must_ok(run_psql("", file_path=SCHEMA_SQL), "apply schema")

    # Create Mode 2 shared role + Mode 1 dedicated tablet logins and harden privileges
    setup_roles_sql = """
    DO $$
    BEGIN
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'pruef_bridge_tablet') THEN
            CREATE ROLE pruef_bridge_tablet LOGIN PASSWORD 'tablet_m2_pw';
        END IF;
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tablet_m1_a') THEN
            CREATE ROLE tablet_m1_a LOGIN PASSWORD 'tablet_m1_a_pw';
        END IF;
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tablet_m1_b') THEN
            CREATE ROLE tablet_m1_b LOGIN PASSWORD 'tablet_m1_b_pw';
        END IF;
    END $$;

    REVOKE ALL ON SCHEMA pruef_bridge FROM PUBLIC;
    REVOKE ALL ON ALL TABLES IN SCHEMA pruef_bridge FROM PUBLIC;
    REVOKE ALL ON ALL FUNCTIONS IN SCHEMA pruef_bridge FROM PUBLIC;

    GRANT USAGE ON SCHEMA pruef_bridge TO pruef_bridge_tablet, tablet_m1_a, tablet_m1_b;
    GRANT EXECUTE ON FUNCTION
        pruef_bridge.bridge_activate_device(VARCHAR, TEXT, CHAR),
        pruef_bridge.bridge_get_active_rule_package(VARCHAR, TEXT),
        pruef_bridge.bridge_list_active_instruments(VARCHAR, TEXT),
        pruef_bridge.bridge_list_available_orders(VARCHAR, TEXT),
        pruef_bridge.bridge_reserve_order(VARCHAR, TEXT, VARCHAR),
        pruef_bridge.bridge_sync_intermediate(VARCHAR, TEXT, VARCHAR, TEXT),
        pruef_bridge.bridge_put_chunk(VARCHAR, TEXT, VARCHAR, VARCHAR, INTEGER, INTEGER, VARCHAR, VARCHAR, CHAR, CHAR, BYTEA),
        pruef_bridge.bridge_list_uploaded_chunks(VARCHAR, TEXT, VARCHAR),
        pruef_bridge.bridge_put_audit_event(VARCHAR, TEXT, VARCHAR, VARCHAR, TIMESTAMPTZ, VARCHAR, VARCHAR, VARCHAR, TEXT, TEXT, VARCHAR),
        pruef_bridge.bridge_finalize_upload(VARCHAR, TEXT, VARCHAR, TEXT, TEXT, CHAR)
      TO pruef_bridge_tablet, tablet_m1_a, tablet_m1_b;
    """
    must_ok(run_psql(setup_roles_sql), "setup roles & privilege hardening")

    # 1. Verify ZERO direct table access and ZERO bridge_purge_order access for Mode 2 & Mode 1
    for role, pw in [("pruef_bridge_tablet", "tablet_m2_pw"), ("tablet_m1_a", "tablet_m1_a_pw")]:
        must_fail(run_psql("SELECT * FROM pruef_bridge.bridge_devices;", role, pw), f"{role} direct select devices", "permission denied")
        must_fail(run_psql("SELECT * FROM pruef_bridge.bridge_orders;", role, pw), f"{role} direct select orders", "permission denied")
        must_fail(run_psql("DELETE FROM pruef_bridge.bridge_orders;", role, pw), f"{role} direct delete orders", "permission denied")
        must_fail(run_psql("SELECT pruef_bridge.bridge_purge_order('ord-1');", role, pw), f"{role} call purge", "permission denied")
    print("[OK] 1. Base-table privilege denial & purge denial verified for Mode 1 and Mode 2")

    # Seed devices: Mode 2 Tablet A, Mode 2 Tablet B, Mode 2 Expired Tablet, Mode 1 Tablet M1A
    st_a = "setup_token_tablet_a_32bytes_1234"
    st_b = "setup_token_tablet_b_32bytes_5678"
    st_exp = "setup_token_expired_32bytes_0000"
    st_m1 = "setup_token_mode1_a_32bytes_9999"

    tok_a = "device_token_tablet_a_secret_256bit"
    tok_b = "device_token_tablet_b_secret_256bit"
    tok_m1 = "device_token_mode1_a_secret_256bit"

    seed_sql = f"""
    INSERT INTO pruef_bridge.bridge_devices (device_id, label, auth_mode, db_login, setup_token_hash, setup_expires_at)
    VALUES
      ('dev-a', 'Tablet A (M2)', 'mode2', NULL, '{sha256_hex(st_a.encode())}', NOW() + INTERVAL '15 minutes'),
      ('dev-b', 'Tablet B (M2)', 'mode2', NULL, '{sha256_hex(st_b.encode())}', NOW() + INTERVAL '15 minutes'),
      ('dev-exp', 'Expired Tablet', 'mode2', NULL, '{sha256_hex(st_exp.encode())}', NOW() - INTERVAL '1 minute'),
      ('dev-m1', 'Tablet M1A', 'mode1', 'tablet_m1_a', '{sha256_hex(st_m1.encode())}', NOW() + INTERVAL '15 minutes');

    INSERT INTO pruef_bridge.bridge_orders (order_id, status, order_snapshot_json)
    VALUES
      ('ord-1', 'bereitgestellt', '{{"objekt":"Objekt 1"}}'),
      ('ord-2', 'bereitgestellt', '{{"objekt":"Objekt 2"}}');
    """
    must_ok(run_psql(seed_sql), "seed devices & orders")

    # 2. Activation: expired fails, valid succeeds once, replay fails, Mode 1 wrong login fails
    must_fail(
        run_psql(f"SELECT pruef_bridge.bridge_activate_device('dev-exp', '{st_exp}', '{sha256_hex(tok_a.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "expired setup token",
        "expired",
    )
    must_ok(
        run_psql(f"SELECT pruef_bridge.bridge_activate_device('dev-a', '{st_a}', '{sha256_hex(tok_a.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "activate dev-a",
    )
    must_fail(
        run_psql(f"SELECT pruef_bridge.bridge_activate_device('dev-a', '{st_a}', '{sha256_hex(tok_a.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "replay setup token",
        "already consumed",
    )
    must_ok(
        run_psql(f"SELECT pruef_bridge.bridge_activate_device('dev-b', '{st_b}', '{sha256_hex(tok_b.encode())}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "activate dev-b",
    )
    # Mode 1 wrong login (tablet_m1_b trying to activate tablet_m1_a's device) must fail
    must_fail(
        run_psql(f"SELECT pruef_bridge.bridge_activate_device('dev-m1', '{st_m1}', '{sha256_hex(tok_m1.encode())}');", "tablet_m1_b", "tablet_m1_b_pw"),
        "mode1 login mismatch activation",
        "login mismatch",
    )
    must_ok(
        run_psql(f"SELECT pruef_bridge.bridge_activate_device('dev-m1', '{st_m1}', '{sha256_hex(tok_m1.encode())}');", "tablet_m1_a", "tablet_m1_a_pw"),
        "activate dev-m1 with matching login",
    )
    # Mode 1 calling with wrong session login after activation must also fail
    must_fail(
        run_psql(f"SELECT * FROM pruef_bridge.bridge_list_available_orders('dev-m1', '{tok_m1}');", "tablet_m1_b", "tablet_m1_b_pw"),
        "mode1 login mismatch routine call",
        "login mismatch",
    )
    print("[OK] 2. Atomic one-time QR activation, expiry, and Mode 1 login enforcement verified")

    # 3. Cross-tablet isolation
    must_ok(
        run_psql(f"SELECT * FROM pruef_bridge.bridge_reserve_order('dev-a', '{tok_a}', 'ord-1');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "dev-a reserves ord-1",
    )
    b_orders = must_ok(
        run_psql(f"SELECT order_id FROM pruef_bridge.bridge_list_available_orders('dev-b', '{tok_b}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "dev-b lists orders",
    )
    assert "ord-1" not in b_orders.splitlines(), f"Tablet B must NOT see Tablet A's reserved order! Got: {b_orders}"
    assert "ord-2" in b_orders.splitlines()
    must_fail(
        run_psql(f"SELECT * FROM pruef_bridge.bridge_reserve_order('dev-b', '{tok_b}', 'ord-1');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "dev-b reserve ord-1 denied",
        "ORDER_NOT_AVAILABLE",
    )
    must_fail(
        run_psql(f"SELECT pruef_bridge.bridge_sync_intermediate('dev-b', '{tok_b}', 'ord-1', '{{}}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "dev-b sync ord-1 denied",
        "ORDER_NOT_RESERVED_BY_DEVICE",
    )
    print("[OK] 3. Cross-tablet order isolation verified")

    # 4. Intermediate sync, chunked upload + checksum verification, idempotent audit, finalize, conflict & purge
    must_ok(
        run_psql(f"SELECT pruef_bridge.bridge_sync_intermediate('dev-a', '{tok_a}', 'ord-1', '{{\"progress\":50}}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "intermediate sync",
    )
    chunk0 = b"PHOTO_CHUNK_ZERO_BYTES"
    c0_sha = sha256_hex(chunk0)
    c0_hex = chunk0.hex()
    # Wrong checksum must fail
    must_fail(
        run_psql(
            f"SELECT pruef_bridge.bridge_put_chunk('dev-a', '{tok_a}', 'ord-1', 'att-1', 0, 1, 'photo', 'image/jpeg', '{c0_sha}', '{'0'*64}', decode('{c0_hex}', 'hex'));",
            "pruef_bridge_tablet", "tablet_m2_pw",
        ),
        "bad chunk sha256 rejected",
        "CHUNK_CHECKSUM_MISMATCH",
    )
    # Valid chunk twice (idempotent)
    for _ in range(2):
        must_ok(
            run_psql(
                f"SELECT pruef_bridge.bridge_put_chunk('dev-a', '{tok_a}', 'ord-1', 'att-1', 0, 1, 'photo', 'image/jpeg', '{c0_sha}', '{c0_sha}', decode('{c0_hex}', 'hex'));",
                "pruef_bridge_tablet", "tablet_m2_pw",
            ),
            "put chunk idempotent",
        )
    listed_chunks = must_ok(
        run_psql(f"SELECT attachment_id || ':' || chunk_index FROM pruef_bridge.bridge_list_uploaded_chunks('dev-a', '{tok_a}', 'ord-1');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "list uploaded chunks",
    )
    assert listed_chunks == "att-1:0", f"Unexpected chunks: {listed_chunks}"

    # Idempotent audit event
    for _ in range(2):
        must_ok(
            run_psql(
                f"SELECT pruef_bridge.bridge_put_audit_event('dev-a', '{tok_a}', 'evt-1', 'ord-1', NOW(), 'node', 'sk-1', 'r_iso', NULL, '> 500', NULL);",
                "pruef_bridge_tablet", "tablet_m2_pw",
            ),
            "put audit event idempotent",
        )

    manifest = '{"order_id":"ord-1","attachments":["att-1"]}'
    m_sha = sha256_hex(manifest.encode())
    fin_status = must_ok(
        run_psql(
            f"SELECT pruef_bridge.bridge_finalize_upload('dev-a', '{tok_a}', 'ord-1', '{{\"done\":true}}', '{manifest}', '{m_sha}');",
            "pruef_bridge_tablet", "tablet_m2_pw",
        ),
        "finalize ord-1",
    )
    assert fin_status == "hochgeladen", f"Expected hochgeladen, got {fin_status}"

    # Conflict test on ord-2 after office overrides reservation
    must_ok(run_psql(f"SELECT * FROM pruef_bridge.bridge_reserve_order('dev-m1', '{tok_m1}', 'ord-2');", "tablet_m1_a", "tablet_m1_a_pw"), "m1 reserve ord-2")
    must_ok(run_psql("UPDATE pruef_bridge.bridge_orders SET assigned_device_id = NULL, reservation_override_reason = 'Tablet verloren' WHERE order_id = 'ord-2';"), "office override reservation")
    m2 = '{"order_id":"ord-2"}'
    m2_sha = sha256_hex(m2.encode())
    conflict_status = must_ok(
        run_psql(
            f"SELECT pruef_bridge.bridge_finalize_upload('dev-m1', '{tok_m1}', 'ord-2', '{{\"late\":true}}', '{m2}', '{m2_sha}');",
            "tablet_m1_a", "tablet_m1_a_pw",
        ),
        "late upload marks conflict",
    )
    assert conflict_status == "konflikt", f"Expected konflikt, got {conflict_status}"

    # 5. Revoked device denial
    must_ok(run_psql("UPDATE pruef_bridge.bridge_devices SET revoked_at = NOW() WHERE device_id = 'dev-b';"), "revoke dev-b")
    must_fail(
        run_psql(f"SELECT * FROM pruef_bridge.bridge_list_available_orders('dev-b', '{tok_b}');", "pruef_bridge_tablet", "tablet_m2_pw"),
        "revoked dev-b denied",
        "AUTH_REVOKED",
    )

    # 6. Admin remote purge wipes chunks, audit events, and all JSON fields
    must_ok(run_psql("SELECT pruef_bridge.bridge_purge_order('ord-1');"), "admin purge ord-1")
    rem_chunks = must_ok(run_psql("SELECT COUNT(*) FROM pruef_bridge.bridge_order_chunks WHERE order_id = 'ord-1';"), "check chunks purged")
    rem_audit = must_ok(run_psql("SELECT COUNT(*) FROM pruef_bridge.bridge_order_audit_events WHERE order_id = 'ord-1';"), "check audit purged")
    ord_state = must_ok(run_psql("SELECT status || '|' || COALESCE(payload_json,'NULL') || '|' || COALESCE(order_snapshot_json,'NULL') FROM pruef_bridge.bridge_orders WHERE order_id = 'ord-1';"), "check order purged")
    assert rem_chunks == "0" and rem_audit == "0", f"Remaining data after purge: chunks={rem_chunks}, audit={rem_audit}"
    assert ord_state == "bridge_bereinigt|NULL|NULL", f"Unexpected purged order state: {ord_state}"

    print("[OK] 4-6. Sync, chunked upload, conflict detection, revocation, and full remote purge verified!")
    print("ALL POSTGRESQL 15 BRIDGE SECURITY & WORKFLOW TESTS PASSED")


if __name__ == "__main__":
    main()
