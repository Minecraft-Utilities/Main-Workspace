"use client";

import { errorMessage } from "@/common/error-message";
import { isIpAddress } from "@/common/ip-utils";
import { mcUtilsApi } from "@/common/mc-utils";
import { cn } from "@/common/utils";
import { Button } from "@/components/ui/button";
import { InputGroup, InputGroupAddon, InputGroupInput } from "@/components/ui/input-group";
import { Globe, Loader2 } from "lucide-react";
import { useRouter } from "next/navigation";
import { useId, useState, type FormEvent } from "react";

const INVALID_ADDRESS = "That doesn't look like an IPv4 or IPv6 address.";

interface IpSearchProps {
  defaultValue?: string;
  /** Taller box that, like the home search, submits with Enter on desktop and shows its button only on mobile. */
  prominent?: boolean;
}

export default function IpSearch({ defaultValue = "", prominent = false }: IpSearchProps) {
  const router = useRouter();
  const errorId = useId();
  const [value, setValue] = useState(defaultValue);
  const [syncedDefaultValue, setSyncedDefaultValue] = useState(defaultValue);
  const [error, setError] = useState<string | undefined>(undefined);
  const [isLoading, setIsLoading] = useState(false);

  if (defaultValue !== syncedDefaultValue) {
    setSyncedDefaultValue(defaultValue);
    setValue(defaultValue);
    setError(undefined);
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const trimmed = value.trim();

    if (!isIpAddress(trimmed)) {
      setError(INVALID_ADDRESS);
      return;
    }

    setError(undefined);
    setIsLoading(true);

    try {
      const { error: lookupError } = await mcUtilsApi.ipLookup(trimmed);
      if (lookupError) {
        setError(errorMessage(lookupError));
        return;
      }
      router.push(`/ip/${encodeURIComponent(trimmed)}`);
    } finally {
      setIsLoading(false);
    }
  }

  return (
    <form role="search" onSubmit={onSubmit} className="flex w-full flex-col gap-2">
      <div className={cn("flex w-full items-center gap-2", prominent && "flex-col md:flex-row md:gap-0")}>
        <InputGroup className={cn("w-full", prominent && "h-12")}>
          <InputGroupAddon>
            {isLoading ? (
              <Loader2 className="text-muted-foreground size-4 animate-spin" aria-hidden />
            ) : (
              <Globe className="text-muted-foreground size-4" aria-hidden />
            )}
          </InputGroupAddon>
          <InputGroupInput
            value={value}
            onChange={event => {
              setValue(event.target.value);
              if (error) {
                setError(undefined);
              }
            }}
            placeholder="Enter an IPv4 or IPv6 address"
            aria-label="IP address"
            aria-invalid={!!error}
            aria-describedby={error ? errorId : undefined}
            aria-busy={isLoading}
            spellCheck={false}
            autoComplete="off"
            disabled={isLoading}
            className="text-base md:text-sm"
          />
        </InputGroup>
        <Button
          type="submit"
          className={cn("shrink-0", prominent && "w-full md:hidden")}
          disabled={isLoading}
        >
          Lookup
        </Button>
      </div>

      {error ? (
        <p id={errorId} role="alert" className="text-danger px-1 text-left text-xs leading-snug">
          {error}
        </p>
      ) : null}
    </form>
  );
}
