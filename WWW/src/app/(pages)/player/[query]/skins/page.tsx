import { isMissingEntity } from "@/common/mc-utils";
import { playerPath } from "@/common/routes";
import { buildMetadata } from "@/common/seo";
import { formatDate } from "@/common/time-utils";
import { MediaCard } from "@/components/media-card";
import { PageHeader, PageShell } from "@/components/page-shell";
import { MediaGrid } from "@/components/ui/media-grid";
import { SortTabs } from "@/components/ui/sort-tabs";
import { StateBlock } from "@/components/ui/state-block";
import { imageUrl } from "mcutils-js-api";
import type { Metadata } from "next";
import { permanentRedirect } from "next/navigation";
import { getPlayer } from "../data";

export const revalidate = 300;

const ORDERS = [
  { value: "latest", label: "Latest" },
  { value: "oldest", label: "Oldest" },
] as const;

/** Anything other than `oldest` is the default order, and a canonical URL spells the default as no param. */
function resolveOrder(rawOrder: string | string[] | undefined) {
  const order = rawOrder === "oldest" ? "oldest" : "latest";
  const isCanonical = rawOrder === undefined || rawOrder === "oldest";
  return { order, isCanonical };
}

export async function generateMetadata(props: PageProps<"/player/[query]/skins">): Promise<Metadata> {
  const { query: routeQuery } = await props.params;
  const { order } = resolveOrder((await props.searchParams).order);
  const isOldest = order === "oldest";
  const { entity: player, query } = await getPlayer(routeQuery);

  if (!player) {
    return buildMetadata({
      title: "Player Not Found",
      description: "No Minecraft player matches this username or UUID.",
      path: `${playerPath(query)}/skins`,
      noindex: true,
    });
  }

  return buildMetadata({
    title: `${player.username}: Skin History${isOldest ? " (Oldest First)" : ""}`,
    description: `Every Minecraft skin ${player.username} has worn, ${isOldest ? "oldest first" : "newest first"}.`,
    path: `${playerPath(player.uniqueId)}/skins${isOldest ? "?order=oldest" : ""}`,
  });
}

export default async function PlayerSkinsPage({ params, searchParams }: PageProps<"/player/[query]/skins">) {
  const { query: routeQuery } = await params;
  const { order, isCanonical } = resolveOrder((await searchParams).order);
  const { entity: player, error } = await getPlayer(routeQuery);

  if (!player) {
    const unknown = isMissingEntity(error);

    return (
      <PageShell>
        <StateBlock
          variant={unknown ? "not-found" : "error"}
          title={unknown ? "Player not found" : "Player unavailable"}
          description={
            unknown ? "Check the spelling, or paste the player's UUID instead." : "Try again in a moment."
          }
        />
      </PageShell>
    );
  }

  const basePath = `${playerPath(player.uniqueId)}/skins`;

  if (!isCanonical) {
    permanentRedirect(basePath);
  }

  const direction = order === "latest" ? -1 : 1;
  const skins = [...(player.skinHistory ?? [])].sort(
    (a, b) => direction * (new Date(a.firstSeen).getTime() - new Date(b.firstSeen).getTime())
  );

  return (
    <PageShell
      breadcrumbs={[
        { label: "Home", href: "/" },
        { label: "Players", href: "/players" },
        { label: player.username, href: playerPath(player.uniqueId) },
        { label: "Skins" },
      ]}
    >
      <PageHeader>{player.username}&apos;s Skins</PageHeader>

      {skins.length === 0 ? (
        <StateBlock title="No skin history" description="No skins have been recorded for this player yet." />
      ) : (
        <div className="flex w-full flex-col gap-6">
          <SortTabs
            items={ORDERS.map(item => ({
              ...item,
              href: item.value === "latest" ? basePath : `${basePath}?order=${item.value}`,
            }))}
            value={order}
            label="Order skins"
          />

          <MediaGrid>
            {skins.map(skin => (
              <MediaCard
                key={skin.textureId}
                href={`/skin/${skin.id}`}
                imageUrl={imageUrl(skin.parts.FULLBODY_ISO_FRONT, { size: 768 })}
                alt={`${player.username}'s skin from ${formatDate(new Date(skin.firstSeen), "Do MMMM, YYYY")}`}
                caption={formatDate(new Date(skin.firstSeen), "Do MMMM, YYYY")}
                count={skin.uniqueOwners}
              />
            ))}
          </MediaGrid>
        </div>
      )}
    </PageShell>
  );
}
