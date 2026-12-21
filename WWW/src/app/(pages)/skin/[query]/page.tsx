import {
  buildTrail,
  creativeWorkJsonLd,
  HOME_TRAIL_ITEM,
  isNumericId,
  notFoundIfMissing,
  SKINS_TRAIL_ITEM,
  unavailableMetadata,
} from "@/common/entity-page";
import { skinPath } from "@/common/routes";
import { buildMetadata } from "@/common/seo";
import EntityDetail from "@/components/entity/entity-detail";
import EntityPreviewCard from "@/components/entity/entity-preview-card";
import { EntityUnavailable } from "@/components/entity/entity-unavailable";
import SkinHeadCommands from "@/components/skin/skin-head-commands";
import { imageUrl } from "mcutils-js-api";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { getSkin } from "./data";

export const revalidate = 300;

export function generateStaticParams() {
  return [];
}

export async function generateMetadata(props: PageProps<"/skin/[query]">): Promise<Metadata> {
  const { query: routeQuery } = await props.params;
  if (!isNumericId(routeQuery)) {
    notFound();
  }
  const { entity: skin, error, query } = await getSkin(routeQuery);

  if (!skin) {
    notFoundIfMissing(error);
    return unavailableMetadata({
      title: "Skin unavailable",
      problem: "This Minecraft skin is temporarily unavailable.",
      path: skinPath(query),
    });
  }

  const title = skin.firstSeenUsing ? `${skin.firstSeenUsing}'s Minecraft Skin` : "Minecraft Skin";
  const description = skin.firstSeenUsing
    ? `View ${skin.firstSeenUsing}'s Minecraft skin on MC Utils: preview the full body, download the texture, and see its users.`
    : "View this Minecraft skin on MC Utils: preview the full body, download the texture, and see its users.";

  return {
    ...buildMetadata({
      title,
      description,
      path: skinPath(skin.id),
      image: skin.parts.FULLBODY_ISO_FRONT,
    }),
    icons: {
      icon: imageUrl(skin.parts.HEAD_ISO, { size: 64 }),
    },
  };
}

export default async function SkinPage({ params }: PageProps<"/skin/[query]">) {
  const { query: routeQuery } = await params;
  if (!isNumericId(routeQuery)) {
    notFound();
  }
  const { entity: skin, error } = await getSkin(routeQuery);

  if (!skin) {
    notFoundIfMissing(error);
    return (
      <EntityUnavailable
        title="Skin unavailable"
        description="This skin could not be loaded. Try again in a moment."
        actionHref="/skins"
        actionLabel="Browse skins"
      />
    );
  }

  const skinName = skin.firstSeenUsing ? `${skin.firstSeenUsing}'s Skin` : "Minecraft Skin";
  const trail = buildTrail([HOME_TRAIL_ITEM, SKINS_TRAIL_ITEM, { label: skinName, path: skinPath(skin.id) }]);

  return (
    <EntityDetail
      kind="skin"
      entity={skin}
      title={skinName}
      partUrl={skin.parts.HEAD_ISO}
      breadcrumbs={trail.breadcrumbs}
      jsonLd={[
        creativeWorkJsonLd({
          path: skinPath(skin.id),
          name: skinName,
          image: skin.parts.FULLBODY_ISO_FRONT,
          description: `Minecraft skin${skin.firstSeenUsing ? ` worn by ${skin.firstSeenUsing}` : ""}.`,
        }),
        trail.jsonLd,
      ]}
      extraStats={[{ label: "Model", value: skin.model === "SLIM" ? "Slim" : "Classic" }]}
      aside={
        <>
          <EntityPreviewCard
            renderUrl={imageUrl(skin.parts.FULLBODY_ISO_FRONT, { size: 768 })}
            alt={skin.firstSeenUsing ? `Skin worn by ${skin.firstSeenUsing}` : "Minecraft skin render"}
            download={{
              href: skin.textureUrl,
              filename: `${skin.textureId}.png`,
              label: "Download skin texture",
            }}
          />
          <SkinHeadCommands skin={skin} />
        </>
      }
    />
  );
}
