-- =============================================================================
-- OpenYaBS Prüf-System – Ephemeral Remote-SQL-Bridge Schema (PostgreSQL 15+)
-- =============================================================================
-- System of Record is ALWAYS local openYabs.
-- This schema (pruef_bridge) is strictly a transient transport/sync bridge.
-- No yabs core tables (contacts, items, accounting, GoBD) ever exist here.
--
-- Supports:
--   Mode 1: Dedicated DB login per tablet (CURRENT_USER + RLS + SECURITY DEFINER)
--   Mode 2: Shared restricted role pruef_bridge_tablet + atomic (device_id, sha256(device_token))
--           with ZERO direct privileges on base tables (EXECUTE on functions only).
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE SCHEMA IF NOT EXISTS pruef_bridge;

-- -----------------------------------------------------------------------------
-- 1. Base tables (owned by pruef_bridge_admin; NO privileges for tablets)
-- -----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS pruef_bridge.bridge_devices (
    device_id          VARCHAR(36)  PRIMARY KEY,
    label              VARCHAR(120) NOT NULL,
    auth_mode          VARCHAR(16)  NOT NULL CHECK (auth_mode IN ('mode1', 'mode2')),
    db_login           VARCHAR(120),
    setup_token_hash   CHAR(64),
    setup_expires_at   TIMESTAMPTZ,
    device_token_hash  CHAR(64),
    activated_at       TIMESTAMPTZ,
    revoked_at         TIMESTAMPTZ,
    last_seen_at       TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS pruef_bridge.bridge_rule_packages (
    paket_uuid         VARCHAR(36)  PRIMARY KEY,
    paket_id           VARCHAR(80)  NOT NULL,
    rules_version      VARCHAR(32)  NOT NULL,
    katalog_version    VARCHAR(16)  NOT NULL,
    sha256             CHAR(64)     NOT NULL,
    is_draft           BOOLEAN      NOT NULL DEFAULT TRUE,
    canonical_json     TEXT         NOT NULL,
    published_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    active             BOOLEAN      NOT NULL DEFAULT TRUE
);

CREATE TABLE IF NOT EXISTS pruef_bridge.bridge_instruments (
    instrument_id            VARCHAR(36)      PRIMARY KEY,
    label                    VARCHAR(120)     NOT NULL,
    manufacturer             VARCHAR(120),
    model                    VARCHAR(120),
    serial_number            VARCHAR(120),
    calibration_valid_until  DATE,
    uncertainty_percent      DOUBLE PRECISION,
    active                   BOOLEAN          NOT NULL DEFAULT TRUE,
    updated_at               TIMESTAMPTZ      NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS pruef_bridge.bridge_orders (
    order_id                     VARCHAR(36)  PRIMARY KEY,
    assigned_device_id           VARCHAR(36)  REFERENCES pruef_bridge.bridge_devices(device_id),
    status                       VARCHAR(32)  NOT NULL CHECK (status IN (
                                     'bereitgestellt', 'reserviert', 'hochgeladen',
                                     'uebernommen', 'bridge_bereinigt', 'konflikt'
                                 )),
    order_snapshot_json          TEXT,
    payload_json                 TEXT,
    manifest_json                TEXT,
    manifest_sha256              CHAR(64),
    intermediate_sync_at         TIMESTAMPTZ,
    reserved_at                  TIMESTAMPTZ,
    uploaded_at                  TIMESTAMPTZ,
    accepted_at                  TIMESTAMPTZ,
    purged_at                    TIMESTAMPTZ,
    reservation_override_reason  VARCHAR(500),
    created_at                   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at                   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS pruef_bridge.bridge_order_chunks (
    order_id           VARCHAR(36)  NOT NULL REFERENCES pruef_bridge.bridge_orders(order_id) ON DELETE CASCADE,
    attachment_id      VARCHAR(36)  NOT NULL,
    chunk_index        INTEGER      NOT NULL CHECK (chunk_index >= 0),
    total_chunks       INTEGER      NOT NULL CHECK (total_chunks >= 1),
    attachment_kind    VARCHAR(32)  NOT NULL CHECK (attachment_kind IN ('photo', 'thermography', 'signature', 'payload')),
    mime_type          VARCHAR(80)  NOT NULL,
    attachment_sha256  CHAR(64)     NOT NULL,
    chunk_sha256       CHAR(64)     NOT NULL,
    chunk_data         BYTEA        NOT NULL,
    uploaded_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (order_id, attachment_id, chunk_index)
);

CREATE TABLE IF NOT EXISTS pruef_bridge.bridge_order_audit_events (
    event_id           VARCHAR(36)  PRIMARY KEY,
    order_id           VARCHAR(36)  NOT NULL REFERENCES pruef_bridge.bridge_orders(order_id) ON DELETE CASCADE,
    device_id          VARCHAR(36)  NOT NULL REFERENCES pruef_bridge.bridge_devices(device_id),
    occurred_at        TIMESTAMPTZ  NOT NULL,
    entity_type        VARCHAR(64)  NOT NULL,
    entity_id          VARCHAR(36)  NOT NULL,
    field_name         VARCHAR(120) NOT NULL,
    old_value          TEXT,
    new_value          TEXT,
    reason             VARCHAR(500)
);

CREATE INDEX IF NOT EXISTS idx_bridge_orders_status ON pruef_bridge.bridge_orders(status);
CREATE INDEX IF NOT EXISTS idx_bridge_orders_device ON pruef_bridge.bridge_orders(assigned_device_id);
CREATE INDEX IF NOT EXISTS idx_bridge_chunks_order  ON pruef_bridge.bridge_order_chunks(order_id);
CREATE INDEX IF NOT EXISTS idx_bridge_audit_order   ON pruef_bridge.bridge_order_audit_events(order_id);

-- -----------------------------------------------------------------------------
-- 2. Row-Level Security (defense in depth for Mode 1 logins)
-- -----------------------------------------------------------------------------
ALTER TABLE pruef_bridge.bridge_orders ENABLE ROW LEVEL SECURITY;
ALTER TABLE pruef_bridge.bridge_order_chunks ENABLE ROW LEVEL SECURITY;
ALTER TABLE pruef_bridge.bridge_order_audit_events ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS p_mode1_orders ON pruef_bridge.bridge_orders;
CREATE POLICY p_mode1_orders ON pruef_bridge.bridge_orders
    FOR SELECT
    USING (
        EXISTS (
            SELECT 1 FROM pruef_bridge.bridge_devices d
            WHERE d.db_login = CURRENT_USER
              AND d.auth_mode = 'mode1'
              AND d.revoked_at IS NULL
              AND d.activated_at IS NOT NULL
              AND (
                  bridge_orders.assigned_device_id = d.device_id
                  OR (bridge_orders.assigned_device_id IS NULL AND bridge_orders.status = 'bereitgestellt')
              )
        )
    );

-- Mode 1 read-only convenience view filtered by CURRENT_USER
CREATE OR REPLACE VIEW pruef_bridge.v_my_orders AS
SELECT o.order_id, o.status, o.order_snapshot_json, o.reserved_at, o.updated_at
FROM pruef_bridge.bridge_orders o
JOIN pruef_bridge.bridge_devices d
  ON d.db_login = CURRENT_USER
 AND d.auth_mode = 'mode1'
 AND d.revoked_at IS NULL
 AND d.activated_at IS NOT NULL
WHERE o.assigned_device_id = d.device_id
   OR (o.assigned_device_id IS NULL AND o.status = 'bereitgestellt');

-- -----------------------------------------------------------------------------
-- 3. Internal authentication helper (SECURITY DEFINER, locked search_path)
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION pruef_bridge._sha256_hex(p_secret TEXT)
RETURNS CHAR(64)
LANGUAGE sql
IMMUTABLE STRICT
SET search_path = pruef_bridge, public
AS $$
    SELECT encode(digest(convert_to(p_secret, 'UTF8'), 'sha256'), 'hex')::CHAR(64);
$$;

CREATE OR REPLACE FUNCTION pruef_bridge._sha256_bytes_hex(p_data BYTEA)
RETURNS CHAR(64)
LANGUAGE sql
IMMUTABLE STRICT
SET search_path = pruef_bridge, public
AS $$
    SELECT encode(digest(p_data, 'sha256'), 'hex')::CHAR(64);
$$;

CREATE OR REPLACE FUNCTION pruef_bridge._require_active_device(
    p_device_id    VARCHAR(36),
    p_device_token TEXT
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
DECLARE
    v_dev pruef_bridge.bridge_devices%ROWTYPE;
BEGIN
    IF p_device_id IS NULL OR p_device_token IS NULL OR length(p_device_token) < 16 THEN
        RAISE EXCEPTION 'AUTH_FAILED: invalid credentials';
    END IF;

    SELECT * INTO v_dev
    FROM pruef_bridge.bridge_devices
    WHERE device_id = p_device_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'AUTH_FAILED: unknown device';
    END IF;

    IF v_dev.revoked_at IS NOT NULL THEN
        RAISE EXCEPTION 'AUTH_REVOKED: device is revoked';
    END IF;

    IF v_dev.activated_at IS NULL OR v_dev.device_token_hash IS NULL THEN
        RAISE EXCEPTION 'AUTH_NOT_ACTIVATED: device not activated';
    END IF;

    IF v_dev.auth_mode = 'mode1' AND (v_dev.db_login IS NULL OR v_dev.db_login <> SESSION_USER) THEN
        RAISE EXCEPTION 'AUTH_FAILED: login mismatch for mode1 device';
    END IF;

    IF v_dev.device_token_hash <> pruef_bridge._sha256_hex(p_device_token) THEN
        RAISE EXCEPTION 'AUTH_FAILED: token mismatch';
    END IF;

    UPDATE pruef_bridge.bridge_devices
    SET last_seen_at = NOW()
    WHERE device_id = p_device_id;
END;
$$;

-- -----------------------------------------------------------------------------
-- 4. Tablet-callable SECURITY DEFINER functions (Mode 1 & Mode 2)
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_activate_device(
    p_device_id             VARCHAR(36),
    p_setup_token           TEXT,
    p_new_device_token_hash CHAR(64)
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
DECLARE
    v_dev pruef_bridge.bridge_devices%ROWTYPE;
BEGIN
    IF p_new_device_token_hash IS NULL OR p_new_device_token_hash !~ '^[0-9a-f]{64}$' THEN
        RAISE EXCEPTION 'ACTIVATION_FAILED: invalid device token hash';
    END IF;

    SELECT * INTO v_dev
    FROM pruef_bridge.bridge_devices
    WHERE device_id = p_device_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'ACTIVATION_FAILED: unknown device';
    END IF;

    IF v_dev.revoked_at IS NOT NULL THEN
        RAISE EXCEPTION 'ACTIVATION_FAILED: device revoked';
    END IF;

    IF v_dev.activated_at IS NOT NULL OR v_dev.setup_token_hash IS NULL THEN
        RAISE EXCEPTION 'ACTIVATION_FAILED: setup token already consumed';
    END IF;

    IF v_dev.setup_expires_at IS NULL OR v_dev.setup_expires_at < NOW() THEN
        RAISE EXCEPTION 'ACTIVATION_FAILED: setup token expired';
    END IF;

    IF v_dev.auth_mode = 'mode1' AND (v_dev.db_login IS NULL OR v_dev.db_login <> SESSION_USER) THEN
        RAISE EXCEPTION 'ACTIVATION_FAILED: login mismatch';
    END IF;

    IF v_dev.setup_token_hash <> pruef_bridge._sha256_hex(p_setup_token) THEN
        RAISE EXCEPTION 'ACTIVATION_FAILED: invalid setup token';
    END IF;

    UPDATE pruef_bridge.bridge_devices
    SET device_token_hash = p_new_device_token_hash,
        activated_at      = NOW(),
        last_seen_at      = NOW(),
        setup_token_hash  = NULL,
        setup_expires_at  = NULL
    WHERE device_id = p_device_id;

    RETURN TRUE;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_get_active_rule_package(
    p_device_id    VARCHAR(36),
    p_device_token TEXT
)
RETURNS TABLE (
    paket_uuid       VARCHAR(36),
    paket_id         VARCHAR(80),
    rules_version    VARCHAR(32),
    katalog_version  VARCHAR(16),
    sha256           CHAR(64),
    is_draft         BOOLEAN,
    canonical_json   TEXT,
    published_at     TIMESTAMPTZ
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);
    RETURN QUERY
    SELECT rp.paket_uuid, rp.paket_id, rp.rules_version, rp.katalog_version,
           rp.sha256, rp.is_draft, rp.canonical_json, rp.published_at
    FROM pruef_bridge.bridge_rule_packages rp
    WHERE rp.active = TRUE
    ORDER BY rp.published_at DESC
    LIMIT 1;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_list_active_instruments(
    p_device_id    VARCHAR(36),
    p_device_token TEXT
)
RETURNS TABLE (
    instrument_id            VARCHAR(36),
    label                    VARCHAR(120),
    manufacturer             VARCHAR(120),
    model                    VARCHAR(120),
    serial_number            VARCHAR(120),
    calibration_valid_until  DATE,
    uncertainty_percent      DOUBLE PRECISION
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);
    RETURN QUERY
    SELECT i.instrument_id, i.label, i.manufacturer, i.model, i.serial_number,
           i.calibration_valid_until, i.uncertainty_percent
    FROM pruef_bridge.bridge_instruments i
    WHERE i.active = TRUE
    ORDER BY i.label;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_list_available_orders(
    p_device_id    VARCHAR(36),
    p_device_token TEXT
)
RETURNS TABLE (
    order_id             VARCHAR(36),
    status               VARCHAR(32),
    order_snapshot_json  TEXT,
    reserved_at          TIMESTAMPTZ,
    updated_at           TIMESTAMPTZ
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);
    RETURN QUERY
    SELECT o.order_id, o.status, o.order_snapshot_json, o.reserved_at, o.updated_at
    FROM pruef_bridge.bridge_orders o
    WHERE (o.status = 'bereitgestellt' AND (o.assigned_device_id IS NULL OR o.assigned_device_id = p_device_id))
       OR (o.status = 'reserviert' AND o.assigned_device_id = p_device_id)
    ORDER BY o.created_at ASC;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_reserve_order(
    p_device_id    VARCHAR(36),
    p_device_token TEXT,
    p_order_id     VARCHAR(36)
)
RETURNS TABLE (
    order_id             VARCHAR(36),
    status               VARCHAR(32),
    order_snapshot_json  TEXT
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
DECLARE
    v_ord pruef_bridge.bridge_orders%ROWTYPE;
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);

    SELECT * INTO v_ord
    FROM pruef_bridge.bridge_orders
    WHERE bridge_orders.order_id = p_order_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'ORDER_NOT_FOUND';
    END IF;

    IF v_ord.status = 'reserviert' AND v_ord.assigned_device_id = p_device_id THEN
        RETURN QUERY SELECT v_ord.order_id, v_ord.status, v_ord.order_snapshot_json;
        RETURN;
    END IF;

    IF v_ord.status <> 'bereitgestellt' OR (v_ord.assigned_device_id IS NOT NULL AND v_ord.assigned_device_id <> p_device_id) THEN
        RAISE EXCEPTION 'ORDER_NOT_AVAILABLE';
    END IF;

    UPDATE pruef_bridge.bridge_orders
    SET assigned_device_id = p_device_id,
        status             = 'reserviert',
        reserved_at        = NOW(),
        updated_at         = NOW()
    WHERE bridge_orders.order_id = p_order_id;

    RETURN QUERY
    SELECT o.order_id, o.status, o.order_snapshot_json
    FROM pruef_bridge.bridge_orders o
    WHERE o.order_id = p_order_id;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_sync_intermediate(
    p_device_id    VARCHAR(36),
    p_device_token TEXT,
    p_order_id     VARCHAR(36),
    p_payload_json TEXT
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
DECLARE
    v_rows INTEGER;
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);

    UPDATE pruef_bridge.bridge_orders
    SET payload_json         = p_payload_json,
        intermediate_sync_at = NOW(),
        updated_at           = NOW()
    WHERE order_id = p_order_id
      AND assigned_device_id = p_device_id
      AND status = 'reserviert';

    GET DIAGNOSTICS v_rows = ROW_COUNT;
    IF v_rows = 0 THEN
        RAISE EXCEPTION 'ORDER_NOT_RESERVED_BY_DEVICE';
    END IF;
    RETURN TRUE;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_put_chunk(
    p_device_id        VARCHAR(36),
    p_device_token     TEXT,
    p_order_id         VARCHAR(36),
    p_attachment_id    VARCHAR(36),
    p_chunk_index      INTEGER,
    p_total_chunks     INTEGER,
    p_attachment_kind  VARCHAR(32),
    p_mime_type        VARCHAR(80),
    p_attachment_sha256 CHAR(64),
    p_chunk_sha256     CHAR(64),
    p_chunk_data       BYTEA
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
DECLARE
    v_ord pruef_bridge.bridge_orders%ROWTYPE;
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);

    SELECT * INTO v_ord
    FROM pruef_bridge.bridge_orders
    WHERE order_id = p_order_id;

    IF NOT FOUND OR (v_ord.assigned_device_id <> p_device_id AND v_ord.reservation_override_reason IS NULL) THEN
        RAISE EXCEPTION 'ORDER_ACCESS_DENIED';
    END IF;

    IF v_ord.status NOT IN ('reserviert', 'konflikt') THEN
        RAISE EXCEPTION 'ORDER_NOT_WRITABLE';
    END IF;

    IF pruef_bridge._sha256_bytes_hex(p_chunk_data) <> p_chunk_sha256 THEN
        RAISE EXCEPTION 'CHUNK_CHECKSUM_MISMATCH';
    END IF;

    INSERT INTO pruef_bridge.bridge_order_chunks (
        order_id, attachment_id, chunk_index, total_chunks,
        attachment_kind, mime_type, attachment_sha256, chunk_sha256, chunk_data
    ) VALUES (
        p_order_id, p_attachment_id, p_chunk_index, p_total_chunks,
        p_attachment_kind, p_mime_type, p_attachment_sha256, p_chunk_sha256, p_chunk_data
    )
    ON CONFLICT (order_id, attachment_id, chunk_index) DO NOTHING;

    RETURN TRUE;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_list_uploaded_chunks(
    p_device_id    VARCHAR(36),
    p_device_token TEXT,
    p_order_id     VARCHAR(36)
)
RETURNS TABLE (
    attachment_id  VARCHAR(36),
    chunk_index    INTEGER,
    chunk_sha256   CHAR(64)
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);
    IF NOT EXISTS (
        SELECT 1 FROM pruef_bridge.bridge_orders o
        WHERE o.order_id = p_order_id
          AND o.assigned_device_id = p_device_id
    ) THEN
        RAISE EXCEPTION 'ORDER_ACCESS_DENIED';
    END IF;

    RETURN QUERY
    SELECT c.attachment_id, c.chunk_index, c.chunk_sha256
    FROM pruef_bridge.bridge_order_chunks c
    WHERE c.order_id = p_order_id
    ORDER BY c.attachment_id, c.chunk_index;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_put_audit_event(
    p_device_id    VARCHAR(36),
    p_device_token TEXT,
    p_event_id     VARCHAR(36),
    p_order_id     VARCHAR(36),
    p_occurred_at  TIMESTAMPTZ,
    p_entity_type  VARCHAR(64),
    p_entity_id    VARCHAR(36),
    p_field_name   VARCHAR(120),
    p_old_value    TEXT,
    p_new_value    TEXT,
    p_reason       VARCHAR(500)
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
DECLARE
    v_ord pruef_bridge.bridge_orders%ROWTYPE;
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);

    SELECT * INTO v_ord
    FROM pruef_bridge.bridge_orders
    WHERE order_id = p_order_id;

    IF NOT FOUND OR (v_ord.assigned_device_id <> p_device_id AND v_ord.reservation_override_reason IS NULL) THEN
        RAISE EXCEPTION 'ORDER_ACCESS_DENIED';
    END IF;

    INSERT INTO pruef_bridge.bridge_order_audit_events (
        event_id, order_id, device_id, occurred_at,
        entity_type, entity_id, field_name, old_value, new_value, reason
    ) VALUES (
        p_event_id, p_order_id, p_device_id, p_occurred_at,
        p_entity_type, p_entity_id, p_field_name, p_old_value, p_new_value, p_reason
    )
    ON CONFLICT (event_id) DO NOTHING;

    RETURN TRUE;
END;
$$;

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_finalize_upload(
    p_device_id       VARCHAR(36),
    p_device_token    TEXT,
    p_order_id        VARCHAR(36),
    p_payload_json    TEXT,
    p_manifest_json   TEXT,
    p_manifest_sha256 CHAR(64)
)
RETURNS VARCHAR(32)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
DECLARE
    v_ord        pruef_bridge.bridge_orders%ROWTYPE;
    v_new_status VARCHAR(32);
BEGIN
    PERFORM pruef_bridge._require_active_device(p_device_id, p_device_token);

    IF pruef_bridge._sha256_hex(p_manifest_json) <> p_manifest_sha256 THEN
        RAISE EXCEPTION 'MANIFEST_CHECKSUM_MISMATCH';
    END IF;

    SELECT * INTO v_ord
    FROM pruef_bridge.bridge_orders
    WHERE order_id = p_order_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'ORDER_NOT_FOUND';
    END IF;

    -- Idempotent repeat of already uploaded order by same device
    IF v_ord.status = 'hochgeladen' AND v_ord.assigned_device_id = p_device_id
       AND v_ord.manifest_sha256 = p_manifest_sha256 THEN
        RETURN 'hochgeladen';
    END IF;

    -- If reservation was overridden by the office, never silently discard: mark conflict!
    IF v_ord.assigned_device_id IS DISTINCT FROM p_device_id THEN
        IF v_ord.reservation_override_reason IS NOT NULL THEN
            v_new_status := 'konflikt';
        ELSE
            RAISE EXCEPTION 'ORDER_ACCESS_DENIED';
        END IF;
    ELSIF v_ord.status <> 'reserviert' THEN
        RAISE EXCEPTION 'ORDER_INVALID_STATE';
    ELSE
        v_new_status := 'hochgeladen';
    END IF;

    UPDATE pruef_bridge.bridge_orders
    SET payload_json    = p_payload_json,
        manifest_json   = p_manifest_json,
        manifest_sha256 = p_manifest_sha256,
        status          = v_new_status,
        uploaded_at     = NOW(),
        updated_at      = NOW()
    WHERE order_id = p_order_id;

    RETURN v_new_status;
END;
$$;

-- -----------------------------------------------------------------------------
-- 5. Admin-only Remote Purge Routine (NOT granted to tablets!)
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION pruef_bridge.bridge_purge_order(
    p_order_id VARCHAR(36)
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pruef_bridge, pg_temp
AS $$
BEGIN
    DELETE FROM pruef_bridge.bridge_order_chunks WHERE order_id = p_order_id;
    DELETE FROM pruef_bridge.bridge_order_audit_events WHERE order_id = p_order_id;

    UPDATE pruef_bridge.bridge_orders
    SET order_snapshot_json = NULL,
        payload_json        = NULL,
        manifest_json       = NULL,
        manifest_sha256     = NULL,
        status              = 'bridge_bereinigt',
        purged_at           = NOW(),
        updated_at          = NOW()
    WHERE order_id = p_order_id;

    RETURN FOUND;
END;
$$;

-- -----------------------------------------------------------------------------
-- 6. Privilege Hardening (Execute by admin during setup)
-- -----------------------------------------------------------------------------
-- Example role grant sequence (replace role names if customized):
--   REVOKE ALL ON SCHEMA pruef_bridge FROM PUBLIC;
--   REVOKE ALL ON ALL TABLES IN SCHEMA pruef_bridge FROM PUBLIC;
--   REVOKE ALL ON ALL FUNCTIONS IN SCHEMA pruef_bridge FROM PUBLIC;
--   GRANT USAGE ON SCHEMA pruef_bridge TO pruef_bridge_tablet;
--   GRANT EXECUTE ON FUNCTION
--       pruef_bridge.bridge_activate_device(VARCHAR, TEXT, CHAR),
--       pruef_bridge.bridge_get_active_rule_package(VARCHAR, TEXT),
--       pruef_bridge.bridge_list_active_instruments(VARCHAR, TEXT),
--       pruef_bridge.bridge_list_available_orders(VARCHAR, TEXT),
--       pruef_bridge.bridge_reserve_order(VARCHAR, TEXT, VARCHAR),
--       pruef_bridge.bridge_sync_intermediate(VARCHAR, TEXT, VARCHAR, TEXT),
--       pruef_bridge.bridge_put_chunk(VARCHAR, TEXT, VARCHAR, VARCHAR, INTEGER, INTEGER, VARCHAR, VARCHAR, CHAR, CHAR, BYTEA),
--       pruef_bridge.bridge_list_uploaded_chunks(VARCHAR, TEXT, VARCHAR),
--       pruef_bridge.bridge_put_audit_event(VARCHAR, TEXT, VARCHAR, VARCHAR, TIMESTAMPTZ, VARCHAR, VARCHAR, VARCHAR, TEXT, TEXT, VARCHAR),
--       pruef_bridge.bridge_finalize_upload(VARCHAR, TEXT, VARCHAR, TEXT, TEXT, CHAR)
--     TO pruef_bridge_tablet;
--   -- NOTE: bridge_purge_order and _require_active_device are NEVER granted to pruef_bridge_tablet!
