import { createContext, useContext } from 'react';
import type { AttachmentKind, AttachmentMeta } from '../model/types';

/** Where a photo belongs: plant node, defect and/or checklist item. */
export interface MediaLink {
  nodeId?: string;
  defectId?: string;
  checklistePunktId?: string;
  titel: string;
  thermografieLastzustand?: string;
}

/**
 * Photo capture of the real app: images go to the Rust core and are stored encrypted in the
 * vault (and uploaded with the order). Without a provider (demo / browser) the components
 * keep their in-memory behaviour.
 */
export interface MediaCapture {
  /** native camera and gallery (Android); otherwise only file selection */
  native: boolean;
  capturePhoto(link: MediaLink): Promise<AttachmentMeta>;
  importImage(thermography: boolean, link: MediaLink): Promise<AttachmentMeta>;
  importFile(file: File, kind: Extract<AttachmentKind, 'photo' | 'thermography'>, link: MediaLink): Promise<AttachmentMeta>;
}

export const MediaContext = createContext<MediaCapture | null>(null);

export function useMedia(): MediaCapture | null {
  return useContext(MediaContext);
}
