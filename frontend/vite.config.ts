import { defineConfig, type Plugin } from 'vite';
import react from '@vitejs/plugin-react';
import { fileURLToPath } from 'node:url';

// In development the API runs on :8085 (override with CIMS_API_URL). The proxy keeps the browser
// on one origin, and "localhost" is mapped to the DEMO institution by the backend's tenant_domains.
// 127.0.0.1 is used instead of "localhost" because Node on Windows resolves localhost to IPv6 (::1).
const apiUrl = process.env.CIMS_API_URL ?? 'http://127.0.0.1:8085';

// The React plugin pre-bundles `<jsxImportSource>/jsx-runtime` and `/jsx-dev-runtime` as if they were a package. Ours
// (src/locale) is app code that shares i18n and the dictionary with the rest of the app: bundled separately it would be
// a second copy that misses language changes and dictionary edits. Vite 8 lets the plugin's include win over
// optimizeDeps.exclude, so the entries are taken out of the include list here, after the plugin has added them.
const LOCALE_RUNTIME = /^cims-jsx(\/|$)/;
const keepLocaleRuntimeInApp: Plugin = {
  name: 'cims:keep-locale-runtime-in-app',
  enforce: 'post',
  config(config) {
    if (config.optimizeDeps?.include) config.optimizeDeps.include = config.optimizeDeps.include.filter((d) => !LOCALE_RUNTIME.test(d));
  },
};

// The service worker (public/sw.js) keeps every built file so the installed student app opens any of its pages without a network
// (b109): the build writes the list of files, and a version that changes with them, to sw-assets.json.
const swAssets: Plugin = {
  name: 'cims:sw-assets',
  apply: 'build',
  generateBundle(_, bundle) {
    // the back-office, console and family apps (and the back-office's Kiswahili) are not the student's: left to load when used;
    // b357: nor the PDF viewer (1.6 MB), loaded the first time a PDF is shown
    // b418: the back-office now loads page by page, so its pages are separate files: the student keeps only the scripts the
    // student-side apps can reach from the entry without passing through the back-office, the console, the family app or the PDF viewer
    const skip = (f: string) => /^assets\/(StaffApp|PlatformApp|FamilyApp|staff-sw)-/.test(f) || /^assets\/pdf[-.]/.test(f);
    const reach = new Set<string>();
    const todo = Object.values(bundle).filter((c) => c.type === 'chunk' && c.isEntry).map((c) => c.fileName);
    while (todo.length) {
      const f = todo.pop()!;
      if (reach.has(f) || skip(f)) continue;
      reach.add(f);
      const c = bundle[f];
      if (c && c.type === 'chunk') todo.push(...c.imports, ...c.dynamicImports);
    }
    const files = Object.keys(bundle).filter((f) => /\.(css|woff2|svg|png)$/.test(f) ? !skip(f) : reach.has(f) && f.endsWith('.js'))
      .sort().map((f) => `/${f}`);
    let h = 0;
    for (const f of files) for (let i = 0; i < f.length; i++) h = (h * 31 + f.charCodeAt(i)) | 0;
    this.emitFile({ type: 'asset', fileName: 'sw-assets.json', source: JSON.stringify({ version: (h >>> 0).toString(36), files }) });
  },
};

export default defineConfig({
  // our components' JSX goes through src/locale/jsx-runtime, which puts the back-office into Kiswahili when chosen (BR-40)
  plugins: [react({ jsxImportSource: 'cims-jsx' }), keepLocaleRuntimeInApp, swAssets],
  resolve: {
    alias: [
      { find: /^cims-jsx$/, replacement: fileURLToPath(new URL('./src/locale/index.ts', import.meta.url)) },
      { find: /^cims-jsx\//, replacement: fileURLToPath(new URL('./src/locale/', import.meta.url)) },
    ],
  },
  optimizeDeps: { exclude: ['cims-jsx', 'cims-jsx/jsx-runtime', 'cims-jsx/jsx-dev-runtime'] },
  server: {
    port: 5173,
    // /p/ is the short programme link people share: the backend serves its preview card (Facebook, WhatsApp)
    proxy: { '/api': { target: apiUrl, changeOrigin: false }, '/p/': { target: apiUrl, changeOrigin: false } },
  },
});
