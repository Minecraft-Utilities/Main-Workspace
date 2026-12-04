import { serverDisplayName, type ServerEntry } from "@/common/server";
import { capitalize, formatNumberWithCommas } from "@/common/utils";
import type { BreadcrumbsItem } from "@/common/breadcrumbs";
import { BreakableText } from "@/components/breakable-text";
import { EntityHero } from "@/components/entity/entity-hero";
import { Server } from "lucide-react";
import Image from "next/image";

interface ServerHeaderProps {
  entry: ServerEntry;
  breadcrumbs: BreadcrumbsItem[];
}

export default function ServerHeader({ entry, breadcrumbs }: ServerHeaderProps) {
  const { edition, server } = entry;
  const favicon = entry.edition === "JAVA" ? entry.server.favicon?.base64 : undefined;
  const name = serverDisplayName(entry);

  return (
    <EntityHero
      title={<BreakableText text={name} />}
      breadcrumbs={breadcrumbs}
      art={
        favicon ? (
          <Image
            src={favicon}
            alt={`${name} server icon`}
            width={96}
            height={96}
            priority
            fetchPriority="high"
            className="pixelated size-16 rounded-md shadow-[0_6px_16px_rgba(0,0,0,0.4)] sm:size-20"
          />
        ) : (
          <Server className="text-text-faint size-12" aria-hidden />
        )
      }
      fields={[
        {
          label: "Players online",
          value: `${formatNumberWithCommas(server.players.online)}/${formatNumberWithCommas(server.players.max)}`,
        },
        { label: "Version", value: server.version.name },
        { label: "Edition", value: capitalize(edition.toLowerCase()) },
      ]}
    />
  );
}
