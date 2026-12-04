import Background from "@/components/background";

export default function IpLayout({ children }: { children: React.ReactNode }) {
  return (
    <>
      <Background />
      {children}
    </>
  );
}
