import {
  buildTrail,
  CAPES_TRAIL_ITEM,
  creativeWorkJsonLd,
  HOME_TRAIL_ITEM,
  isNumericId,
  notFoundIfMissing,
  unavailableMetadata,
} from "@/common/entity-page";
import { capeRenderUrl, UNKNOWN_CAPE_LABEL } from "@/common/mc-utils";
import { capePath } from "@/common/routes";
import { buildMetadata } from "@/common/seo";
import CapeTexture from "@/components/cape/cape-texture";
import EntityDetail from "@/components/entity/entity-detail";
import EntityPreviewCard from "@/components/entity/entity-preview-card";
import { EntityUnavailable } from "@/components/entity/entity-unavailable";
import { imageUrl } from "mcutils-js-api";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { getCape } from "./data";

export const revalidate = 300;

export async function generateMetadata(props: PageProps<"/cape/[query]">): Promise<Metadata> {
  const { query: routeQuery } = await props.params;
  if (!isNumericId(routeQuery)) {
    notFound();
  }
  const { entity: cape, error, query } = await getCape(routeQuery);

  if (!cape) {
    notFoundIfMissing(error);
    return unavailableMetadata({
      title: "Cape unavailable",
      problem: "This Minecraft cape is temporarily unavailable.",
      path: capePath(query),
    });
  }

  const title = cape.name ? `${cape.name}: Minecraft Cape` : UNKNOWN_CAPE_LABEL;
  const description = cape.name
    ? `View the ${cape.name} Minecraft cape on MC Utils: preview the design, see current wearers, and explore cape details.`
    : "View this Minecraft cape on MC Utils: preview the design, see current wearers, and explore cape details.";

  return {
    ...buildMetadata({
      title,
      description,
      path: capePath(cape.id),
      image: capeRenderUrl(cape.id),
    }),
    icons: {
      icon: imageUrl(cape.parts.FRONT, { size: 64 }),
    },
  };
}

export default async function CapePage({ params }: PageProps<"/cape/[query]">) {
  const { query: routeQuery } = await params;
  if (!isNumericId(routeQuery)) {
    notFound();
  }
  const { entity: cape, error } = await getCape(routeQuery);

  if (!cape) {
    notFoundIfMissing(error);
    return (
      <EntityUnavailable
        title="Cape unavailable"
        description="This cape could not be loaded. Try again in a moment."
        actionHref="/capes"
        actionLabel="Browse capes"
      />
    );
  }

  const capeName = cape.name ?? UNKNOWN_CAPE_LABEL;
  const trail = buildTrail([HOME_TRAIL_ITEM, CAPES_TRAIL_ITEM, { label: capeName, path: capePath(cape.id) }]);

  return (
    <EntityDetail
      kind="cape"
      entity={cape}
      title={capeName}
      partUrl={cape.parts.FRONT}
      breadcrumbs={trail.breadcrumbs}
      jsonLd={[
        creativeWorkJsonLd({
          path: capePath(cape.id),
          name: capeName,
          image: capeRenderUrl(cape.id),
          description: `Minecraft cape${cape.name ? `: ${cape.name}` : ""}.`,
        }),
        trail.jsonLd,
      ]}
      aside={
        <>
          <EntityPreviewCard renderUrl={capeRenderUrl(cape.id)} alt={`${capeName} render`} />
          <CapeTexture textureUrl={cape.textureUrl} filename={`${cape.textureId}.png`} capeName={capeName} />
        </>
      }
    />
  );
}
