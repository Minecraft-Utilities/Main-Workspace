import { EntityHeader } from "@/components/ui/entity-header";
import type { Skin } from "mcutils-js-api";
import { imageUrl } from "mcutils-js-api";
import Image from "next/image";

export interface SkinHeaderProps {
  skin: Skin;
}

export default function SkinHeader({ skin }: SkinHeaderProps) {
  const name = skin.firstSeenUsing ? `${skin.firstSeenUsing}'s Skin` : "Minecraft Skin";

  return (
    <EntityHeader
      media={
        <Image
          src={imageUrl(skin.parts.HEAD_ISO, { size: 128 })}
          alt={`${name} render`}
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
