import { EntityHeader } from "@/components/ui/entity-header";
import { imageUrl } from "mcutils-js-api";
import Image from "next/image";

export interface EntityPageHeaderProps {
  title: string;
  /** Render URL of the part shown in the header badge, resized here to the badge. */
  partUrl: string;
}

export default function EntityPageHeader({ title, partUrl }: EntityPageHeaderProps) {
  return (
    <EntityHeader
      media={
        <Image
          unoptimized
          src={imageUrl(partUrl, { size: 128 })}
          alt={`${title} preview`}
          width={64}
          height={64}
          className="pixelated size-full object-contain"
          priority
        />
      }
      title={title}
    />
  );
}
