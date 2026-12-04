import { capitalize, formatNumberWithCommas } from "@/common/utils";
import { BreakableText } from "@/components/breakable-text";
import { EntityHero } from "@/components/entity/entity-hero";
import { Server } from "lucide-react";
import type { BedrockServer, JavaServer, Platform } from "mcutils-js-api";
import Image from "next/image";

interface ServerHeaderProps {
  server: JavaServer | BedrockServer;
  edition: Platform;
}

export default function ServerHeader({ server, edition }: ServerHeaderProps) {
  const favicon = edition === "JAVA" ? (server as JavaServer).favicon?.base64 : undefined;
  const name = server.registryEntry?.displayName ?? server.hostname;

  return (
    <EntityHero
      title={<BreakableText text={name} />}
      breadcrumbs={[{ label: "Home", href: "/" }, { label: name }]}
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
