import { isNotFoundError, mcUtilsCachedApi } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { formatDate } from "@/common/time-utils";
import { EmptyState } from "@/components/empty-state";
import { MediaCard } from "@/components/media-card";
import { PageHeader, PageShell } from "@/components/page-shell";
import { MediaGrid } from "@/components/ui/media-grid";
import { SortTabs } from "@/components/ui/sort-tabs";
import { StateBlock } from "@/components/ui/state-block";
import { imageUrl } from "mcutils-js-api";
import type { Metadata } from "next";
import { permanentRedirect } from "next/navigation";
import { cache } from "react";

export const revalidate = 300;

const ORDERS = [
  { value: "latest", label: "Latest" },
  { value: "oldest", label: "Oldest" },
] as const;

const getPlayer = cache(async (query: string) => {
  const { data: player, error } = await mcUtilsCachedApi.player().fetch(query, "FULL");
  return { player, error };
});

export async function generateMetadata(props: PageProps<"/player/[query]/skins">): Promise<Metadata> {
  const { query } = await props.params;
  const { order: rawOrder } = await props.searchParams;
  const isOldest = rawOrder === "oldest";
  const { player } = await getPlayer(query);

  if (!player) {
    return buildMetadata({
      title: "Player Not Found",
      description: "No Minecraft player matches this username or UUID.",
      path: `/player/${query}/skins`,
      noindex: true,
    });
  }

  return buildMetadata({
    title: `${player.username}: Skin History${isOldest ? " (Oldest First)" : ""}`,
    description: `Every Minecraft skin ${player.username} has worn, ${isOldest ? "oldest first" : "newest first"}.`,
    path: `/player/${player.uniqueId}/skins${isOldest ? "?order=oldest" : ""}`,
  });
}

export default async function PlayerSkinsPage({
  params,
  searchParams,
}: PageProps<"/player/[query]/skins">) {
  const { query } = await params;
  const { order: rawOrder } = await searchParams;
  const order = rawOrder === "oldest" ? "oldest" : "latest";
  const { player, error } = await getPlayer(query);

  if (!player) {
    const unknown = isNotFoundError(error) || error?.code === 400;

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

  const direction = order === "latest" ? -1 : 1;
  const skins = [...(player.skinHistory ?? [])].sort(
    (a, b) => direction * (new Date(a.firstSeen).getTime() - new Date(b.firstSeen).getTime())
  );
  const basePath = `/player/${player.uniqueId}/skins`;

  if (rawOrder !== undefined && rawOrder !== "oldest") {
    permanentRedirect(basePath);
  }

  return (
    <PageShell
      breadcrumbs={[
        { label: "Home", href: "/" },
        { label: "Players", href: "/players" },
        { label: player.username, href: `/player/${player.uniqueId}` },
        { label: "Skins" },
      ]}
    >
      <PageHeader
        description={`${skins.length} ${skins.length === 1 ? "skin" : "skins"} worn`}
      >
        {player.username}&apos;s Skins
      </PageHeader>

      {skins.length === 0 ? (
        <EmptyState title="No skin history" description="No skins have been recorded for this player yet." />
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
