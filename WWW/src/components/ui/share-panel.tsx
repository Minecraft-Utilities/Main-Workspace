import { Panel } from "@/components/ui/panel";
import { CopyButton } from "./copy-button";

export interface SharePanelProps {
  url: string;
  /** Accessible name for the read-only link field, e.g. "Profile link". */
  linkLabel?: string;
}

/** Copyable page link, shared by every entity page that offers one. */
export function SharePanel({ url, linkLabel = "Share link" }: SharePanelProps) {
  return (
    <Panel title="Share">
      <div className="bg-control border-border flex h-10 items-center gap-1 rounded-md border pl-3">
        <input
          readOnly
          value={url}
          aria-label={linkLabel}
          className="text-foreground h-full min-w-0 flex-1 bg-transparent py-0 font-mono text-xs outline-none"
        />
        <CopyButton variant="icon" value={url} label={linkLabel} className="text-muted-foreground" />
      </div>
    </Panel>
  );
}
