import {
  buildTrail,
  HOME_TRAIL_ITEM,
  notFoundIfMissing,
  profilePageJsonLd,
  unavailableMetadata,
} from "@/common/entity-page";
import { mcUtilsApi } from "@/common/mc-utils";
import { bedrockPath } from "@/common/routes";
import { buildMetadata } from "@/common/seo";
import { EntityHero } from "@/components/entity/entity-hero";
import { EntityUnavailable } from "@/components/entity/entity-unavailable";
import { JsonLd } from "@/components/json-ld";
import PlayerHeroArt from "@/components/player/player-hero-art";
import PlayerSkin from "@/components/player/skin/player-skin";
import { SelectedCapeProvider } from "@/components/provider/selected-cape-provider";
import { SelectedSkinProvider } from "@/components/provider/selected-skin-provider";
import TimeAgo from "@/components/time-ago";
import Card, { CardContent, CardHeader } from "@/components/ui/card";
import { Empty, EmptyDescription, EmptyHeader, EmptyMedia, EmptyTitle } from "@/components/ui/empty";
import { IdChip } from "@/components/ui/id-chip";
import { UserRound } from "lucide-react";
import { Metadata } from "next";
import { getBedrockPlayer } from "./data";

export const revalidate = 300;

export async function generateMetadata(props: PageProps<"/bedrock/[query]">): Promise<Metadata> {
  const { query: routeQuery } = await props.params;
  const { entity: player, error, query } = await getBedrockPlayer(routeQuery);

  if (!player) {
    notFoundIfMissing(error);
    return unavailableMetadata({
      title: "Bedrock player unavailable",
      problem: "This Minecraft Bedrock player profile is temporarily unavailable.",
      path: bedrockPath(query),
    });
  }

  const title = `${player.username}: Minecraft Bedrock Profile & Skin`;
  const description = `View ${player.username}'s Minecraft Bedrock skin, gamertag, and Floodgate UUID on MC Utils.`;

  return {
    ...buildMetadata({
      title,
      description,
      path: bedrockPath(player.uniqueId),
      image: player.skin?.parts.FULLBODY_ISO_FRONT,
    }),
    ...(player.skin
      ? {
          icons: {
            icon: mcUtilsApi.bedrock().skinUrl(player.uniqueId, "HEAD_ISO", { size: 64 }),
          },
        }
      : {}),
  };
}

export default async function BedrockPlayerPage({ params }: PageProps<"/bedrock/[query]">) {
  const { query: routeQuery } = await params;
  const { entity: player, error } = await getBedrockPlayer(routeQuery);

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

  const profilePath = bedrockPath(player.uniqueId);
  const trail = buildTrail([HOME_TRAIL_ITEM, { label: player.username, path: profilePath }]);
  const jsonLd = [
    profilePageJsonLd({
      path: profilePath,
      name: player.username,
      identifier: player.uniqueId,
      image: player.skin
        ? mcUtilsApi.bedrock().skinUrl(player.uniqueId, "HEAD_ISO", { size: 256 })
        : undefined,
    }),
    trail.jsonLd,
  ];

  const header = (
    <EntityHero
      title={player.username}
      breadcrumbs={trail.breadcrumbs}
      art={player.skin != null ? <PlayerHeroArt username={player.username} /> : undefined}
      overhang
      badge={
        <span className="bg-control border-border text-muted-foreground rounded-sm border px-1.5 py-0.5 font-mono text-xs font-medium">
          Bedrock
        </span>
      }
      fields={[
        {
          label: "Floodgate UUID",
          value: <IdChip label="Floodgate UUID" value={player.uniqueId} shortenOnMobile />,
        },
        { label: "XUID", value: <IdChip label="XUID" value={player.xuid} shortenOnMobile /> },
        ...(player.skin
          ? [{ label: "Skin model", value: player.skin.model === "SLIM" ? "Slim" : "Classic" }]
          : []),
        ...(player.skinUpdatedAt
          ? [
              {
                label: "Skin updated",
                value: <TimeAgo date={new Date(player.skinUpdatedAt)} short />,
              },
            ]
          : []),
      ]}
    />
  );

  const body = (
    <div className="flex w-full min-w-0 flex-col gap-4 pb-10 lg:flex-row lg:items-start lg:gap-6">
      <aside className="flex w-full flex-col gap-4 lg:w-80 lg:shrink-0">
        {player.skin ? (
          <PlayerSkin player={player} />
        ) : (
          <Card className="overflow-hidden p-0">
            <CardHeader>Skin</CardHeader>
            <CardContent className="flex h-full items-center justify-center">
              <Empty>
                <EmptyHeader>
                  <EmptyMedia variant="icon">
                    <UserRound aria-hidden />
                  </EmptyMedia>
                  <EmptyTitle>No skin on record</EmptyTitle>
                  <EmptyDescription>
                    We only see skins of players who have joined a server that uses Geyser. This player
                    hasn&apos;t yet.
                  </EmptyDescription>
                </EmptyHeader>
              </Empty>
            </CardContent>
          </Card>
        )}
      </aside>

      <div className="flex min-w-0 flex-1 flex-col gap-4">
        <Card className="overflow-hidden p-0">
          <CardHeader>About this profile</CardHeader>
          <CardContent>
            <p className="text-text-secondary max-w-[65ch] text-sm leading-6">
              Bedrock profiles show the skin the player is wearing now. Skins come from Geyser, so the one
              shown here can be older than the player&apos;s real skin. Bedrock has no name or skin history
              and no capes.
            </p>
          </CardContent>
        </Card>
      </div>
    </div>
  );

  return (
    <>
      <JsonLd id="bedrock-player-jsonld" data={jsonLd} />
      {player.skin ? (
        <SelectedCapeProvider initialCape={null}>
          <SelectedSkinProvider key={player.skin.textureId} initialSkin={player.skin}>
            {header}
            {body}
          </SelectedSkinProvider>
        </SelectedCapeProvider>
      ) : (
        <>
          {header}
          {body}
        </>
      )}
    </>
  );
}
