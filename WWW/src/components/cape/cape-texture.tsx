import DownloadFileButton from "@/components/ui/download-file-button";
import { DownloadIcon } from "lucide-react";
import Image from "next/image";

export interface CapeTextureProps {
  textureUrl: string;
  filename: string;
  capeName: string;
}

export default function CapeTexture({ textureUrl, filename, capeName }: CapeTextureProps) {
  return (
    <section className="bg-card border-border shadow-surface flex min-w-0 flex-col gap-4 rounded-lg border p-4">
      <div className="flex items-center justify-between gap-2">
        <h2 className="text-muted-foreground font-mono text-xs font-medium tracking-[0.12em] uppercase">
          Cape texture
        </h2>
        <DownloadFileButton href={textureUrl} filename={filename} label={`Download ${capeName} texture`}>
          <DownloadIcon className="size-4" />
        </DownloadFileButton>
      </div>
      <div className="bg-stage border-border flex items-center justify-center overflow-hidden rounded-md border p-2">
        <Image
          src={textureUrl}
          alt={`${capeName} texture`}
          width={64}
          height={32}
          unoptimized
          className="pixelated h-auto max-h-40 w-full object-contain"
        />
      </div>
      <p className="text-muted-foreground truncate font-mono text-[11px] leading-4" title={filename}>
        {filename}
      </p>
    </section>
  );
}
