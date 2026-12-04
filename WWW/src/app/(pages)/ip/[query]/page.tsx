import { errorMessage } from "@/common/error-message";
import { isNotFoundError } from "@/common/mc-utils";
import { absoluteUrl, breadcrumbJsonLd, buildMetadata } from "@/common/seo";
import IpHeader from "@/components/ip/ip-header";
import IpLocation from "@/components/ip/ip-location";
import IpNetwork from "@/components/ip/ip-network";
import IpSearch from "@/components/ip/ip-search";
import { JsonLd } from "@/components/json-ld";
import { PageShell } from "@/components/page-shell";
import { Button } from "@/components/ui/button";
import { SharePanel } from "@/components/ui/share-panel";
import { StateBlock } from "@/components/ui/state-block";
import type { ErrorResponse } from "mcutils-js-api";
import { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import { getIp } from "./data";

const isMissing = (error: ErrorResponse | undefined) => isNotFoundError(error) || error?.code === 400;

export const revalidate = 300;

export async function generateMetadata(props: PageProps<"/ip/[query]">): Promise<Metadata> {
  const { query } = await props.params;
  const { data, error } = await getIp(query);
  if (!data && isMissing(error)) {
    notFound();
  }
  const ip = data?.ip ?? decodeURIComponent(query);
  const place = [data?.location?.city, data?.location?.country].filter(Boolean).join(", ");

  return buildMetadata({
    title: `${ip}: IP Lookup`,
    description: data
      ? `${ip}${place ? ` is located in ${place}` : ""}${data.asn ? ` and belongs to ${data.asn.asnOrg} (${data.asn.asn})` : ""}.`
      : `Look up the location and network of ${ip}.`,
    path: `/ip/${encodeURIComponent(ip)}`,
    noindex: !data,
  });
}

export default async function IpPage({ params }: PageProps<"/ip/[query]">) {
  const { query } = await params;
  const { data: lookup, error } = await getIp(query);

  if (!lookup) {
    if (isMissing(error)) {
      notFound();
    }
    return (
      <PageShell
        breadcrumbs={[
          { label: "Home", href: "/" },
          { label: "IP Lookup", href: "/ip" },
          { label: decodeURIComponent(query) },
        ]}
      >
        <div className="w-full max-w-xl self-center">
          <IpSearch key={query} defaultValue={decodeURIComponent(query)} />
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

  return (
    <>
      <JsonLd
        id="ip-jsonld"
        data={breadcrumbJsonLd([
          { name: "Home", path: "/" },
          { name: "IP Lookup", path: "/ip" },
          { name: lookup.ip, path: `/ip/${encodeURIComponent(lookup.ip)}` },
        ])}
      />

      <IpHeader lookup={lookup} search={<IpSearch key={lookup.ip} defaultValue={lookup.ip} />} />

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
          <SharePanel url={absoluteUrl(`/ip/${encodeURIComponent(lookup.ip)}`)} linkLabel="IP link" />
        </div>
      </div>
    </>
  );
}
