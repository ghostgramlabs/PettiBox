import * as i18n from './i18n/index.js';

globalThis.PettiI18n = i18n;
await i18n.init();
await import('./popup.js');
