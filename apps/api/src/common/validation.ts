import { ParseUUIDPipe } from "@nestjs/common";
import { Transform } from "class-transformer";
import { Matches, registerDecorator, ValidateIf, type ValidationOptions } from "class-validator";
import { Temporal } from "temporal-polyfill";
import { DECIMAL_COLUMNS, type DecimalColumn } from "../db/schema/journal.js";

/**
 * A decimal as a string (never a JSON number, PLAN.md §2) that fits its column exactly: no more
 * whole digits or decimals than the column holds (db/schema DECIMAL_COLUMNS), so nothing is rounded
 * or cut on the way in.
 */
export function decimalPattern(column: DecimalColumn, signed = false): RegExp {
  const { precision, scale } = DECIMAL_COLUMNS[column];
  return new RegExp(`^${signed ? "-?" : ""}\\d{1,${precision - scale}}(\\.\\d{1,${scale}})?$`);
}

export const IsDecimalString = (column: DecimalColumn, options?: ValidationOptions & { signed?: boolean }) => {
  const { precision, scale } = DECIMAL_COLUMNS[column];
  const { signed = false, ...rest } = options ?? {};
  return Matches(decimalPattern(column, signed), {
    message: `$property must be a decimal string such as "${signed ? "-1.25" : "1.25"}", at most ${precision - scale} digits before the point and ${scale} after`,
    ...rest,
  });
};

/**
 * Optional, but never null: for fields whose column can't be null. Left out, the field is skipped;
 * sent as null, it is validated (and refused) like any other wrong value. `@IsOptional()` would let
 * null through to the database.
 */
export const IsOptionalNotNull = (options?: ValidationOptions) => ValidateIf((_object: object, value: unknown) => value !== undefined, options);

export const YMD = /^\d{4}-\d{2}-\d{2}$/;

/** A real calendar date, YYYY-MM-DD. */
export function IsPlainDate(options?: ValidationOptions) {
  return (object: object, propertyName: string) =>
    registerDecorator({
      name: "isPlainDate",
      target: object.constructor,
      propertyName,
      options: { message: `${propertyName} must be a date, YYYY-MM-DD`, ...options },
      validator: {
        validate: (value: unknown) => {
          if (typeof value !== "string" || !YMD.test(value)) return false;
          try {
            Temporal.PlainDate.from(value, { overflow: "reject" });
            return true;
          } catch {
            return false;
          }
        },
      },
    });
}

/** An IANA time zone name Temporal knows (Africa/Lagos, Europe/London). */
export function isTimeZone(value: unknown): value is string {
  if (typeof value !== "string" || !/^[A-Za-z_]+(\/[A-Za-z0-9_+-]+)*$/.test(value)) return false;
  try {
    Temporal.Now.zonedDateTimeISO(value);
    return true;
  } catch {
    return false;
  }
}

export function IsTimeZone(options?: ValidationOptions) {
  return (object: object, propertyName: string) =>
    registerDecorator({
      name: "isTimeZone",
      target: object.constructor,
      propertyName,
      options: { message: `${propertyName} must be an IANA time zone such as Africa/Lagos`, ...options },
      validator: { validate: isTimeZone },
    });
}

/** Query lists: `?id=a&id=b` or `?id=a,b` both become ["a", "b"]. */
export const ToArray = () =>
  Transform(({ value }: { value: unknown }) => {
    if (value == null || value === "") return undefined;
    const list = Array.isArray(value) ? value : [value];
    return list.flatMap((v) => String(v).split(",")).map((v) => v.trim()).filter((v) => v !== "");
  });

/** Query booleans: "true"/"false". */
export const ToBoolean = () =>
  Transform(({ value }: { value: unknown }) => (value === "true" || value === true ? true : value === "false" || value === false ? false : value));

/** Path ids: any UUID version (ours are v7). */
export const UUID = new ParseUUIDPipe();
