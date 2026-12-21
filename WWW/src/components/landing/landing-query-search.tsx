"use client";

import { skinHeadUrl } from "@/common/mc-utils";
import { useClientValue } from "@/common/use-client-value";
import Image from "next/image";
import { useEffect, useRef } from "react";
import QuerySearch, { type QuerySearchHandle } from "../lookup/query-search";
import { setHeroSearchPastNavbar } from "./hero-search-visibility";

interface Example {
  label: string;
  query: string;
  /** Java username whose head is shown beside the label; omitted for gamertags and servers. */
  head?: string;
}

const examples: Example[] = [
  { label: "Notch", query: "Notch", head: "Notch" },
  { label: "jeb_", query: "jeb_", head: "jeb_" },
  { label: "Dinnerbone", query: "Dinnerbone", head: "Dinnerbone" },
  { label: "ImFascinated", query: "ImFascinated", head: "ImFascinated" },
  { label: ".Fascinated4250", query: ".Fascinated4250" },
  { label: "hypixel.net", query: "hypixel.net" },
  { label: "2b2t.org", query: "2b2t.org" },
  { label: "play.cubecraft.net", query: "play.cubecraft.net" },
];

const VISIBLE_EXAMPLES = 3;

// Matches the navbar height (h-14) so the flag flips exactly when the search slides under it.
const NAVBAR_HEIGHT_PX = 56;

function pickRandomExamples(): Example[] {
  return [...examples].sort(() => Math.random() - 0.5).slice(0, VISIBLE_EXAMPLES);
}

const serverExamples = examples.slice(0, VISIBLE_EXAMPLES);
let clientExamples: Example[] | undefined;

/** Picks once per page load so repeated snapshot reads stay referentially stable. */
function getClientExamples(): Example[] {
  clientExamples ??= pickRandomExamples();
  return clientExamples;
}

export default function LandingQuerySearch() {
  const searchRef = useRef<QuerySearchHandle>(null);
  const wrapperRef = useRef<HTMLDivElement>(null);
  // The server snapshot is used during hydration so markup matches, then React swaps in the random pick.
  const visibleExamples = useClientValue(getClientExamples, serverExamples);

  useEffect(() => {
    const wrapper = wrapperRef.current;
    if (!wrapper) {
      return;
    }
    const observer = new IntersectionObserver(
      entries => {
        const entry = entries[0];
        if (entry) {
          setHeroSearchPastNavbar(!entry.isIntersecting);
        }
      },
      { rootMargin: `-${NAVBAR_HEIGHT_PX}px 0px 0px 0px` }
    );
    observer.observe(wrapper);
    return () => {
      observer.disconnect();
      setHeroSearchPastNavbar(false);
    };
  }, []);

  return (
    <div ref={wrapperRef} className="flex w-full max-w-xl flex-col items-center gap-3">
      <QuerySearch
        ref={searchRef}
        showSubmit
        placeholder="Search a player, gamertag, or server"
        className="h-12"
      />
      <div className="flex flex-wrap items-center justify-center gap-2">
        <span className="text-muted-foreground text-[13px] font-medium">Try</span>
        {visibleExamples.map(example => (
          <button
            key={example.label}
            type="button"
            onClick={() => searchRef.current?.submit(example.query)}
            className="border-border bg-control text-muted-foreground hover:bg-control-hover hover:text-foreground focus-visible:outline-ring inline-flex h-8 items-center gap-1.5 rounded-sm border px-2.5 text-[13px] font-medium transition-colors duration-[120ms] ease-out focus-visible:outline-2 focus-visible:outline-offset-2"
          >
            {example.head && (
              <Image
                unoptimized
                src={skinHeadUrl(example.head, 64, "HEAD_ISO")}
                alt=""
                width={20}
                height={20}
                className="pixelated size-5 object-contain"
              />
            )}
            {example.label}
          </button>
        ))}
      </div>
    </div>
  );
}
