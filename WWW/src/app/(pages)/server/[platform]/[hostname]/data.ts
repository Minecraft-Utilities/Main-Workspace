import { createEntityLoader } from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";
import type { ServerEntry } from "@/common/server";

export const SERVER_BACKGROUND_FALLBACK = "/media/backgrounds/server.webp";

const getJavaServer = createEntityLoader(hostname => mcUtilsApi.server().fetchJava(hostname));
const getBedrockServer = createEntityLoader(hostname => mcUtilsApi.server().fetchBedrock(hostname));

/**
 * Loads the server of a `/server/[platform]/[hostname]` route. Any platform segment other than
 * `bedrock` is the Java edition, so `edition` is the one edition decision for the whole page.
 */
export async function getServer(platform: string, routeHostname: string) {
  if (platform.toLowerCase() === "bedrock") {
    const { entity: server, error, query: hostname } = await getBedrockServer(routeHostname);
    const entry: ServerEntry | undefined = server && { edition: "BEDROCK", server };
    return { edition: "BEDROCK" as const, entry, error, hostname };
  }

  const { entity: server, error, query: hostname } = await getJavaServer(routeHostname);
  const entry: ServerEntry | undefined = server && { edition: "JAVA", server };
  return { edition: "JAVA" as const, entry, error, hostname };
}
