import { EntityHeader } from "@/components/ui/entity-header";
import type { Cape } from "mcutils-js-api";
import { imageUrl } from "mcutils-js-api";
import Image from "next/image";

export interface CapeHeaderProps {
  cape: Cape;
}

export default function CapeHeader({ cape }: CapeHeaderProps) {
  const name = cape.name ?? "Unknown Cape";

  return (
    <EntityHeader
      media={
        <Image
          src={imageUrl(cape.parts.FRONT, { size: 128 })}
          alt={`${name} preview`}
          width={64}
          height={64}
          className="pixelated size-full object-contain"
          priority
        />
      }
      title={name}
    />
  );
}
