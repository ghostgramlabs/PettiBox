// The one place that tells Firefox from Chrome and its relatives. Everything else checks for the
// feature it needs (sidebarAction, sidePanel…), so both stores ship the same files.

/** Only Firefox has runtime.getBrowserInfo. */
export const isFirefox = typeof globalThis.browser?.runtime?.getBrowserInfo === 'function';

/** This browser's name in copy, and until the user picks another one on the sync devices list. */
export const BROWSER_NAME = isFirefox ? 'Firefox' : 'Chrome';
