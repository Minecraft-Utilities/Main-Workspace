import { formatDate } from "@/common/time-utils";
import { CopyButton } from "@/components/copy-button";
import TimeAgo from "@/components/time-ago";
import type { FullPlayer } from "mcutils-js-api";
import PlayerSection from "./player-section";

export interface PlayerUsernameHistoryProps {
  player: FullPlayer;
}

export default function PlayerUsernameHistory({ player }: PlayerUsernameHistoryProps) {
  const sorted = [...(player.usernameHistory ?? [])].sort(
    (a, b) => new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime()
  );

  return (
    <PlayerSection title="Name history" count={sorted.length}>
      {sorted.length === 0 ? (
        <p className="text-muted-foreground text-sm">
          We haven&apos;t recorded a username change for this player.
        </p>
      ) : (
        <ol className="flex max-h-80 flex-col gap-2 overflow-y-auto pr-1">
          {sorted.map((entry, index) => {
            const seenAt = new Date(entry.timestamp);
            // The oldest name's timestamp is when the player was first recorded, not when that name was seen.
            const isFirstName = index === sorted.length - 1;

            return (
              <li
                key={`${entry.newUsername}-${entry.timestamp}`}
                className="bg-background border-border flex min-h-11 items-center gap-3 rounded-md border px-3"
              >
                <span className="text-primary w-6 shrink-0 text-sm font-semibold tabular-nums">
                  {sorted.length - index}
                </span>
                <span className="text-foreground min-w-0 flex-1 truncate text-sm font-medium">
                  {entry.newUsername}
                </span>
                {!isFirstName && (
                  <span className="text-muted-foreground flex shrink-0 items-center gap-3 text-xs whitespace-nowrap tabular-nums">
                    <span className="hidden sm:inline">{formatDate(seenAt, "Do MMMM, YYYY HH:mm a")}</span>
                    <span className="min-w-24 text-right">
                      <TimeAgo date={seenAt} rounded />
                    </span>
                  </span>
                )}
                <CopyButton
                  variant="icon"
                  value={entry.newUsername}
                  label={`Copy ${entry.newUsername}`}
                  className="text-muted-foreground"
                />
              </li>
            );
          })}
        </ol>
      )}
    </PlayerSection>
  );
}
