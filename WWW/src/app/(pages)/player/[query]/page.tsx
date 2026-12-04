import { isNotFoundError, mcUtilsCachedApi } from "@/common/mc-utils";
import { absoluteUrl, breadcrumbJsonLd, buildMetadata } from "@/common/seo";
import { formatNumberWithCommas, isProduction } from "@/common/utils";
import { EntityHero } from "@/components/entity/entity-hero";
import { JsonLd } from "@/components/json-ld";
import { PageShell } from "@/components/page-shell";
import PlayerCapes from "@/components/player/player-capes";
import PlayerHeroArt from "@/components/player/player-hero-art";
import PlayerLocatorColor from "@/components/player/player-locator-color";
import PlayerStats from "@/components/player/player-stats";
import PlayerUsernameHistory from "@/components/player/player-username-history";
import PlayerViewsCounter from "@/components/player/player-view-counter";
import PlayerSkin from "@/components/player/skin/player-skin";
import PlayerSkins from "@/components/player/skin/player-skins";
import { SelectedCapeProvider } from "@/components/provider/selected-cape-provider";
import { SelectedSkinProvider } from "@/components/provider/selected-skin-provider";
import { Button } from "@/components/ui/button";
import { IdChip } from "@/components/ui/id-chip";
import { SharePanel } from "@/components/ui/share-panel";
import { StateBlock } from "@/components/ui/state-block";
import { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import { cache } from "react";

export const revalidate = 300;

const getPlayer = cache(async (query: string) => {
  const { data: player, error } = await mcUtilsCachedApi.player().fetch(query, "FULL");
  return { player, error };
});

function isUnknownPlayer(error: Awaited<ReturnType<typeof getPlayer>>["error"]) {
  return isNotFoundError(error) || error?.code === 400;
}

export async function generateMetadata(props: PageProps<"/player/[query]">): Promise<Metadata> {
  const { query } = await props.params;
  const { player, error } = await getPlayer(query);

  if (!player) {
    if (isUnknownPlayer(error)) {
      notFound();
    }

    return buildMetadata({
      title: "Player unavailable",
      description: "This Minecraft player profile is temporarily unavailable. Try again in a moment.",
      path: `/player/${query}`,
      noindex: true,
    });
  }

  const title = `${player.username}: Minecraft Profile, Skin & UUID`;
  const description = `View ${player.username}'s Minecraft skin, cape, UUID, and profile history on MC Utils.`;

  return {
    ...buildMetadata({
      title,
      description,
      path: `/player/${player.uniqueId}`,
      image: player.skin.parts.FULLBODY_ISO_FRONT,
    }),
    icons: {
      icon: mcUtilsCachedApi.player().skinUrl(player.uniqueId, "HEAD_ISO", { size: 64 }),
    },
  };
}

export default async function PlayerPage({ params }: PageProps<"/player/[query]">) {
  const { query } = await params;
  const { player, error } = await getPlayer(query);

  if (!player) {
    if (isUnknownPlayer(error)) {
      notFound();
    }

    return (
      <PageShell>
        <StateBlock
          variant="error"
          title="Player unavailable"
          description="This profile could not be loaded. Try again in a moment."
          action={
            <Button asChild variant="secondary">
              <Link href="/">Look up another player</Link>
            </Button>
          }
        />
      </PageShell>
    );
  }

  const jsonLd = [
    {
      "@context": "https://schema.org",
      "@type": "ProfilePage",
      url: absoluteUrl(`/player/${player.uniqueId}`),
      mainEntity: {
        "@type": "Person",
        name: player.username,
        identifier: player.uniqueId,
        image: mcUtilsCachedApi.player().skinUrl(player.uniqueId, "HEAD_ISO", { size: 256 }),
      },
    },
    breadcrumbJsonLd([
      { name: "Home", path: "/" },
      { name: player.username, path: `/player/${player.uniqueId}` },
    ]),
  ];

  return (
    <>
      <JsonLd id="player-jsonld" data={jsonLd} />
      {isProduction() && <PlayerViewsCounter playerQuery={player.uniqueId} />}
      <SelectedCapeProvider initialCape={player.cape ?? null}>
        <SelectedSkinProvider key={player.skin.textureId} initialSkin={player.skin}>
          <EntityHero
            title={player.username}
            art={<PlayerHeroArt username={player.username} />}
            overhang
            breadcrumbs={[
              { label: "Home", href: "/" },
              { label: "Players", href: "/players" },
              { label: player.username },
            ]}
            fields={[
              { label: "Views", value: `${formatNumberWithCommas(player.monthlyViews)} / month` },
              { label: "UUID", value: <IdChip label="UUID" value={player.uniqueId} shortenOnMobile /> },
            ]}
          />

          <div className="flex w-full min-w-0 flex-col gap-4 pb-10 lg:flex-row lg:items-start lg:gap-6">
            <aside className="flex w-full flex-col gap-4 lg:w-80 lg:shrink-0">
              <PlayerSkins player={player} />
              <PlayerCapes player={player} />
              <PlayerLocatorColor player={player} />
              <SharePanel url={absoluteUrl(`/player/${player.uniqueId}`)} linkLabel="Profile link" />
            </aside>

            <div className="flex min-w-0 flex-1 flex-col gap-4">
              <PlayerStats player={player} />
              <PlayerUsernameHistory player={player} />
              <PlayerSkin player={player} />
            </div>
          </div>
        </SelectedSkinProvider>
      </SelectedCapeProvider>
    </>
  );
}
