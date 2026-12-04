import { getRealIp } from "@/common/ip-utils";
import { buildMetadata } from "@/common/seo";
import IpSearch from "@/components/ip/ip-search";
import { PageShell } from "@/components/page-shell";
import { Metadata } from "next";
import { headers } from "next/headers";
import Link from "next/link";

export const metadata: Metadata = buildMetadata({
  title: "IP Lookup",
  description: "Look up the location, time zone, and network of any IPv4 or IPv6 address.",
  path: "/ip",
});

export const dynamic = "force-dynamic";

const EXAMPLES = ["8.8.8.8", "1.1.1.1", "2606:4700:4700::1111"];

export default async function IpIndexPage() {
  const yourIp = getRealIp(await headers());
  const examples = Array.from(new Set([...(yourIp ? [yourIp] : []), ...EXAMPLES]));

  return (
    <PageShell breadcrumbs={[{ label: "Home", href: "/" }, { label: "IP Lookup" }]}>
      <header className="flex w-full flex-col items-center gap-6 pt-6 text-center">
        <div className="flex max-w-2xl flex-col items-center gap-3">
          <h1 className="text-foreground text-[28px] leading-[34px] font-[650] tracking-[-0.03em] sm:text-[32px] sm:leading-[38px] md:text-[42px] md:leading-[48px]">
            IP Lookup
          </h1>
          <p className="text-text-secondary text-base leading-relaxed sm:text-lg">
            Location, network & local time for any IP address.
          </p>
        </div>

        <div className="w-full max-w-xl">
          <IpSearch prominent />
        </div>

        <div className="flex flex-wrap items-center justify-center gap-2">
          <span className="text-muted-foreground text-[13px] font-medium">Try</span>
          {examples.map(ip => (
            <Link
              key={ip}
              href={`/ip/${encodeURIComponent(ip)}`}
              className="border-border bg-control text-muted-foreground hover:bg-control-hover hover:text-foreground focus-visible:outline-ring inline-flex h-8 items-center rounded-sm border px-2.5 text-[13px] font-medium transition-colors duration-[120ms] ease-out focus-visible:outline-2 focus-visible:outline-offset-2"
            >
              {ip === yourIp ? `Your IP (${ip})` : ip}
            </Link>
          ))}
        </div>
      </header>
    </PageShell>
  );
}
