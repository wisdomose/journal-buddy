import swc from "unplugin-swc";
import { defineConfig } from "vitest/config";

// SWC rather than esbuild so Nest's decorator metadata (constructor injection by type) is emitted.
export default defineConfig({
  plugins: [swc.vite({ module: { type: "es6" } })],
  test: {
    include: ["test/**/*.test.ts", "src/**/*.test.ts"],
    testTimeout: 30_000,
    hookTimeout: 60_000,
    fileParallelism: false,
  },
});
