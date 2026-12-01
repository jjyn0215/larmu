import icon from '../iconVersion.json';

/**
 * Dawn bell shared with the static site's header. Decorative unless a label is supplied. The `?v=` changes with the icon:
 * Cloudflare gives static files a 4-hour browser cache, so an address that stays the same keeps showing the old one.
 */
export const LOGO_SRC = `/site/logo.svg?v=${icon.version}`;

export function Logo({ size = 32, label }: { size?: number; label?: string }) {
  return <img className="logo-mark" src={LOGO_SRC} width={size} height={size} alt={label ?? ''} />;
}
