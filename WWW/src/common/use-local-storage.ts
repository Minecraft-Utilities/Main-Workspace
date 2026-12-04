import { useCallback, useMemo, useSyncExternalStore } from "react";

const listeners = new Set<() => void>();

function subscribe(listener: () => void) {
  listeners.add(listener);
  window.addEventListener("storage", listener);
  return () => {
    listeners.delete(listener);
    window.removeEventListener("storage", listener);
  };
}

function readRaw(key: string) {
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

function parse<T>(raw: string | null, initialValue: T): T {
  if (raw === null) {
    return initialValue;
  }
  try {
    return JSON.parse(raw) as T;
  } catch {
    return initialValue;
  }
}

/**
 * JSON-backed localStorage state that is safe to render on the server: the server render and
 * hydration see `initialValue`, then the stored value replaces it. Writes notify every component
 * using the same key, and other tabs through the `storage` event.
 */
export function useLocalStorage<T>(
  key: string,
  initialValue: T
): [T, (value: T | ((previous: T) => T)) => void] {
  const raw = useSyncExternalStore(
    subscribe,
    () => readRaw(key),
    () => null
  );

  const value = useMemo(() => parse(raw, initialValue), [raw, initialValue]);

  const setValue = useCallback(
    (update: T | ((previous: T) => T)) => {
      const previous = parse(readRaw(key), initialValue);
      const next = typeof update === "function" ? (update as (previous: T) => T)(previous) : update;
      try {
        window.localStorage.setItem(key, JSON.stringify(next));
      } catch {
        // Storage can be full or blocked; history is best-effort.
      }
      listeners.forEach(listener => listener());
    },
    [key, initialValue]
  );

  return [value, setValue];
}
