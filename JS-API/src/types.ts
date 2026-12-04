import type { components } from "./generated/schema";

type Schemas = components["schemas"];

export type ErrorResponse = Schemas["ErrorResponse"];
export type BasicPlayer = Schemas["BasicPlayer"];
export type FullPlayer = Schemas["FullPlayer"];
export type BedrockPlayer = Schemas["BedrockPlayer"];
export type BedrockSkin = Schemas["BedrockSkin"];
export type Skin = Schemas["Skin"];
export type Cape = Schemas["VanillaCape"];
export type CapeOwnerEntry = Schemas["CapeOwnerEntry"];
export type CapeOwnerPage = Schemas["PageCapeOwnerEntry"];
export type SkinOwnerEntry = Schemas["SkinOwnerEntry"];
export type SkinOwnerPage = Schemas["PageSkinOwnerEntry"];
export type UsernameHistory = Schemas["UsernameHistory"];
export type RecentUsernameChange = Schemas["RecentUsernameChange"];
export type IpLookup = Schemas["IpLookup"];
export type GeoLocation = Schemas["GeoLocation"];
export type AsnLookup = Schemas["AsnLookup"];
export type Statistics = Schemas["StatisticsResponse"];
export type MojangStatusResponse = Schemas["MojangStatusResponse"];
export type ServiceStatus = Schemas["ServiceStatus"];
export type StatusDay = Schemas["StatusDay"];
export type ServiceHistoryResponse = Schemas["ServiceHistoryResponse"];
export type StatusPoint = Schemas["StatusPoint"];
export type ServiceStatusState = NonNullable<ServiceStatus["status"]>;
export type ServerRegistryEntry = Schemas["ServerRegistryEntry"];
export type ARecord = Schemas["ARecord"];
export type SrvRecord = Schemas["SRVRecord"];
export type DnsRecord = ARecord | SrvRecord;
export type SkinPage = Schemas["PageSkin"];
export type PlayerListEntry = Schemas["PlayerListEntry"];
export type PlayerListPage = Schemas["PagePlayerListEntry"];

type ServerWithRecords<T> = Omit<Schemas["CachedMinecraftServer"] & T, "records"> & { records: DnsRecord[] };

export type JavaServer = ServerWithRecords<Schemas["JavaMinecraftServer"]>;
export type BedrockServer = ServerWithRecords<Schemas["BedrockMinecraftServer"]>;

export type Platform = Schemas["ServerRegistryEntry"]["platform"];
export type PlayerType = "BASIC" | "FULL";
export type PlayerListSort = "MONTHLY_VIEWS" | "NAME_CHANGES" | "SUBMITTED_UUIDS";
export type SkinSort = "TRENDING_24H" | "TRENDING_7D" | "LATEST" | "TOP";
export type SkinPart = "FACE" | "BODY" | "BACK" | "HEAD_ISO" | "BUST_ISO" | "FULLBODY_ISO_FRONT" | "FULLBODY_ISO_BACK";
export type CapePart = "FRONT" | "ISO";
export type OwnerSort = "newest" | "oldest" | "username";
export type CapeOwnerSort = OwnerSort;
export type SkinOwnerSort = OwnerSort;

export type ImageOptions = {
  size?: number;
};

export type SkinImageOptions = ImageOptions & {
  overlays?: boolean;
  /**
   * Texture id of a cape to render alongside the skin (full-body isometric parts only).
   */
  capeId?: string;
};

export type BedrockSkinImageOptions = Omit<SkinImageOptions, "capeId">;

/**
 * Either the data or the error, never both. Narrow with `if (result.error)`.
 */
export type Result<T> = { data: T; error?: undefined } | { data?: undefined; error: ErrorResponse };
