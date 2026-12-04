import type { BedrockServer, DnsRecord, JavaServer, SrvRecord } from "mcutils-js-api";

/** A pinged server tagged with its edition, so callers narrow on `edition` instead of casting. */
export type ServerEntry =
  { edition: "JAVA"; server: JavaServer } | { edition: "BEDROCK"; server: BedrockServer };

/** The registry display name when the server is listed, otherwise its hostname. */
export function serverDisplayName({ server }: ServerEntry): string {
  return server.registryEntry?.displayName ?? server.hostname;
}

export function isSrvRecord(record: DnsRecord): record is SrvRecord {
  return record.type === "SRV";
}
