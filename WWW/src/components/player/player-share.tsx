import { CopyButton } from "@/components/copy-button";
import PlayerSection from "./player-section";

export interface PlayerShareProps {
  url: string;
}

export default function PlayerShare({ url }: PlayerShareProps) {
  return (
    <PlayerSection title="Share">
      <div className="bg-control border-border flex h-10 items-center gap-1 rounded-md border pl-3">
        <input
          readOnly
          value={url}
          aria-label="Profile link"
          className="text-foreground h-full min-w-0 flex-1 bg-transparent py-0 font-mono text-xs outline-none"
        />
        <CopyButton variant="icon" value={url} label="Copy profile link" className="text-muted-foreground" />
      </div>
    </PlayerSection>
  );
}
