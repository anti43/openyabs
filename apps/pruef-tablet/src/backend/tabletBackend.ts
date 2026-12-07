import { invoke } from '@tauri-apps/api/core';

/**
 * What the app needs from the Rust core (src-tauri/src/service.rs). In the Tauri app this is
 * the IPC bridge; tests use an in-memory fake. No secret (database password, device token,
 * vault key) ever crosses this boundary.
 */
export interface TabletStatus {
  configured: boolean;
  unlocked: boolean;
  unuploadedOrderCount: number;
  deviceId: string | null;
  bridgeHost: string | null;
}

export interface BridgeOrderEntry {
  orderId: string;
  status: string;
  protokollTyp: string | null;
  titel: string | null;
  objektBezeichnung: string | null;
}

export interface LocalOrderEntry {
  order_id: string;
  status: string;
  has_local_changes: boolean;
  uploaded_at: string | null;
  updated_at: string;
}

export interface BridgeInstrumentDto {
  instrument_id: string;
  label: string;
  manufacturer: string | null;
  model: string | null;
  serial_number: string | null;
  calibration_valid_until: string | null;
  uncertainty_percent: number | null;
}

export interface ReferenceData {
  rulePackageJson: string | null;
  rulePackageIsDraft: boolean;
  instruments: BridgeInstrumentDto[];
}

export interface UploadSummary {
  orderId: string;
  totalChunks: number;
  resumedSkippedChunks: number;
  syncedAuditEvents: number;
  outcome: 'hochgeladen' | 'konflikt';
}

export interface BiometricStatus {
  /** the device offers fingerprint / face unlock (Android only) */
  available: boolean;
  /** a wrapped vault key exists */
  enabled: boolean;
  /** possible right now (master password entered within the last 8 h of this app session) */
  allowedNow: boolean;
}

/** Photo, thermal image or signature stored encrypted in the Rust vault. */
export interface AttachmentInfo {
  attachmentId: string;
  orderId: string;
  kind: 'photo' | 'thermography' | 'signature';
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  sha256: string;
  createdAt: string;
}

export interface TabletBackend {
  status(): Promise<TabletStatus>;
  setup(qrRaw: string, masterPassword: string): Promise<TabletStatus>;
  unlock(masterPassword: string): Promise<TabletStatus>;
  lock(): Promise<void>;
  listBridgeOrders(): Promise<BridgeOrderEntry[]>;
  reserveOrder(orderId: string): Promise<string>;
  downloadReferenceData(): Promise<ReferenceData>;
  loadRulePackage(paketUuid: string): Promise<string | null>;
  listLocalOrders(): Promise<LocalOrderEntry[]>;
  loadOrder(orderId: string): Promise<string | null>;
  saveOrder(orderId: string, orderJson: string): Promise<void>;
  syncOrder(orderId: string): Promise<number>;
  uploadOrder(orderId: string): Promise<UploadSummary>;
  biometricStatus(): Promise<BiometricStatus>;
  enableBiometric(): Promise<Omit<BiometricStatus, 'available'>>;
  disableBiometric(): Promise<Omit<BiometricStatus, 'available'>>;
  unlockBiometric(): Promise<TabletStatus>;
  /** camera (Android) */
  capturePhoto(orderId: string): Promise<AttachmentInfo>;
  /** gallery / thermal camera import (Android) */
  importImage(orderId: string, thermography: boolean): Promise<AttachmentInfo>;
  /** image file chosen in the app (desktop) or signature image */
  addAttachment(orderId: string, kind: AttachmentInfo['kind'], fileName: string, mimeType: string, dataB64: string): Promise<AttachmentInfo>;
  attachmentDataUrl(orderId: string, attachmentId: string): Promise<string>;
}

/** True in the Android app (native camera and fingerprint available). */
export function isAndroid(): boolean {
  return typeof navigator !== 'undefined' && /Android/i.test(navigator.userAgent);
}

/** True inside the Tauri app (outside, e.g. in the browser, the demo data is shown). */
export function isTauri(): boolean {
  return typeof window !== 'undefined' && '__TAURI_INTERNALS__' in window;
}

export const tauriBackend: TabletBackend = {
  status: () => invoke('tablet_status'),
  setup: (qrRaw, masterPassword) => invoke('setup_tablet', { qrRaw, masterPassword }),
  unlock: (masterPassword) => invoke('unlock_tablet', { masterPassword }),
  lock: () => invoke('lock_tablet'),
  listBridgeOrders: () => invoke('list_bridge_orders'),
  reserveOrder: (orderId) => invoke('reserve_bridge_order', { orderId }),
  downloadReferenceData: () => invoke('download_reference_data'),
  loadRulePackage: (paketUuid) => invoke('load_rule_package', { paketUuid }),
  listLocalOrders: () => invoke('list_local_orders'),
  loadOrder: (orderId) => invoke('load_order', { orderId }),
  saveOrder: (orderId, orderJson) => invoke('save_order', { orderId, orderJson }),
  syncOrder: (orderId) => invoke('sync_order', { orderId }),
  uploadOrder: (orderId) => invoke('upload_order', { orderId }),
  biometricStatus: () => invoke('biometric_status'),
  enableBiometric: () => invoke('enable_biometric'),
  disableBiometric: () => invoke('disable_biometric'),
  unlockBiometric: () => invoke('unlock_biometric'),
  capturePhoto: (orderId) => invoke('capture_photo', { orderId }),
  importImage: (orderId, thermography) => invoke('import_image', { orderId, thermography }),
  addAttachment: (orderId, kind, fileName, mimeType, dataB64) =>
    invoke('add_attachment', { orderId, kind, fileName, mimeType, dataB64 }),
  attachmentDataUrl: (orderId, attachmentId) => invoke('attachment_data_url', { orderId, attachmentId }),
};

/** Errors from the Rust core arrive as their German message. */
export function errorText(e: unknown): string {
  return typeof e === 'string' ? e : e instanceof Error ? e.message : String(e);
}
