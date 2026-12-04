import { capeRenderUrl, mcUtilsApi, UNKNOWN_CAPE_LABEL } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { ErrorCard } from "@/components/error-card";
import { MediaCard } from "@/components/media-card";
import { PageHeader, PageShell } from "@/components/page-shell";
import { MediaGrid } from "@/components/ui/media-grid";
import { StateBlock } from "@/components/ui/state-block";
import type { Metadata } from "next";

export const revalidate = 300;

const DESCRIPTION = "Browse every known cape in Minecraft and the players who own it.";

export const metadata: Metadata = buildMetadata({
  title: "Minecraft Capes",
  description: DESCRIPTION,
  path: "/capes",
});

export default async function CapesPage() {
  const { data: capes, error } = await mcUtilsApi.cape().list();

  return (
    <PageShell>
      <PageHeader>Minecraft Capes</PageHeader>

      {error ? (
        <ErrorCard title="Couldn't load capes" error={error} />
      ) : capes.length === 0 ? (
        <StateBlock title="No capes found" description="Try again in a moment." />
      ) : (
        <div className="flex w-full flex-col gap-6">
          <MediaGrid>
            {capes.map(cape => (
              <MediaCard
                key={cape.id}
                href={`/cape/${cape.id}`}
                imageUrl={capeRenderUrl(cape.id, 384)}
                alt={cape.name ? `${cape.name} cape` : "Minecraft cape"}
                caption={cape.name ?? UNKNOWN_CAPE_LABEL}
                count={cape.uniqueOwners}
              />
            ))}
          </MediaGrid>
        </div>
      )}
    </PageShell>
  );
}
