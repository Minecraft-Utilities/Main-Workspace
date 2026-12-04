import { fetchOwners, type OwnerKind } from "@/common/owners";
import { playerPath } from "@/common/routes";
import { formatDate } from "@/common/time-utils";
import { formatNumberWithCommas } from "@/common/utils";
import type { BreadcrumbsItem } from "@/common/breadcrumbs";
import EntityOwners from "@/components/entity/entity-owners";
import EntityPageHeader from "@/components/entity/entity-page-header";
import EntityStats, { type EntityStat } from "@/components/entity/entity-stats";
import { JsonLd } from "@/components/json-ld";
import { PageShell } from "@/components/page-shell";
import TimeAgo from "@/components/time-ago";
import Link from "next/link";
import type { ReactNode } from "react";

const FIRST_SEEN_LABEL: Record<OwnerKind, string> = {
  cape: "First seen wearing",
  skin: "First seen using",
};

export interface EntityDetailProps {
  kind: OwnerKind;
  entity: {
    id: number | string;
    firstSeen: string;
    firstSeenUsing?: string;
    uniqueOwners?: number;
    currentOwners?: number;
  };
  title: string;
  /** Render URL of the part shown in the header badge. */
  partUrl: string;
  breadcrumbs: BreadcrumbsItem[];
  jsonLd: unknown;
  /** Stats shown after the shared ownership stats. */
  extraStats?: EntityStat[];
  /** Sidebar cards beside the owners list. */
  aside: ReactNode;
}

/**
 * Shared layout of the cape and skin pages: header, ownership stats, a sticky sidebar and the
 * owners list, whose first page is fetched here so it is in the server HTML.
 */
export default async function EntityDetail({
  kind,
  entity,
  title,
  partUrl,
  breadcrumbs,
  jsonLd,
  extraStats = [],
  aside,
}: EntityDetailProps) {
  const { data: owners } = await fetchOwners(kind, entity.id, { page: 1, sort: "newest" });
  const firstSeen = new Date(entity.firstSeen);

  const stats: EntityStat[] = [
    { label: "Owners", value: formatNumberWithCommas(entity.uniqueOwners ?? 0) },
    { label: "Current owners", value: formatNumberWithCommas(entity.currentOwners ?? 0) },
    {
      label: "First recorded",
      value: (
        <time dateTime={entity.firstSeen} title={formatDate(firstSeen, "Do MMMM, YYYY")}>
          <TimeAgo date={firstSeen} short />
        </time>
      ),
    },
    {
      label: FIRST_SEEN_LABEL[kind],
      value: entity.firstSeenUsing ? (
        <Link href={playerPath(entity.firstSeenUsing)} className="text-link hover:underline">
          {entity.firstSeenUsing}
        </Link>
      ) : (
        "Unknown"
      ),
    },
    ...extraStats,
  ];

  return (
    <PageShell breadcrumbs={breadcrumbs}>
      <JsonLd id={`${kind}-jsonld`} data={jsonLd} />

      <div className="flex w-full min-w-0 flex-col gap-10">
        <div className="flex w-full min-w-0 flex-col gap-4">
          <EntityPageHeader title={title} partUrl={partUrl} />
          <EntityStats stats={stats} />
        </div>

        <div className="flex w-full min-w-0 flex-col gap-4 lg:flex-row lg:items-start lg:gap-6">
          <aside className="flex w-full flex-col gap-4 lg:sticky lg:top-20 lg:w-90 lg:shrink-0 lg:self-start">
            {aside}
          </aside>

          <div className="flex min-w-0 flex-1 flex-col gap-4">
            <EntityOwners kind={kind} id={entity.id} initialData={owners} />
          </div>
        </div>
      </div>
    </PageShell>
  );
}
