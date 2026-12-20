import '@fontsource/inter/400.css';
import TopNotices from './components/TopNotices';
import NewVersion from './components/NewVersion';
import '@fontsource/inter/600.css';
import '@fontsource/sora/600.css';
import '@fontsource/sora/700.css';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import App from './App';
import { SessionProvider } from './auth/session';
import { InstitutionProvider } from './components/InstitutionContext';
import { GlobalProgress, UploadProgress } from './components/Progress';
import { BackgroundJobs } from './components/JobProgress';
import { FieldPredictor } from './components/FieldPredictor';
import i18n from './i18n';
import { loadUiDictionary } from './locale/dictionary';
import { captureInstallPrompt } from './components/AppInstall';
import { isInstalled } from './api/offline';

// the browser offers to install the app once, early: keep the offer for the student home page's Install button
captureInstallPrompt();

const queryClient = new QueryClient({
  defaultOptions: { queries: { retry: 1, refetchOnWindowFocus: false } },
});

// b418: pages load in parts; after a new release the parts an open tab knew are gone, so a page that cannot load its part
// reloads once to get the new release (not more than once a minute, so a real network failure does not loop)
// b434: a part cancelled because the person is already leaving the page (a link clicked while it loaded) is not a new release:
// reloading then cut short the page they were going to (seen in Firefox and WebKit as an interrupted navigation)
let leaving = false;
window.addEventListener('beforeunload', () => { leaving = true; });
window.addEventListener('pagehide', () => { leaving = true; });
window.addEventListener('pageshow', () => { leaving = false; });
window.addEventListener('vite:preloadError', (e) => {
  if (leaving) {
    e.preventDefault(); // the page is going away anyway: no error, no reload
    return;
  }
  try {
    const last = Number(sessionStorage.getItem('cims-reloaded-at') ?? 0);
    if (Date.now() - last < 60_000) return;
    sessionStorage.setItem('cims-reloaded-at', String(Date.now()));
  } catch {
    return;
  }
  e.preventDefault();
  window.location.reload();
});

// a saved choice of Kiswahili: fetch the back-office dictionary before the first screen
const ready = i18n.language === 'sw' ? loadUiDictionary() : Promise.resolve();

ready.then(() => ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <QueryClientProvider client={queryClient}>
      <GlobalProgress />
      <SessionProvider>
        <BrowserRouter>
          <InstitutionProvider>
            <App />
            <TopNotices />
            <NewVersion />
            <BackgroundJobs />
            <UploadProgress />
            <FieldPredictor />
          </InstitutionProvider>
        </BrowserRouter>
      </SessionProvider>
    </QueryClientProvider>
  </React.StrictMode>,
));

// Installable app (FR-STU-01): the service worker is registered in production builds only, so development always runs fresh code.
if (import.meta.env.PROD && 'serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => { /* the portal works without it */ });
    // the installed app (the student's own phone) keeps all of its pages for when there is no network (b109); a browser tab does not,
    // so someone just applying does not download the whole app
    if (isInstalled()) navigator.serviceWorker.ready.then((r) => r.active?.postMessage({ type: 'keep-app' })).catch(() => undefined);
  });
}
