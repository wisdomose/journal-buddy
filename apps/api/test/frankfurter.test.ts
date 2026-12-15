import { describe, expect, it } from "vitest";
import { parseCurrencies, parseRates } from "../src/fx/frankfurter.js";

// Taken from real answers of api.frankfurter.dev on 15 Dec 2026 (trimmed).
const RATES = `[{"date":"2026-12-01","base":"EUR","quote":"JPY","rate":174.28},{"date":"2026-12-01","base":"EUR","quote":"USD","rate":1.0903},{"date":"2026-12-14","base":"EUR","quote":"BCH","rate":0.0058419},{"date":"2026-12-15","base":"EUR","quote":"AUD","rate":1.661}]`;
const CURRENCIES = `[{"iso_code":"AAVE","iso_numeric":null,"name":"Aave","symbol":"AAVE","type":"crypto","start_date":"2020-10-10","end_date":"2026-12-14"},{"iso_code":"AED","iso_numeric":"784","name":"United Arab Emirates Dirham","symbol":"د.إ","type":"currency","start_date":"1992-03-25","end_date":"2026-12-15"}]`;

describe("Frankfurter v2 parsing", () => {
  it("reads /v2/rates rows, keeping each rate's exact digits", () => {
    expect(parseRates(RATES)).toEqual([
      { date: "2026-12-01", base: "EUR", quote: "JPY", rate: "174.28" },
      { date: "2026-12-01", base: "EUR", quote: "USD", rate: "1.0903" },
      { date: "2026-12-14", base: "EUR", quote: "BCH", rate: "0.0058419" },
      { date: "2026-12-15", base: "EUR", quote: "AUD", rate: "1.661" },
    ]);
  });

  it("keeps digits a float would lose", () => {
    const [row] = parseRates(`[{"date":"2026-12-01","base":"EUR","quote":"USD","rate":1.08500000000000000001}]`);
    expect(row!.rate).toBe("1.08500000000000000001");
  });

  it("reads an empty answer as no rows", () => {
    expect(parseRates("[]")).toEqual([]);
  });

  it("refuses an answer that is not the documented shape", () => {
    expect(() => parseRates(`{"amount":1,"base":"EUR","date":"2026-12-01","rates":{"USD":1.09}}`)).toThrow();
    expect(() => parseRates(`[{"date":"2026-12-01","base":"EUR","quote":"USD","rate":"1.09"}]`)).toThrow();
    expect(() => parseRates(`[{"date":"01/12/2026","base":"EUR","quote":"USD","rate":1.09}]`)).toThrow();
    expect(() => parseRates(`[{"date":"2026-12-01","base":"EUR","quote":"USD","rate":-1.09}]`)).toThrow();
  });

  it("reads /v2/currencies codes", () => {
    expect(parseCurrencies(CURRENCIES)).toEqual(["AAVE", "AED"]);
  });
});
