import { buildTrail, HOME_TRAIL_ITEM, IP_TRAIL_ITEM, notFoundIfMissing } from "@/common/entity-page";
import { errorMessage } from "@/common/error-message";
import { ipPath } from "@/common/routes";
import { absoluteUrl, buildMetadata } from "@/common/seo";
import IpHeader from "@/components/ip/ip-header";
import IpLocation from "@/components/ip/ip-location";
import IpNetwork from "@/components/ip/ip-network";
import IpSearch from "@/components/ip/ip-search";
import { JsonLd } from "@/components/json-ld";
import { PageShell } from "@/components/page-shell";
import { Button } from "@/components/ui/button";
import { SharePanel } from "@/components/ui/share-panel";
import { StateBlock } from "@/components/ui/state-block";
import { Metadata } from "next";
import Link from "next/link";
import { getIp } from "./data";

export const revalidate = 300;

export async function generateMetadata(props: PageProps<"/ip/[query]">): Promise<Metadata> {
  const { query: routeQuery } = await props.params;
  const { entity: lookup, error, query } = await getIp(routeQuery);

  if (!lookup) {
    notFoundIfMissing(error);
    return buildMetadata({
      title: `${query}: IP Lookup`,
      description: `Look up the location and network of ${query}.`,
      path: ipPath(query),
      noindex: true,
    });
  }

  const place = [lookup.location?.city, lookup.location?.country].filter(Boolean).join(", ");

  return buildMetadata({
    title: `${lookup.ip}: IP Lookup`,
    description: `${lookup.ip}${place ? ` is located in ${place}` : ""}${lookup.asn ? ` and belongs to ${lookup.asn.asnOrg} (${lookup.asn.asn})` : ""}.`,
    path: ipPath(lookup.ip),
  });
}

export default async function IpPage({ params }: PageProps<"/ip/[query]">) {
  const { query: routeQuery } = await params;
  const { entity: lookup, error, query } = await getIp(routeQuery);

  if (!lookup) {
    notFoundIfMissing(error);
    const { breadcrumbs } = buildTrail([
      HOME_TRAIL_ITEM,
      IP_TRAIL_ITEM,
      { label: query, path: ipPath(query) },
    ]);

    return (
      <PageShell breadcrumbs={breadcrumbs}>
        <div className="w-full max-w-xl self-center">
          <IpSearch defaultValue={query} />
        </div>
        <StateBlock
          variant="error"
          title="Lookup failed"
          description={errorMessage(error)}
          action={
            <Button asChild variant="secondary">
              <Link href="/ip">Try another address</Link>
            </Button>
          }
        />
      </PageShell>
    );
  }

  const trail = buildTrail([HOME_TRAIL_ITEM, IP_TRAIL_ITEM, { label: lookup.ip, path: ipPath(lookup.ip) }]);

  return (
    <>
      <JsonLd id="ip-jsonld" data={trail.jsonLd} />

      <IpHeader
        lookup={lookup}
        breadcrumbs={trail.breadcrumbs}
        search={<IpSearch defaultValue={lookup.ip} />}
      />

      <div className="grid w-full min-w-0 gap-4 pb-10 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] lg:items-start">
        <div className="flex min-w-0 flex-col gap-4">
          {lookup.location ? <IpLocation location={lookup.location} /> : null}
          {!lookup.location && !lookup.asn ? (
            <StateBlock
              variant="empty"
              title="No data found"
              description="We have no location or network data for this address."
            />
          ) : null}
        </div>
        <div className="flex min-w-0 flex-col gap-4">
          {lookup.asn ? <IpNetwork asn={lookup.asn} /> : null}
          <SharePanel url={absoluteUrl(ipPath(lookup.ip))} linkLabel="IP link" />
        </div>
      </div>
    </>
  );
}
