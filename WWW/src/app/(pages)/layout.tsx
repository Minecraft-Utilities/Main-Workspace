import RouteBackground from "@/components/route-background";

export default function PagesLayout({ children }: { children: React.ReactNode }) {
  return (
    <>
      <RouteBackground />
      {children}
    </>
  );
}
