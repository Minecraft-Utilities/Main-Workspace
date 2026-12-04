import { mcUtilsApi } from "@/common/mc-utils";
import { getSiteUrl } from "@/common/seo";
import type { SkinSort } from "mcutils-js-api";
import type { MetadataRoute } from "next";

export const revalidate = 3600;

const BASE_URL = getSiteUrl();
const SKIN_PAGES_PER_SORT = 4;

const STATIC_ENTRIES: MetadataRoute.Sitemap = [
  { url: `${BASE_URL}/`, changeFrequency: "daily", priority: 1 },
  { url: `${BASE_URL}/skins`, changeFrequency: "daily", priority: 0.9 },
  { url: `${BASE_URL}/capes`, changeFrequency: "weekly", priority: 0.8 },
  { url: `${BASE_URL}/names`, changeFrequency: "hourly", priority: 0.7 },
  { url: `${BASE_URL}/players`, changeFrequency: "daily", priority: 0.6 },
  { url: `${BASE_URL}/ip`, changeFrequency: "monthly", priority: 0.5 },
  { url: `${BASE_URL}/status`, changeFrequency: "hourly", priority: 0.6 },
];

async function collectCapes(): Promise<MetadataRoute.Sitemap> {
  const { data: capes, error } = await mcUtilsApi.cape().list();
  if (error) {
    console.error("Failed to collect capes for the sitemap", error);
    return [];
  }

  return capes.map(cape => ({
    url: `${BASE_URL}/cape/${cape.id}`,
    lastModified: new Date(cape.firstSeen),
    changeFrequency: "monthly" as const,
    priority: 0.6,
  }));
}

async function collectSkins(sort: SkinSort): Promise<MetadataRoute.Sitemap> {
  const entries: MetadataRoute.Sitemap = [];

  for (let page = 1; page <= SKIN_PAGES_PER_SORT; page++) {
    const { data, error } = await mcUtilsApi.skin().list(page, sort);
    if (error) {
      console.error("Failed to collect skins for the sitemap", error);
      break;
    }

    entries.push(
      ...data.items.map(skin => ({
        url: `${BASE_URL}/skin/${skin.id}`,
        lastModified: new Date(skin.firstSeen),
        changeFrequency: "weekly" as const,
        priority: 0.5,
      }))
    );

    if (page >= data.totalPages) {
      break;
    }
  }

  return entries;
}

async function collectPlayers(): Promise<MetadataRoute.Sitemap> {
  const { data, error } = await mcUtilsApi.player().nameChanges();
  if (error) {
    console.error("Failed to collect players for the sitemap", error);
    return [];
  }

  const seen = new Set<string>();
  const entries: MetadataRoute.Sitemap = [];

  for (const change of data) {
    if (seen.has(change.playerId)) {
      continue;
    }
    seen.add(change.playerId);
    entries.push({
      url: `${BASE_URL}/player/${change.playerId}`,
      lastModified: new Date(change.timestamp),
      changeFrequency: "daily",
      priority: 0.6,
    });
  }

  return entries;
}

export default async function sitemap(): Promise<MetadataRoute.Sitemap> {
  const [capes, trendingSkins, latestSkins, players] = await Promise.all([
    collectCapes(),
    collectSkins("TRENDING_7D"),
    collectSkins("LATEST"),
    collectPlayers(),
  ]);

  const seen = new Set<string>();
  return [...STATIC_ENTRIES, ...capes, ...trendingSkins, ...latestSkins, ...players].filter(entry => {
    if (seen.has(entry.url)) {
      return false;
    }
    seen.add(entry.url);
    return true;
  });
}
