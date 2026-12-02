import { capeRenderUrl, isNotFoundError, mcUtilsApi } from "@/common/mc-utils";
import { absoluteUrl, breadcrumbJsonLd, buildMetadata } from "@/common/seo";
import { Breadcrumbs } from "@/components/breadcrumbs";
import CapeHeader from "@/components/cape/cape-header";
import CapePreview from "@/components/cape/cape-preview";
import EntityPlayers from "@/components/entity/entity-players";
import { JsonLd } from "@/components/json-ld";
import { PageShell } from "@/components/page-shell";
import { Button } from "@/components/ui/button";
import { StateBlock } from "@/components/ui/state-block";
import { imageUrl } from "mcutils-js-api";
import type { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import { cache } from "react";

export const dynamic = "force-dynamic";

const getCape = cache(async (query: string) => {
  if (!/^\d+$/.test(query)) {
    notFound();
  }
  const { data: cape, error } = await mcUtilsApi.cape().fetch(query);
  return { cape, error };
});

export async function generateMetadata(props: PageProps<"/cape/[query]">): Promise<Metadata> {
  const { query } = await props.params;
  const { cape, error } = await getCape(query);

  if (!cape) {
    if (isNotFoundError(error)) {
      notFound();
    }
    return buildMetadata({
      title: "Cape unavailable",
      description: "This Minecraft cape is temporarily unavailable. Try again in a moment.",
      path: `/cape/${query}`,
      noindex: true,
    });
  }

  const capeName = cape.name ?? "Unknown Cape";
  const title = cape.name ? `${cape.name}: Minecraft Cape` : capeName;
  const description = cape.name
    ? `View the ${cape.name} Minecraft cape on MC Utils: preview the design, see current wearers, and explore cape details.`
    : "View this Minecraft cape on MC Utils: preview the design, see current wearers, and explore cape details.";

  return {
    ...buildMetadata({
      title,
      description,
      path: `/cape/${cape.id}`,
      image: capeRenderUrl(cape.id),
    }),
    icons: {
      icon: imageUrl(cape.parts.FRONT, { size: 64 }),
    },
  };
}

export default async function CapePage({ params }: PageProps<"/cape/[query]">) {
  const { query } = await params;
  const { cape, error } = await getCape(query);

  if (!cape) {
    if (isNotFoundError(error)) {
      notFound();
    }

    return (
      <PageShell>
        <StateBlock
          variant="error"
          title="Cape unavailable"
          description="This cape could not be loaded. Try again in a moment."
          action={
            <Button asChild variant="secondary">
              <Link href="/capes">Browse capes</Link>
            </Button>
          }
        />
      </PageShell>
    );
  }

  const capeName = cape.name ?? "Unknown cape";
  const jsonLd = [
    {
      "@context": "https://schema.org",
      "@type": "CreativeWork",
      name: capeName,
      image: capeRenderUrl(cape.id),
      url: absoluteUrl(`/cape/${cape.id}`),
      description: `Minecraft cape${cape.name ? `: ${cape.name}` : ""}.`,
    },
    breadcrumbJsonLd([
      { name: "Home", path: "/" },
      { name: "Minecraft Capes", path: "/capes" },
      { name: capeName, path: `/cape/${cape.id}` },
    ]),
  ];

  return (
    <PageShell>
      <JsonLd id="cape-jsonld" data={jsonLd} />

      <div className="flex w-full min-w-0 flex-col gap-10">
        <div className="flex w-full min-w-0 flex-col gap-4">
          <Breadcrumbs
            items={[
              { label: "Home", href: "/" },
              { label: "Capes", href: "/capes" },
              { label: capeName },
            ]}
          />
          <CapeHeader cape={cape} />
        </div>

        <div className="flex w-full min-w-0 flex-col gap-4 lg:flex-row lg:items-start lg:gap-6">
          <aside className="flex w-full flex-col gap-4 lg:w-90 lg:shrink-0">
            <CapePreview cape={cape} />
          </aside>

          <div className="flex min-w-0 flex-1 flex-col gap-4">
            <EntityPlayers
              kind="cape"
              accounts={cape.accountsSeenOwning ?? []}
              currentOwners={cape.currentOwners ?? 0}
            />
          </div>
        </div>
      </div>
    </PageShell>
  );
}
