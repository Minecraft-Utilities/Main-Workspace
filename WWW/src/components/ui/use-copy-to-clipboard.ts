"use client";

import { useEffect, useRef, useState } from "react";
import { toast } from "sonner";

/** Accessible name and toast text for a copy control, so every copy label is cased the same way. */
export function copyLabelText(label: string) {
  return "Copy " + label;
}

/**
 * Clipboard state shared by every copy control: flashes the copied icon for 1.2s and reports
 * success or failure through the toast layer.
 */
export function useCopyToClipboard() {
  const [copied, setCopied] = useState(false);
  const resetTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    return () => {
      if (resetTimer.current) {
        clearTimeout(resetTimer.current);
      }
    };
  }, []);

  async function copy(value: string, label: string) {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      if (resetTimer.current) {
        clearTimeout(resetTimer.current);
      }
      resetTimer.current = setTimeout(() => setCopied(false), 1200);
      toast.success("Copied " + label);
    } catch {
      setCopied(false);
      toast.error("Failed to copy");
    }
  }

  return { copied, copy };
}
