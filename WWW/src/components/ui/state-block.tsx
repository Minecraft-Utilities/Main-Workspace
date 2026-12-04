import { cn } from "@/common/utils";
import { CircleAlert, Inbox, SearchX, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";

type StateBlockVariant = "empty" | "not-found" | "error";

interface StateBlockProps {
  variant?: StateBlockVariant;
  title: ReactNode;
  description?: ReactNode;
  action?: ReactNode;
  className?: string;
}

const VARIANTS: Record<StateBlockVariant, { icon: LucideIcon; tint: string }> = {
  empty: { icon: Inbox, tint: "text-muted-foreground" },
  "not-found": { icon: SearchX, tint: "text-warning" },
  error: { icon: CircleAlert, tint: "text-danger" },
};

/** Empty, not-found and error panel shared by every page that can fail or have no data. */
export function StateBlock({ variant = "empty", title, description, action, className }: StateBlockProps) {
  const { icon: Icon, tint } = VARIANTS[variant];

  return (
    <div
      role={variant === "error" ? "alert" : "status"}
      className={cn(
        "bg-card border-border shadow-surface flex w-full flex-col items-center justify-center gap-3 rounded-lg border px-6 py-10 text-center",
        className
      )}
    >
      <Icon className={cn("size-5 shrink-0", tint)} aria-hidden />
      <div className="flex max-w-md flex-col items-center gap-1">
        <p className="text-foreground text-sm font-semibold">{title}</p>
        {description ? <p className="text-text-secondary text-sm leading-6">{description}</p> : null}
      </div>
      {action ? <div className="mt-1">{action}</div> : null}
    </div>
  );
}
