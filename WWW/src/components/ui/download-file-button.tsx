"use client";

import { Loader2 } from "lucide-react";
import { useState } from "react";
import { toast } from "sonner";
import { Button } from "./button";
import SimpleTooltip from "./simple-tooltip";

export interface DownloadFileButtonProps {
  children: React.ReactNode;
  href: string;
  filename?: string;
  /** Accessible name, also shown as the tooltip. */
  label: string;
}

/** Last path segment of the href, so a missing filename never becomes a full URL. */
function filenameFromHref(href: string) {
  const path = href.split("?")[0].split("#")[0];
  return path.split("/").filter(Boolean).pop() ?? "download";
}

export default function DownloadFileButton({ children, href, filename, label }: DownloadFileButtonProps) {
  const [isDownloading, setIsDownloading] = useState(false);

  async function handleDownload() {
    setIsDownloading(true);
    let objectUrl: string | null = null;

    try {
      const response = await fetch(href);
      if (!response.ok) {
        throw new Error("Download failed with status " + response.status);
      }
      const blob = await response.blob();
      objectUrl = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = objectUrl;
      anchor.download = filename ?? filenameFromHref(href);
      anchor.click();
      anchor.remove();
    } catch {
      toast.error("Download failed");
    } finally {
      if (objectUrl) {
        URL.revokeObjectURL(objectUrl);
      }
      setIsDownloading(false);
    }
  }

  return (
    <SimpleTooltip display={label} className="w-auto">
      <Button
        variant="outline"
        size="icon"
        aria-label={label}
        onClick={handleDownload}
        disabled={isDownloading}
      >
        {isDownloading ? <Loader2 className="size-4 animate-spin" /> : children}
      </Button>
    </SimpleTooltip>
  );
}
