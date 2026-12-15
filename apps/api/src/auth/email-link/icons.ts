/**
 * Two Lucide icons for the browser fallback pages, copied from lucide-static 1.91.0
 * (icons/smartphone.svg, icons/clock.svg; ISC licence). The app draws the same glyphs from its own
 * Lucide package; these pages are the only HTML the API serves, so the package itself (77 MB) isn't
 * shipped in the image for two icons.
 */
const svg = (body: string) =>
  `<svg xmlns="http://www.w3.org/2000/svg" width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${body}</svg>`;

export const SMARTPHONE_ICON = svg('<rect x="6" y="2" width="12" height="20" rx="2" ry="2" /><path d="M12 18h.01" />');
export const CLOCK_ICON = svg('<circle cx="12" cy="12" r="10" /><path d="M12 6v6l4 2" />');
