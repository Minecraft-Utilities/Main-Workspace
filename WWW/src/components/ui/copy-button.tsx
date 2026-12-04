"use client";

import { Button } from "@/components/ui/button";
import { copyLabelText, useCopyToClipboard } from "@/components/ui/use-copy-to-clipboard";
import { CheckIcon, CopyIcon } from "lucide-react";
import type { ReactNode } from "react";

type CopyButtonVariant = "icon" | "text";

interface CopyButtonProps {
  value: string;
  /** What is being copied, used to build the accessible name ("Copy <label>"). */
  label: string;
  variant?: CopyButtonVariant;
  children?: ReactNode;
  className?: string;
}

export function CopyButton({ value, label, variant = "icon", children, className }: CopyButtonProps) {
  const { copied, copy } = useCopyToClipboard();
  const accessibleName = copyLabelText(label);

  function handleCopy() {
    void copy(value, label);
  }

  if (variant === "icon") {
    return (
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        aria-label={accessibleName}
        onClick={handleCopy}
        className={className}
      >
        {copied ? <CheckIcon className="size-4" /> : <CopyIcon className="size-4" />}
      </Button>
    );
  }

  return (
    <Button
      type="button"
      variant="outline"
      aria-label={accessibleName}
      onClick={handleCopy}
      className={className}
    >
      {copied ? <CheckIcon className="size-4" /> : <CopyIcon className="size-4" />}
      <span>{children ?? accessibleName}</span>
    </Button>
  );
}
