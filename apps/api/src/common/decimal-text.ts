/** `numeric` columns come back padded to their scale; this drops the padding (100000.00000000 → 100000, 1.0850 → 1.085). */
export function trimDecimal(value: string): string {
  return value.includes(".") ? value.replace(/\.?0+$/, "") : value;
}
