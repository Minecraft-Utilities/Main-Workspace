import { type ClassValue } from "clsx";

import { cn } from "@/common/utils";

interface CardProps {
  children: React.ReactNode;
  className?: ClassValue;
}

interface CardHeaderProps {
  children: React.ReactNode;
  className?: ClassValue;
}

export function CardHeader({ children, className }: CardHeaderProps) {
  return (
    <div
      className={cn(
        "border-border text-foreground flex h-11 shrink-0 items-center gap-2 border-b px-4 text-sm font-semibold",
        className
      )}
    >
      {children}
    </div>
  );
}

interface CardContentProps {
  children: React.ReactNode;
  className?: ClassValue;
}

export function CardContent({ children, className }: CardContentProps) {
  return <div className={cn("p-4", className)}>{children}</div>;
}

export default function Card({ children, className }: CardProps) {
  return (
    <div className={cn("bg-card border-border shadow-surface flex flex-col rounded-lg border", className)}>
      {children}
    </div>
  );
}
