import { isIpOrDomain } from "./utils";

/** Checked in order; Cloudflare's header is set by the edge so it wins over the spoofable chain. */
const IP_HEADERS = ["cf-connecting-ip", "x-forwarded-for"];

/** Loopback addresses say nothing useful about the visitor. */
function isLoopback(ip: string): boolean {
  const address = ip.toLowerCase();
  return address === "::1" || address.startsWith("127.") || address.startsWith("::ffff:127.");
}

/** Returns the visitor's IP from the proxy headers, or undefined when absent or loopback. */
export function getRealIp(headers: Headers): string | undefined {
  for (const name of IP_HEADERS) {
    // x-forwarded-for lists the leftmost (client) address first.
    const ip = headers.get(name)?.split(",")[0]?.trim();
    if (ip) {
      return isLoopback(ip) ? undefined : ip;
    }
  }
  return undefined;
}

const IPV4_PATTERN = /^(\d{1,3}\.){3}\d{1,3}$/;

/**
 * Checks whether the query is a bare IPv4 or IPv6 address. Unlike `isIpOrDomain`, a hostname
 * with a port is rejected so the IP lookup never sends a server address to the IP endpoint.
 */
export function isIpAddress(value: string): boolean {
  const trimmed = value.trim();
  if (IPV4_PATTERN.test(trimmed)) {
    return isIpOrDomain(trimmed);
  }
  // At least two colons separate IPv6 from host:port input.
  return trimmed.split(":").length >= 3 && isIpOrDomain(trimmed);
}

/** Checks whether the query is a bare IPv6 address. */
export function isIpv6Address(value: string): boolean {
  return isIpAddress(value) && !IPV4_PATTERN.test(value.trim());
}

const FLAG_SMALL_WIDTH_SEGMENT = "/w20/";
const FLAG_LARGE_WIDTH_SEGMENT = "/w160/";

/** Swaps the API's 20px flag image for the 160px rendition of the same flag. */
export function largeFlagUrl(flagUrl: string): string {
  return flagUrl.replace(FLAG_SMALL_WIDTH_SEGMENT, FLAG_LARGE_WIDTH_SEGMENT);
}
