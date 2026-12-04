import Card from "@/components/ui/card";
import DownloadFileButton from "@/components/ui/download-file-button";
import { DownloadIcon } from "lucide-react";
import Image from "next/image";

export interface EntityPreviewCardProps {
  renderUrl: string;
  alt: string;
  /** Adds a download button over the render when the texture is not offered elsewhere on the page. */
  download?: { href: string; filename: string; label: string };
}

export default function EntityPreviewCard({ renderUrl, alt, download }: EntityPreviewCardProps) {
  return (
    <Card className="w-full overflow-hidden p-0">
      <div className="bg-stage relative flex min-h-105 items-center justify-center bg-[radial-gradient(circle_at_50%_42%,var(--stage-highlight),var(--stage)_72%)] p-4">
        <Image
          src={renderUrl}
          alt={alt}
          width={452}
          height={768}
          unoptimized
          className="pixelated h-96 w-auto max-w-full object-contain"
        />
        {download ? (
          <div className="absolute top-2 right-2">
            <DownloadFileButton href={download.href} filename={download.filename} label={download.label}>
              <DownloadIcon className="size-4" />
            </DownloadFileButton>
          </div>
        ) : null}
      </div>
    </Card>
  );
}
