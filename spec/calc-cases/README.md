Shared calculation cases (PLAN.md §5). Each file is one area: inputs, expected outputs, and a `rounding`
header that states the formula, the order of operations and how each result is rounded. Expected values
were written by hand from those definitions.

- `platforms` says who runs the file: the API runs all of them (`apps/api/test/calc-cases.test.ts`); the
  Android unit tests run the ones marked `android` (`CalcCasesTest`), reading this folder in place.
- Decimals are strings and compare by value. `null` means "no value" (no target, nothing to size, …).
- Changing a formula means changing both copies and adding a case here, in one pull request.
