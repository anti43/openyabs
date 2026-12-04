-- =============================================================================
-- OpenYaBS Prüf-System – Ephemeral Remote-SQL-Bridge Schema (MySQL 8+ / MariaDB 10.6+)
-- =============================================================================
-- System of Record is ALWAYS local openYabs.
-- Uses ONLY Stored Procedures (NO Stored Functions!) to avoid requiring
-- log_bin_trust_function_creators or SUPER on MySQL servers with binlog enabled.
--
-- Supports:
--   Mode 1: Dedicated DB login per tablet (SUBSTRING_INDEX(USER(), '@', 1) + SQL SECURITY DEFINER)
--   Mode 2: Shared restricted user pruef_bridge_tablet + atomic (device_id, SHA2(device_token, 256))
--           with ZERO direct privileges on base tables (EXECUTE on procedures only).
-- =============================================================================

CREATE TABLE IF NOT EXISTS bridge_devices (
    device_id          VARCHAR(36)  PRIMARY KEY,
    label              VARCHAR(120) NOT NULL,
    auth_mode          VARCHAR(16)  NOT NULL,
    db_login           VARCHAR(120),
    setup_token_hash   CHAR(64),
    setup_expires_at   DATETIME(3),
    device_token_hash  CHAR(64),
    activated_at       DATETIME(3),
    revoked_at         DATETIME(3),
    last_seen_at       DATETIME(3),
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT chk_bridge_dev_mode CHECK (auth_mode IN ('mode1', 'mode2'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bridge_rule_packages (
    paket_uuid         VARCHAR(36)  PRIMARY KEY,
    paket_id           VARCHAR(80)  NOT NULL,
    rules_version      VARCHAR(32)  NOT NULL,
    katalog_version    VARCHAR(16)  NOT NULL,
    sha256             CHAR(64)     NOT NULL,
    is_draft           TINYINT(1)   NOT NULL DEFAULT 1,
    canonical_json     LONGTEXT     NOT NULL,
    published_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    active             TINYINT(1)   NOT NULL DEFAULT 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bridge_instruments (
    instrument_id            VARCHAR(36)  PRIMARY KEY,
    label                    VARCHAR(120) NOT NULL,
    manufacturer             VARCHAR(120),
    model                    VARCHAR(120),
    serial_number            VARCHAR(120),
    calibration_valid_until  DATE,
    uncertainty_percent      DOUBLE,
    active                   TINYINT(1)   NOT NULL DEFAULT 1,
    updated_at               DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bridge_orders (
    order_id                     VARCHAR(36)  PRIMARY KEY,
    assigned_device_id           VARCHAR(36),
    status                       VARCHAR(32)  NOT NULL,
    order_snapshot_json          LONGTEXT,
    payload_json                 LONGTEXT,
    manifest_json                LONGTEXT,
    manifest_sha256              CHAR(64),
    intermediate_sync_at         DATETIME(3),
    reserved_at                  DATETIME(3),
    uploaded_at                  DATETIME(3),
    accepted_at                  DATETIME(3),
    purged_at                    DATETIME(3),
    reservation_override_reason  VARCHAR(500),
    created_at                   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at                   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_bridge_orders_device FOREIGN KEY (assigned_device_id) REFERENCES bridge_devices(device_id),
    CONSTRAINT chk_bridge_order_status CHECK (status IN (
        'bereitgestellt', 'reserviert', 'hochgeladen',
        'uebernommen', 'bridge_bereinigt', 'konflikt'
    ))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bridge_order_chunks (
    order_id           VARCHAR(36)  NOT NULL,
    attachment_id      VARCHAR(36)  NOT NULL,
    chunk_index        INT          NOT NULL,
    total_chunks       INT          NOT NULL,
    attachment_kind    VARCHAR(32)  NOT NULL,
    mime_type          VARCHAR(80)  NOT NULL,
    attachment_sha256  CHAR(64)     NOT NULL,
    chunk_sha256       CHAR(64)     NOT NULL,
    chunk_data         LONGBLOB     NOT NULL,
    uploaded_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (order_id, attachment_id, chunk_index),
    CONSTRAINT fk_bridge_chunks_order FOREIGN KEY (order_id) REFERENCES bridge_orders(order_id) ON DELETE CASCADE,
    CONSTRAINT chk_bridge_chunk_kind CHECK (attachment_kind IN ('photo', 'thermography', 'signature', 'payload'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bridge_order_audit_events (
    event_id           VARCHAR(36)  PRIMARY KEY,
    order_id           VARCHAR(36)  NOT NULL,
    device_id          VARCHAR(36)  NOT NULL,
    occurred_at        DATETIME(3)  NOT NULL,
    entity_type        VARCHAR(64)  NOT NULL,
    entity_id          VARCHAR(36)  NOT NULL,
    field_name         VARCHAR(120) NOT NULL,
    old_value          LONGTEXT,
    new_value          LONGTEXT,
    reason             VARCHAR(500),
    CONSTRAINT fk_bridge_audit_order  FOREIGN KEY (order_id) REFERENCES bridge_orders(order_id) ON DELETE CASCADE,
    CONSTRAINT fk_bridge_audit_device FOREIGN KEY (device_id) REFERENCES bridge_devices(device_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_bridge_orders_status ON bridge_orders(status);
CREATE INDEX idx_bridge_orders_device ON bridge_orders(assigned_device_id);
CREATE INDEX idx_bridge_chunks_order  ON bridge_order_chunks(order_id);
CREATE INDEX idx_bridge_audit_order   ON bridge_order_audit_events(order_id);

-- Mode 1 read-only view filtered by caller login
CREATE OR REPLACE SQL SECURITY DEFINER VIEW v_my_orders AS
SELECT o.order_id, o.status, o.order_snapshot_json, o.reserved_at, o.updated_at
FROM bridge_orders o
JOIN bridge_devices d
  ON d.db_login = SUBSTRING_INDEX(USER(), '@', 1)
 AND d.auth_mode = 'mode1'
 AND d.revoked_at IS NULL
 AND d.activated_at IS NOT NULL
WHERE o.assigned_device_id = d.device_id
   OR (o.assigned_device_id IS NULL AND o.status = 'bereitgestellt');

-- =============================================================================
-- Stored Procedures (SQL SECURITY DEFINER – strictly procedures, NO functions!)
-- =============================================================================

DELIMITER $$

DROP PROCEDURE IF EXISTS _require_active_device$$
CREATE PROCEDURE _require_active_device(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255)
)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_auth_mode         VARCHAR(16);
    DECLARE v_db_login          VARCHAR(120);
    DECLARE v_token_hash        CHAR(64);
    DECLARE v_activated_at      DATETIME(3);
    DECLARE v_revoked_at        DATETIME(3);
    DECLARE v_found             INT DEFAULT 0;

    IF p_device_id IS NULL OR p_device_token IS NULL OR CHAR_LENGTH(p_device_token) < 16 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUTH_FAILED: invalid credentials';
    END IF;

    SELECT COUNT(*), MAX(auth_mode), MAX(db_login), MAX(device_token_hash), MAX(activated_at), MAX(revoked_at)
      INTO v_found, v_auth_mode, v_db_login, v_token_hash, v_activated_at, v_revoked_at
    FROM bridge_devices
    WHERE device_id = p_device_id;

    IF v_found = 0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUTH_FAILED: unknown device';
    END IF;

    IF v_revoked_at IS NOT NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUTH_REVOKED: device is revoked';
    END IF;

    IF v_activated_at IS NULL OR v_token_hash IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUTH_NOT_ACTIVATED: device not activated';
    END IF;

    IF v_auth_mode = 'mode1' AND (v_db_login IS NULL OR v_db_login <> SUBSTRING_INDEX(USER(), '@', 1)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUTH_FAILED: login mismatch for mode1 device';
    END IF;

    IF v_token_hash <> LOWER(SHA2(p_device_token, 256)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AUTH_FAILED: token mismatch';
    END IF;

    UPDATE bridge_devices
    SET last_seen_at = CURRENT_TIMESTAMP(3)
    WHERE device_id = p_device_id;
END$$

DROP PROCEDURE IF EXISTS bridge_activate_device$$
CREATE PROCEDURE bridge_activate_device(
    IN p_device_id             VARCHAR(36),
    IN p_setup_token           VARCHAR(255),
    IN p_new_device_token_hash CHAR(64)
)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_auth_mode        VARCHAR(16);
    DECLARE v_db_login         VARCHAR(120);
    DECLARE v_setup_hash       CHAR(64);
    DECLARE v_setup_expires    DATETIME(3);
    DECLARE v_activated_at     DATETIME(3);
    DECLARE v_revoked_at       DATETIME(3);
    DECLARE v_found            INT DEFAULT 0;

    IF p_new_device_token_hash IS NULL OR p_new_device_token_hash NOT REGEXP '^[0-9a-f]{64}$' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ACTIVATION_FAILED: invalid device token hash';
    END IF;

    START TRANSACTION;
    SELECT COUNT(*), MAX(auth_mode), MAX(db_login), MAX(setup_token_hash), MAX(setup_expires_at), MAX(activated_at), MAX(revoked_at)
      INTO v_found, v_auth_mode, v_db_login, v_setup_hash, v_setup_expires, v_activated_at, v_revoked_at
    FROM bridge_devices
    WHERE device_id = p_device_id
    FOR UPDATE;

    IF v_found = 0 THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ACTIVATION_FAILED: unknown device';
    END IF;

    IF v_revoked_at IS NOT NULL THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ACTIVATION_FAILED: device revoked';
    END IF;

    IF v_activated_at IS NOT NULL OR v_setup_hash IS NULL THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ACTIVATION_FAILED: setup token already consumed';
    END IF;

    IF v_setup_expires IS NULL OR v_setup_expires < CURRENT_TIMESTAMP(3) THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ACTIVATION_FAILED: setup token expired';
    END IF;

    IF v_auth_mode = 'mode1' AND (v_db_login IS NULL OR v_db_login <> SUBSTRING_INDEX(USER(), '@', 1)) THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ACTIVATION_FAILED: login mismatch';
    END IF;

    IF v_setup_hash <> LOWER(SHA2(p_setup_token, 256)) THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ACTIVATION_FAILED: invalid setup token';
    END IF;

    UPDATE bridge_devices
    SET device_token_hash = p_new_device_token_hash,
        activated_at      = CURRENT_TIMESTAMP(3),
        last_seen_at      = CURRENT_TIMESTAMP(3),
        setup_token_hash  = NULL,
        setup_expires_at  = NULL
    WHERE device_id = p_device_id;
    COMMIT;

    SELECT 1 AS activated;
END$$

DROP PROCEDURE IF EXISTS bridge_get_active_rule_package$$
CREATE PROCEDURE bridge_get_active_rule_package(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255)
)
SQL SECURITY DEFINER
BEGIN
    CALL _require_active_device(p_device_id, p_device_token);
    SELECT paket_uuid, paket_id, rules_version, katalog_version,
           sha256, is_draft, canonical_json, published_at
    FROM bridge_rule_packages
    WHERE active = 1
    ORDER BY published_at DESC
    LIMIT 1;
END$$

DROP PROCEDURE IF EXISTS bridge_list_active_instruments$$
CREATE PROCEDURE bridge_list_active_instruments(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255)
)
SQL SECURITY DEFINER
BEGIN
    CALL _require_active_device(p_device_id, p_device_token);
    SELECT instrument_id, label, manufacturer, model, serial_number,
           calibration_valid_until, uncertainty_percent
    FROM bridge_instruments
    WHERE active = 1
    ORDER BY label;
END$$

DROP PROCEDURE IF EXISTS bridge_list_available_orders$$
CREATE PROCEDURE bridge_list_available_orders(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255)
)
SQL SECURITY DEFINER
BEGIN
    CALL _require_active_device(p_device_id, p_device_token);
    SELECT order_id, status, order_snapshot_json, reserved_at, updated_at
    FROM bridge_orders
    WHERE (status = 'bereitgestellt' AND (assigned_device_id IS NULL OR assigned_device_id = p_device_id))
       OR (status = 'reserviert' AND assigned_device_id = p_device_id)
    ORDER BY created_at ASC;
END$$

DROP PROCEDURE IF EXISTS bridge_reserve_order$$
CREATE PROCEDURE bridge_reserve_order(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255),
    IN p_order_id     VARCHAR(36)
)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_status   VARCHAR(32);
    DECLARE v_assigned VARCHAR(36);
    DECLARE v_found    INT DEFAULT 0;

    CALL _require_active_device(p_device_id, p_device_token);

    START TRANSACTION;
    SELECT COUNT(*), MAX(status), MAX(assigned_device_id)
      INTO v_found, v_status, v_assigned
    FROM bridge_orders
    WHERE order_id = p_order_id
    FOR UPDATE;

    IF v_found = 0 THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_NOT_FOUND';
    END IF;

    IF v_status = 'reserviert' AND v_assigned = p_device_id THEN
        COMMIT;
        SELECT order_id, status, order_snapshot_json
        FROM bridge_orders WHERE order_id = p_order_id;
    ELSEIF v_status <> 'bereitgestellt' OR (v_assigned IS NOT NULL AND v_assigned <> p_device_id) THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_NOT_AVAILABLE';
    ELSE
        UPDATE bridge_orders
        SET assigned_device_id = p_device_id,
            status             = 'reserviert',
            reserved_at        = CURRENT_TIMESTAMP(3),
            updated_at         = CURRENT_TIMESTAMP(3)
        WHERE order_id = p_order_id;
        COMMIT;

        SELECT order_id, status, order_snapshot_json
        FROM bridge_orders WHERE order_id = p_order_id;
    END IF;
END$$

DROP PROCEDURE IF EXISTS bridge_sync_intermediate$$
CREATE PROCEDURE bridge_sync_intermediate(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255),
    IN p_order_id     VARCHAR(36),
    IN p_payload_json LONGTEXT
)
SQL SECURITY DEFINER
BEGIN
    CALL _require_active_device(p_device_id, p_device_token);

    UPDATE bridge_orders
    SET payload_json         = p_payload_json,
        intermediate_sync_at = CURRENT_TIMESTAMP(3),
        updated_at           = CURRENT_TIMESTAMP(3)
    WHERE order_id = p_order_id
      AND assigned_device_id = p_device_id
      AND status = 'reserviert';

    IF ROW_COUNT() = 0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_NOT_RESERVED_BY_DEVICE';
    END IF;

    SELECT 1 AS synced;
END$$

DROP PROCEDURE IF EXISTS bridge_put_chunk$$
CREATE PROCEDURE bridge_put_chunk(
    IN p_device_id        VARCHAR(36),
    IN p_device_token     VARCHAR(255),
    IN p_order_id         VARCHAR(36),
    IN p_attachment_id    VARCHAR(36),
    IN p_chunk_index      INT,
    IN p_total_chunks     INT,
    IN p_attachment_kind  VARCHAR(32),
    IN p_mime_type        VARCHAR(80),
    IN p_attachment_sha256 CHAR(64),
    IN p_chunk_sha256     CHAR(64),
    IN p_chunk_data       LONGBLOB
)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_status   VARCHAR(32);
    DECLARE v_assigned VARCHAR(36);
    DECLARE v_override VARCHAR(500);
    DECLARE v_found    INT DEFAULT 0;

    CALL _require_active_device(p_device_id, p_device_token);

    SELECT COUNT(*), MAX(status), MAX(assigned_device_id), MAX(reservation_override_reason)
      INTO v_found, v_status, v_assigned, v_override
    FROM bridge_orders
    WHERE order_id = p_order_id;

    IF v_found = 0 OR ((v_assigned IS NULL OR v_assigned <> p_device_id) AND v_override IS NULL) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_ACCESS_DENIED';
    END IF;

    IF v_status NOT IN ('reserviert', 'konflikt') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_NOT_WRITABLE';
    END IF;

    IF LOWER(SHA2(p_chunk_data, 256)) <> LOWER(p_chunk_sha256) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'CHUNK_CHECKSUM_MISMATCH';
    END IF;

    INSERT IGNORE INTO bridge_order_chunks (
        order_id, attachment_id, chunk_index, total_chunks,
        attachment_kind, mime_type, attachment_sha256, chunk_sha256, chunk_data
    ) VALUES (
        p_order_id, p_attachment_id, p_chunk_index, p_total_chunks,
        p_attachment_kind, p_mime_type, p_attachment_sha256, p_chunk_sha256, p_chunk_data
    );

    SELECT 1 AS stored;
END$$

DROP PROCEDURE IF EXISTS bridge_list_uploaded_chunks$$
CREATE PROCEDURE bridge_list_uploaded_chunks(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255),
    IN p_order_id     VARCHAR(36)
)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_ok INT DEFAULT 0;
    CALL _require_active_device(p_device_id, p_device_token);

    SELECT COUNT(*) INTO v_ok
    FROM bridge_orders
    WHERE order_id = p_order_id
      AND assigned_device_id = p_device_id;

    IF v_ok = 0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_ACCESS_DENIED';
    END IF;

    SELECT attachment_id, chunk_index, chunk_sha256
    FROM bridge_order_chunks
    WHERE order_id = p_order_id
    ORDER BY attachment_id, chunk_index;
END$$

DROP PROCEDURE IF EXISTS bridge_put_audit_event$$
CREATE PROCEDURE bridge_put_audit_event(
    IN p_device_id    VARCHAR(36),
    IN p_device_token VARCHAR(255),
    IN p_event_id     VARCHAR(36),
    IN p_order_id     VARCHAR(36),
    IN p_occurred_at  DATETIME(3),
    IN p_entity_type  VARCHAR(64),
    IN p_entity_id    VARCHAR(36),
    IN p_field_name   VARCHAR(120),
    IN p_old_value    LONGTEXT,
    IN p_new_value    LONGTEXT,
    IN p_reason       VARCHAR(500)
)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_assigned VARCHAR(36);
    DECLARE v_override VARCHAR(500);
    DECLARE v_found    INT DEFAULT 0;

    CALL _require_active_device(p_device_id, p_device_token);

    SELECT COUNT(*), MAX(assigned_device_id), MAX(reservation_override_reason)
      INTO v_found, v_assigned, v_override
    FROM bridge_orders
    WHERE order_id = p_order_id;

    IF v_found = 0 OR ((v_assigned IS NULL OR v_assigned <> p_device_id) AND v_override IS NULL) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_ACCESS_DENIED';
    END IF;

    INSERT IGNORE INTO bridge_order_audit_events (
        event_id, order_id, device_id, occurred_at,
        entity_type, entity_id, field_name, old_value, new_value, reason
    ) VALUES (
        p_event_id, p_order_id, p_device_id, p_occurred_at,
        p_entity_type, p_entity_id, p_field_name, p_old_value, p_new_value, p_reason
    );

    SELECT 1 AS stored;
END$$

DROP PROCEDURE IF EXISTS bridge_finalize_upload$$
CREATE PROCEDURE bridge_finalize_upload(
    IN p_device_id       VARCHAR(36),
    IN p_device_token    VARCHAR(255),
    IN p_order_id        VARCHAR(36),
    IN p_payload_json    LONGTEXT,
    IN p_manifest_json   LONGTEXT,
    IN p_manifest_sha256 CHAR(64)
)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_status        VARCHAR(32);
    DECLARE v_assigned      VARCHAR(36);
    DECLARE v_override      VARCHAR(500);
    DECLARE v_existing_sha  CHAR(64);
    DECLARE v_new_status    VARCHAR(32);
    DECLARE v_found         INT DEFAULT 0;

    CALL _require_active_device(p_device_id, p_device_token);

    IF LOWER(SHA2(p_manifest_json, 256)) <> LOWER(p_manifest_sha256) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'MANIFEST_CHECKSUM_MISMATCH';
    END IF;

    START TRANSACTION;
    SELECT COUNT(*), MAX(status), MAX(assigned_device_id), MAX(reservation_override_reason), MAX(manifest_sha256)
      INTO v_found, v_status, v_assigned, v_override, v_existing_sha
    FROM bridge_orders
    WHERE order_id = p_order_id
    FOR UPDATE;

    IF v_found = 0 THEN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_NOT_FOUND';
    END IF;

    IF v_status = 'hochgeladen' AND v_assigned = p_device_id AND v_existing_sha = p_manifest_sha256 THEN
        COMMIT;
        SELECT 'hochgeladen' AS new_status;
    ELSE
        IF v_assigned IS NULL OR v_assigned <> p_device_id THEN
            IF v_override IS NOT NULL THEN
                SET v_new_status = 'konflikt';
            ELSE
                ROLLBACK;
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_ACCESS_DENIED';
            END IF;
        ELSEIF v_status <> 'reserviert' THEN
            ROLLBACK;
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ORDER_INVALID_STATE';
        ELSE
            SET v_new_status = 'hochgeladen';
        END IF;

        UPDATE bridge_orders
        SET payload_json    = p_payload_json,
            manifest_json   = p_manifest_json,
            manifest_sha256 = p_manifest_sha256,
            status          = v_new_status,
            uploaded_at     = CURRENT_TIMESTAMP(3),
            updated_at      = CURRENT_TIMESTAMP(3)
        WHERE order_id = p_order_id;
        COMMIT;

        SELECT v_new_status AS new_status;
    END IF;
END$$

-- Admin-only Remote Purge Routine (NEVER granted to pruef_bridge_tablet!)
DROP PROCEDURE IF EXISTS bridge_purge_order$$
CREATE PROCEDURE bridge_purge_order(
    IN p_order_id VARCHAR(36)
)
SQL SECURITY DEFINER
BEGIN
    START TRANSACTION;
    DELETE FROM bridge_order_chunks WHERE order_id = p_order_id;
    DELETE FROM bridge_order_audit_events WHERE order_id = p_order_id;

    UPDATE bridge_orders
    SET order_snapshot_json = NULL,
        payload_json        = NULL,
        manifest_json       = NULL,
        manifest_sha256     = NULL,
        status              = 'bridge_bereinigt',
        purged_at           = CURRENT_TIMESTAMP(3),
        updated_at          = CURRENT_TIMESTAMP(3)
    WHERE order_id = p_order_id;
    COMMIT;

    SELECT ROW_COUNT() AS purged;
END$$

DELIMITER ;

-- =============================================================================
-- Privilege Hardening (Execute by admin during setup)
-- =============================================================================
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_activate_device         TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_get_active_rule_package TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_list_active_instruments TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_list_available_orders   TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_reserve_order           TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_sync_intermediate       TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_put_chunk               TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_list_uploaded_chunks    TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_put_audit_event         TO 'pruef_bridge_tablet'@'%';
-- GRANT EXECUTE ON PROCEDURE pruef_bridge.bridge_finalize_upload         TO 'pruef_bridge_tablet'@'%';
-- -- NOTE: NO SELECT/INSERT/UPDATE/DELETE on base tables, and NO EXECUTE on bridge_purge_order or _require_active_device!
