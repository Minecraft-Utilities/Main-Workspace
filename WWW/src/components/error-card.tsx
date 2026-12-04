import { errorMessage, isApiErrorMessage } from "@/common/error-message";
import { cn } from "@/common/utils";
import { StateBlock } from "@/components/ui/state-block";
import type { ErrorResponse } from "mcutils-js-api";
import type { ReactNode } from "react";

export interface ErrorCardProps {
  title: string;
  message?: ReactNode;
  /**
   * Structured API error. When set it takes precedence over message and is mapped to human copy,
   * so backend text never reaches the page.
   */
  error?: ErrorResponse | Error | number | string;
  action?: ReactNode;
  className?: string;
}

export function ErrorCard({ title, message, error, action, className }: ErrorCardProps) {
  const body =
    error !== undefined
      ? errorMessage(error)
      : typeof message === "string" && isApiErrorMessage(message)
        ? errorMessage(message)
        : message;

  return (
    <StateBlock
      variant="error"
      title={title}
      description={body}
      action={action}
      className={cn("max-w-xl", className)}
    />
  );
}
