import { CopyButton } from "@/components/copy-button";
import { Panel } from "@/components/ui/panel";

export interface SharePanelProps {
  url: string;
  /** Accessible name for the read-only link field, e.g. "Profile link". */
  linkLabel?: string;
  title?: string;
}

/** Copyable page link, shared by every entity page that offers one. */
export function SharePanel({ url, linkLabel = "Share link", title = "Share" }: SharePanelProps) {
  const copyLabel = "Copy " + linkLabel.toLowerCase();

  return (
    <Panel title={title}>
      <div className="bg-control border-border flex h-10 items-center gap-1 rounded-md border pl-3">
        <input
          readOnly
          value={url}
          aria-label={linkLabel}
          className="text-foreground h-full min-w-0 flex-1 bg-transparent py-0 font-mono text-xs outline-none"
        />
        <CopyButton variant="icon" value={url} label={copyLabel} className="text-muted-foreground" />
      </div>
    </Panel>
  );
}
