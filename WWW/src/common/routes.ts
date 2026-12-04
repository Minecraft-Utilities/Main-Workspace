import type { Platform } from "mcutils-js-api";

export function playerPath(usernameOrId: string): string {
  return `/player/${encodeURIComponent(usernameOrId)}`;
}

export function serverPath(platform: Platform, address: string): string {
  return `/server/${platform.toLowerCase()}/${encodeURIComponent(address)}`;
}

export function skinPath(skinId: number | string): string {
  return `/skin/${skinId}`;
}

export function ipPath(address: string): string {
  return `/ip/${encodeURIComponent(address)}`;
}

export function capePath(capeId: number | string): string {
  return `/cape/${capeId}`;
}

export function bedrockPath(usernameOrId: string): string {
  return `/bedrock/${encodeURIComponent(usernameOrId)}`;
}
