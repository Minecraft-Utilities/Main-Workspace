import {
  buildTrail,
  HOME_TRAIL_ITEM,
  notFoundIfMissing,
  PLAYERS_TRAIL_ITEM,
  profilePageJsonLd,
  unavailableMetadata,
} from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";
import { playerPath } from "@/common/routes";
import { absoluteUrl, buildMetadata } from "@/common/seo";
import { formatDate } from "@/common/time-utils";
import { formatNumberWithCommas, isProduction } from "@/common/utils";
import { EntityHero } from "@/components/entity/entity-hero";
import EntityStats from "@/components/entity/entity-stats";
import { EntityUnavailable } from "@/components/entity/entity-unavailable";
import { JsonLd } from "@/components/json-ld";
import PlayerCapes from "@/components/player/player-capes";
import PlayerHeroArt from "@/components/player/player-hero-art";
import PlayerLocatorColor from "@/components/player/player-locator-color";
import PlayerUsernameHistory from "@/components/player/player-username-history";
import PlayerViewsCounter from "@/components/player/player-view-counter";
import PlayerSkin from "@/components/player/skin/player-skin";
import PlayerSkins from "@/components/player/skin/player-skins";
import { SelectedCapeProvider } from "@/components/provider/selected-cape-provider";
import { SelectedSkinProvider } from "@/components/provider/selected-skin-provider";
import { IdChip } from "@/components/ui/id-chip";
import { SharePanel } from "@/components/ui/share-panel";
import { Metadata } from "next";
import { getPlayer } from "./data";

export const revalidate = 300;

export function generateStaticParams() {
  return [];
}

export async function generateMetadata(props: PageProps<"/player/[query]">): Promise<Metadata> {
  const { query: routeQuery } = await props.params;
  const { entity: player, error, query } = await getPlayer(routeQuery);

  if (!player) {
    notFoundIfMissing(error);
    return unavailableMetadata({
      title: "Player unavailable",
      problem: "This Minecraft player profile is temporarily unavailable.",
      path: playerPath(query),
    });
  }

  const title = `${player.username}: Minecraft Profile, Skin & UUID`;
  const description = `View ${player.username}'s Minecraft skin, cape, UUID, and profile history on MC Utils.`;

  return {
    ...buildMetadata({
      title,
      description,
      path: playerPath(player.uniqueId),
      image: player.skin.parts.FULLBODY_ISO_FRONT,
    }),
    icons: {
      icon: mcUtilsApi.player().skinUrl(player.uniqueId, "HEAD_ISO", { size: 64 }),
    },
  };
}

export default async function PlayerPage({ params }: PageProps<"/player/[query]">) {
  const { query: routeQuery } = await params;
  const { entity: player, error } = await getPlayer(routeQuery);

  if (!player) {
    notFoundIfMissing(error);
    return (
      <EntityUnavailable
        title="Player unavailable"
        description="This profile could not be loaded. Try again in a moment."
        actionHref="/"
        actionLabel="Look up another player"
      />
    );
  }

  const profilePath = playerPath(player.uniqueId);
  const trail = buildTrail([
    HOME_TRAIL_ITEM,
    PLAYERS_TRAIL_ITEM,
    { label: player.username, path: profilePath },
  ]);
  const jsonLd = [
    profilePageJsonLd({
      path: profilePath,
      name: player.username,
      identifier: player.uniqueId,
      image: mcUtilsApi.player().skinUrl(player.uniqueId, "HEAD_ISO", { size: 256 }),
    }),
    trail.jsonLd,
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
            breadcrumbs={trail.breadcrumbs}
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
              <SharePanel url={absoluteUrl(profilePath)} linkLabel="Profile link" />
            </aside>

            <div className="flex min-w-0 flex-1 flex-col gap-4">
              <EntityStats
                stats={[
                  { label: "First seen", value: formatDate(new Date(player.firstSeen), "Do MMMM, YYYY") },
                  { label: "Skins", value: formatNumberWithCommas(player.skinHistory?.length ?? 0) },
                  { label: "Capes", value: formatNumberWithCommas(player.capeHistory?.length ?? 0) },
                  { label: "Submitted UUIDs", value: formatNumberWithCommas(player.submittedUuids) },
                ]}
              />
              <PlayerUsernameHistory player={player} />
              <PlayerSkin player={player} />
            </div>
          </div>
        </SelectedSkinProvider>
      </SelectedCapeProvider>
    </>
  );
}
