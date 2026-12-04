import { BreakableText } from "@/components/breakable-text";
import { CopyButton } from "@/components/copy-button";
import { EntityHero } from "@/components/entity/entity-hero";
import { Globe } from "lucide-react";
import type { IpLookup } from "mcutils-js-api";
import Image from "next/image";
import type { ReactNode } from "react";
import { IpLocalTime } from "./ip-local-time";

export interface IpHeaderProps {
  lookup: IpLookup;
  /** Lookup box shown on the breadcrumb row. */
  search: ReactNode;
}

export default function IpHeader({ lookup, search }: IpHeaderProps) {
  const { location } = lookup;
  const place = [location?.city, location?.region, location?.country].filter(Boolean).join(", ");

  return (
    <EntityHero
      title={
        <span className="inline-flex max-w-full items-center gap-2">
          <BreakableText text={lookup.ip} />
          <CopyButton
            variant="icon"
            value={lookup.ip}
            label="Copy IP address"
            className="text-muted-foreground"
          />
        </span>
      }
      breadcrumbs={[{ label: "Home", href: "/" }, { label: "IP Lookup", href: "/ip" }, { label: lookup.ip }]}
      actions={search}
      art={
        location?.flagUrl ? (
          <Image
            src={location.flagUrl.replace("/w20/", "/w160/")}
            alt={`Flag of ${location.country}`}
            width={160}
            height={107}
            priority
            className="h-16 w-auto rounded-md shadow-[0_6px_16px_rgba(0,0,0,0.4)] sm:h-20"
          />
        ) : (
          <Globe className="text-text-faint size-12" aria-hidden />
        )
      }
      fields={[
        ...(place ? [{ label: "Location", value: place }] : []),
        ...(location?.timeZone
          ? [{ label: "Local time", value: <IpLocalTime timeZone={location.timeZone} /> }]
          : []),
        { label: "IP version", value: lookup.ip.includes(":") ? "IPv6" : "IPv4" },
      ]}
    />
  );
}
