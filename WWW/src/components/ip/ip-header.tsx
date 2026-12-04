import { isIpv6Address, largeFlagUrl } from "@/common/ip-utils";
import type { BreadcrumbsItem } from "@/common/breadcrumbs";
import { BreakableText } from "@/components/breakable-text";
import { EntityHero } from "@/components/entity/entity-hero";
import { CopyButton } from "@/components/ui/copy-button";
import { Globe } from "lucide-react";
import type { IpLookup } from "mcutils-js-api";
import Image from "next/image";
import type { ReactNode } from "react";
import { IpLocalTime } from "./ip-local-time";

interface IpHeaderProps {
  lookup: IpLookup;
  breadcrumbs: BreadcrumbsItem[];
  /** Lookup box shown on the breadcrumb row. */
  search: ReactNode;
}

export default function IpHeader({ lookup, breadcrumbs, search }: IpHeaderProps) {
  const { location } = lookup;
  const place = [location?.city, location?.region, location?.country].filter(Boolean).join(", ");

  return (
    <EntityHero
      title={
        <span className="inline-flex max-w-full items-center gap-2">
          <BreakableText text={lookup.ip} />
          <CopyButton variant="icon" value={lookup.ip} label="IP address" className="text-muted-foreground" />
        </span>
      }
      breadcrumbs={breadcrumbs}
      actions={search}
      art={
        location?.flagUrl ? (
          <Image
            src={largeFlagUrl(location.flagUrl)}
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
        { label: "IP version", value: isIpv6Address(lookup.ip) ? "IPv6" : "IPv4" },
      ]}
    />
  );
}
