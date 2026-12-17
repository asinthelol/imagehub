import { useMemo, useSyncExternalStore } from "react";

// There are no accounts, so deletion keys are stored in the browser.
// Clearing site data removes the keys.
const STORAGE_KEY = "imagehub-delete-keys";

type DeleteKeys = Record<string, string>; // image id -> key

function stored(): string {
  try {
    return localStorage.getItem(STORAGE_KEY) ?? "{}";
  } catch {
    return "{}"; // localStorage is unavailable
  }
}

function parse(json: string): DeleteKeys {
  try {
    return JSON.parse(json) ?? {};
  } catch {
    return {};
  }
}

function change(update: (keys: DeleteKeys) => void) {
  const keys = parse(stored());
  update(keys);
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(keys));
  } catch {
    // The key won't be available after a page reload.
  }
}

export const getDeleteKey = (id: number): string | undefined => parse(stored())[id];
export const saveDeleteKey = (id: number, key: string) => change((keys) => (keys[id] = key));
export const forgetDeleteKey = (id: number) => change((keys) => delete keys[id]);

// Notify other tabs when deletion keys change.
function subscribe(onChange: () => void) {
  window.addEventListener("storage", onChange);
  return () => window.removeEventListener("storage", onChange);
}

export function useDeleteKeys(): DeleteKeys {
  const json = useSyncExternalStore(subscribe, stored, () => "{}");
  return useMemo(() => parse(json), [json]);
}
