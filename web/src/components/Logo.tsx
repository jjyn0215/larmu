/** Dawn bell shared with the static site's header. Decorative unless a label is supplied. */
export function Logo({ size = 32, label }: { size?: number; label?: string }) {
  return <img className="logo-mark" src="/site/logo.svg" width={size} height={size} alt={label ?? ''} />;
}
