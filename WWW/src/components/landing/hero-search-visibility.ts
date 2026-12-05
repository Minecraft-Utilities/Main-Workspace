import { useSyncExternalStore } from "react";

// Module-level store so the hero search (which writes it) and the navbar (which reads it)
// can share the flag without prop drilling through the page layout.
let heroSearchPastNavbar = false;
const listeners = new Set<() => void>();

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

function getSnapshot() {
  return heroSearchPastNavbar;
}

function getServerSnapshot() {
  return false;
}

export function setHeroSearchPastNavbar(pastNavbar: boolean) {
  if (heroSearchPastNavbar === pastNavbar) {
    return;
  }
  heroSearchPastNavbar = pastNavbar;
  for (const listener of listeners) {
    listener();
  }
}

/** True once the landing hero search has scrolled under the navbar; always false on the server. */
export function useHeroSearchPastNavbar() {
  return useSyncExternalStore(subscribe, getSnapshot, getServerSnapshot);
}
