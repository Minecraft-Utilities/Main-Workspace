import { formatNumberWithCommas } from "@/common/utils";
import { UserIcon } from "lucide-react";

/** Owner count inside a card that already announces the same number through its link. */
export default function OwnerCount({ count }: { count: number }) {
  return (
    <div className="flex items-center gap-1 tabular-nums" aria-hidden>
      <UserIcon className="text-primary size-3.5" />
      <span className="text-muted-foreground text-xs">{formatNumberWithCommas(count)}</span>
    </div>
  );
}
