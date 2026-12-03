import Background from "@/components/background";

export default function StatusLayout({ children }: { children: React.ReactNode }) {
  return (
    <>
      <Background />
      {children}
    </>
  );
}
