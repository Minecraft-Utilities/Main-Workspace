import * as React from "react";

import { cn } from "@/common/utils";

function Textarea({ className, ...props }: React.ComponentProps<"textarea">) {
  return (
    <textarea
      data-slot="textarea"
      className={cn(
        "placeholder:text-text-faint selection:bg-primary selection:text-primary-foreground border-input bg-control flex field-sizing-content min-h-16 w-full rounded-sm border px-3 py-2 text-base transition-[color,background-color,border-color,box-shadow] duration-[120ms] outline-none disabled:cursor-not-allowed disabled:opacity-50 md:text-sm",
        "focus-visible:border-ring focus-visible:outline-ring focus-visible:outline-2 focus-visible:outline-offset-2",
        "aria-invalid:border-danger aria-invalid:outline-danger",
        className
      )}
      {...props}
    />
  );
}

export { Textarea };
