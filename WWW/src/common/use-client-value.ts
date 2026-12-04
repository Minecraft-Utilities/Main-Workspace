import { useSyncExternalStore } from "react";

const subscribeToNothing = () => () => {};

/**
 * Reads a value that only exists in the browser without a hydration mismatch: the server render and
 * hydration use `serverValue`, then React swaps in `getClientValue()`.
 *
 * `getClientValue` must return a referentially stable result between calls.
 */
export function useClientValue<T>(getClientValue: () => T, serverValue: T): T {
  return useSyncExternalStore(subscribeToNothing, getClientValue, () => serverValue);
}
