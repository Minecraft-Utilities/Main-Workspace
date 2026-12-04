import { buildTrail, HOME_TRAIL_ITEM, unavailableMetadata } from "@/common/entity-page";
import { isNotFoundError } from "@/common/mc-utils";
import { serverPath } from "@/common/routes";
import { absoluteUrl, buildMetadata } from "@/common/seo";
import { serverDisplayName } from "@/common/server";
import { capitalize, formatNumberWithCommas } from "@/common/utils";
import { JsonLd } from "@/components/json-ld";
import { PageShell } from "@/components/page-shell";
import { ServerConnection } from "@/components/server/server-connection";
import { ServerDetails } from "@/components/server/server-details";
import ServerDnsRecords from "@/components/server/server-dns-records";
import ServerHeader from "@/components/server/server-header";
import ServerMotd from "@/components/server/server-motd";
import { Button } from "@/components/ui/button";
import { SharePanel } from "@/components/ui/share-panel";
import { StateBlock } from "@/components/ui/state-block";
import { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import { getServer } from "./data";

export const revalidate = 300;

export async function generateMetadata(props: PageProps<"/server/[platform]/[hostname]">): Promise<Metadata> {
  const { platform, hostname: routeHostname } = await props.params;
  const { edition, entry, error, hostname } = await getServer(platform, routeHostname);

  if (!entry) {
    if (isNotFoundError(error)) {
      notFound();
    }
    return unavailableMetadata({
      title: "Server unavailable",
      problem: "This Minecraft server could not be reached.",
      path: serverPath(edition, hostname),
    });
  }

  const { server } = entry;
  const favicon = entry.edition === "JAVA" ? entry.server.favicon?.url : undefined;
  const serverName = serverDisplayName(entry);
  const title = `${serverName}: ${capitalize(edition.toLowerCase())} Minecraft Server`;
  const description = `${serverName} has ${formatNumberWithCommas(server.players.online)}/${formatNumberWithCommas(server.players.max)} players online. View server status, MOTD, and details on MC Utils.`;

  return {
    ...buildMetadata({
      title,
      description,
      path: serverPath(edition, server.hostname),
      ...(favicon ? { image: favicon } : {}),
    }),
    icons: {
      ...(favicon ? { icon: favicon } : {}),
    },
  };
}

export default async function ServerPage({ params }: PageProps<"/server/[platform]/[hostname]">) {
  const { platform, hostname: routeHostname } = await params;
  const { edition, entry, error, hostname } = await getServer(platform, routeHostname);

  if (!entry) {
    if (isNotFoundError(error)) {
      notFound();
    }

    return (
      <PageShell breadcrumbs={[{ label: "Home", href: "/" }, { label: hostname }]}>
        <StateBlock
          variant="error"
          title={<>{hostname} didn&apos;t respond</>}
          description={
            error?.code === 400
              ? "The server didn't answer the ping. It may be offline, or the address may be wrong."
              : "Something went wrong while reaching the server. Try again in a moment."
          }
          action={
            <Button asChild variant="secondary">
              <Link href={serverPath(edition, hostname)}>Retry</Link>
            </Button>
          }
        />
      </PageShell>
    );
  }

  const { server } = entry;
  const path = serverPath(edition, server.hostname);
  const trail = buildTrail([HOME_TRAIL_ITEM, { label: serverDisplayName(entry), path }]);

  return (
    <>
      <JsonLd id="server-jsonld" data={trail.jsonLd} />
      <ServerHeader entry={entry} breadcrumbs={trail.breadcrumbs} />

      <div className="flex w-full min-w-0 flex-col gap-4 pb-10">
        <ServerMotd server={server} />
        <div className="flex min-w-0 flex-col gap-4 lg:flex-row lg:items-start">
          <div className="flex min-w-0 flex-col gap-4 lg:flex-[2]">
            <ServerConnection entry={entry} />
            <ServerDnsRecords records={server.records} />
          </div>
          <div className="flex min-w-0 flex-col gap-4 lg:flex-1">
            {entry.edition === "JAVA" ? <ServerDetails server={entry.server} /> : null}
            <SharePanel url={absoluteUrl(path)} linkLabel="Server link" />
          </div>
        </div>
      </div>
    </>
  );
}
