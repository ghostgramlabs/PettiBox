#!/usr/bin/env node
// Packages only runtime extension files into a zip for the Chrome Web Store or, with --firefox,
// for Firefox Add-ons (addons.mozilla.org).
// Usage:
//   node pack.mjs [--out dist/pettibox-extension.zip] [--client-id <oauth-client-id>] [--key <public-key> | --strip-key]
//   node pack.mjs --firefox [--out dist/pettibox-firefox.zip]
import { readFileSync, writeFileSync, mkdirSync, readdirSync, statSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { deflateRawSync } from 'node:zlib';

const EXT_DIR = dirname(fileURLToPath(import.meta.url));
const RUNTIME_ENTRIES = [
  'manifest.json',
  'background.js',
  'browser.js',
  'drive.js',
  'popup.html',
  'popup.css',
  'popup-boot.js',
  'popup.js',
  'options.html',
  'options.js',
  'viewer.html',
  'viewer.js',
  'i18n',
  'icons',
  'sync',
];

const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let c = i;
    for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    t[i] = c >>> 0;
  }
  return t;
})();

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

// A fixed, valid date (1 Jan 1980, midnight) so the same files give the same
// ZIP. All-zero is not a real DOS date, and some unzip tools warn about it.
const DOS_DATE = (0 << 9) | (1 << 5) | 1;

function buildZip(files) {
  const locals = [];
  const centrals = [];
  let offset = 0;
  for (const { name, data } of files) {
    const nameBuf = Buffer.from(name, 'utf8');
    const compressed = deflateRawSync(data);
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6); // UTF-8 flag
    local.writeUInt16LE(8, 8); // deflate
    local.writeUInt16LE(DOS_DATE, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(compressed.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    locals.push(local, nameBuf, compressed);

    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0x0800, 8);
    central.writeUInt16LE(8, 10);
    central.writeUInt16LE(DOS_DATE, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(compressed.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt32LE(offset, 42);
    centrals.push(central, nameBuf);
    offset += local.length + nameBuf.length + compressed.length;
  }
  const centralBuf = Buffer.concat(centrals);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(files.length, 8);
  eocd.writeUInt16LE(files.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, centralBuf, eocd]);
}

function collectFiles(entry) {
  const full = join(EXT_DIR, entry);
  const st = statSync(full);
  if (!st.isDirectory()) return [full];
  const out = [];
  for (const name of readdirSync(full).sort()) {
    out.push(...collectFiles(join(entry, name)));
  }
  return out;
}

// Never change it: Firefox derives the Google sign-in address from it, and updates need it.
export const FIREFOX_ID = 'pettibox@ghostgramlabs.com';

/** The same extension as Firefox wants it described. Files are identical in both stores. */
export function firefoxManifest(chromeManifest) {
  const { key, oauth2, minimum_chrome_version, side_panel, options_page, ...manifest } = structuredClone(chromeManifest);
  return {
    ...manifest,
    background: { scripts: [manifest.background.service_worker], type: 'module' },
    permissions: manifest.permissions.filter((p) => p !== 'favicon' && p !== 'sidePanel'),
    options_ui: { page: options_page, open_in_tab: true },
    sidebar_action: {
      default_panel: side_panel.default_path,
      default_title: manifest.name,
      default_icon: manifest.action.default_icon,
      open_at_install: false,
    },
    // Ctrl+Shift+S takes a screenshot in Firefox.
    commands: {
      'save-page': { ...manifest.commands['save-page'], suggested_key: { default: 'Alt+Shift+S', mac: 'MacCtrl+Shift+S' } },
    },
    browser_specific_settings: {
      gecko: {
        id: FIREFOX_ID,
        strict_min_version: '140.0', // the first to show the data notice below when installing
        // All of it goes only to the user's own Google Drive and Google sign-in.
        data_collection_permissions: { required: ['browsingActivity', 'websiteContent', 'personallyIdentifyingInfo'] },
      },
    },
  };
}

export function packExtension({ outPath, clientId, key, stripKey = false, firefox = false } = {}) {
  let manifest = JSON.parse(readFileSync(join(EXT_DIR, 'manifest.json'), 'utf8'));
  if (clientId) {
    manifest.oauth2 ??= {};
    manifest.oauth2.client_id = clientId;
  }
  if (stripKey) delete manifest.key;
  else if (key) manifest.key = key;
  if (firefox) manifest = firefoxManifest(manifest);

  const files = [];
  for (const entry of RUNTIME_ENTRIES) {
    for (const full of collectFiles(entry)) {
      const name = relative(EXT_DIR, full).split('\\').join('/');
      const data = name === 'manifest.json'
        ? Buffer.from(JSON.stringify(manifest, null, 2) + '\n', 'utf8')
        : readFileSync(full);
      files.push({ name, data });
    }
  }
  files.sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
  const dest = resolve(EXT_DIR, outPath ?? `dist/pettibox-${firefox ? 'firefox' : 'extension'}-${manifest.version}.zip`);
  mkdirSync(dirname(dest), { recursive: true });
  const zip = buildZip(files);
  writeFileSync(dest, zip);
  return { dest, count: files.length, bytes: zip.length, files: files.map((f) => f.name) };
}

if (process.argv[1] && resolve(process.argv[1]) === resolve(fileURLToPath(import.meta.url))) {
  const args = process.argv.slice(2);
  const opts = {};
  for (let i = 0; i < args.length; i++) {
    if (args[i] === '--out') opts.outPath = args[++i];
    else if (args[i] === '--client-id') opts.clientId = args[++i];
    else if (args[i] === '--key') opts.key = args[++i];
    else if (args[i] === '--strip-key') opts.stripKey = true;
    else if (args[i] === '--firefox') opts.firefox = true;
    else throw new Error(`Unknown argument: ${args[i]}`);
  }
  const result = packExtension(opts);
  console.log(`Packed ${result.count} files (${result.bytes} bytes) -> ${result.dest}`);
}
