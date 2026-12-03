import { mcUtilsLiveApi } from "@/common/mc-utils";
import { buildMetadata } from "@/common/seo";
import { EmptyState } from "@/components/empty-state";
import { ErrorCard } from "@/components/error-card";
import { PageShell, PageTitle } from "@/components/page-shell";
import { ServiceRow } from "@/components/status/service-row";
import { StatusBanner } from "@/components/status/status-banner";
import type { Metadata } from "next";

export const dynamic = "force-dynamic";

const METADATA_DESCRIPTION = "Live status, latency and uptime for the Mojang services Minecraft depends on.";

export const metadata: Metadata = buildMetadata({
  title: "Mojang Status",
  description: METADATA_DESCRIPTION,
  path: "/status",
});

export default async function StatusPage() {
  const { data: status, error } = await mcUtilsLiveApi.status().fetch();

  return (
    <PageShell>
      <PageTitle className="max-w-[880px]">Mojang Status</PageTitle>

      {error ? (
        <ErrorCard title="Couldn't load Mojang status" message={error.message} />
      ) : !status || status.services.length === 0 ? (
        <EmptyState
          title="No services reported"
          description="Mojang service checks haven't reported yet. Try again in a moment."
        />
      ) : (
        <div className="-mt-4 flex w-full max-w-[880px] flex-col gap-6 self-center">
          <StatusBanner services={status.services} updatedAt={status.updatedAt} />
          <ul className="bg-card border-border shadow-surface divide-border w-full divide-y rounded-lg border">
            {status.services.map(service => (
              <ServiceRow key={service.id} service={service} updatedAt={status.updatedAt} />
            ))}
          </ul>
        </div>
      )}
    </PageShell>
  );
}
