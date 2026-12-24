// The extension's side of "Sync between devices". The browser is just another
// device: it keeps its own merged copy of the library, merges in every other
// device's files from Drive, and publishes its own 16 files. Nothing is ever
// deleted; a delete here moves a save to Recently deleted, as on the phone.
//
// Storage and Drive come in as interfaces so the same code runs in Chrome
// (chrome.storage.local, Google Drive) and in tests (memory, a fake Drive).
//   store:     { get(keys: string[]) -> Promise<object>, set(items: object) -> Promise<void> }
//   transport: { open() -> Promise<Session|null> }
//   Session:   { list(), read(file), write(name, json, existingId), accountEmail() }

import {
  F, KIND_COLLECTION, KIND_ITEM, HybridClock, merge, diff, value, trashedAt, isGone, isTrashed,
  presentTags, presentFiles, maxTs, shardOf, alternatives, Write, fold, foldPlan,
} from './model.js';
import { userDotsOf, covers as coversDot } from './model.js';
import { encodeRecord, decodeRecord, encodeShard, decodeShard, SyncFormatError } from './codec.js';

export const INTERVALS = [
  { id: 'MINUTES_15', label: '15 min', minutes: 15 },
  { id: 'MINUTES_30', label: '30 min', minutes: 30 },
  { id: 'HOUR_1', label: '1 hour', minutes: 60 },
  { id: 'HOURS_3', label: '3 hours', minutes: 180 },
  { id: 'DAILY', label: 'Daily', minutes: 1440 },
  { id: 'WEEKLY', label: 'Weekly', minutes: 10080 },
  // No background syncing; it still syncs when the popup opens and after edits.
  { id: 'MANUAL', label: 'Only while in use', minutes: 0 },
];

const META = 'meta';
/** More removals than this in one round wait for the user (as on the phones). */
const MASS_LIMIT = 25;
/** In a small library, at least this many removals, taking more than half of it, wait too. */
const MASS_MIN = 10;
/** How long a save removed for good elsewhere stays restorable here. */
const GONE_KEEP_MS = 30 * 24 * 60 * 60 * 1000;

/** On the shelf: a live, unarchived save (what a removal takes away). */
function onShelf(r) {
  return r.kind === KIND_ITEM && !isGone(r) && !isTrashed(r) && value(r, F.ARCH) !== true;
}
const shardKey = (n) => 'shard:' + n;
const recKey = (kind, id) => kind + ':' + id;
const SHARD_KEYS = Array.from({ length: 16 }, (_, n) => shardKey(n));

export function shardName(device, shard) {
  return `d-${device}-${shard.toString(16)}.json.gz`;
}

export function deviceOf(name) {
  const m = /^d-([0-9a-f]{8,32})-([0-9a-f])\.json\.gz$/.exec(name);
  return m ? m[1] : null;
}

/** Which of the device's 16 files a file name is, or null. */
export function shardOfName(name) {
  const m = /^d-[0-9a-f]{8,32}-([0-9a-f])\.json\.gz$/.exec(name);
  return m ? parseInt(m[1], 16) : null;
}

/** A stable key for a set of saves under review, so a choice applies only to the set it was made for. */
const reviewKey = (ids) => [...ids].sort().join(',');

/** Same rule as TextUtils.urlDedupeKey: scheme and host are case-insensitive, the rest isn't. */
export function urlKey(url) {
  const t = url.trim();
  const schemeEnd = t.indexOf('://');
  if (schemeEnd <= 0) return t;
  const start = schemeEnd + 3;
  let end = t.length;
  for (const ch of ['/', '?', '#']) {
    const i = t.indexOf(ch, start);
    if (i >= 0 && i < end) end = i;
  }
  return t.slice(0, end).toLowerCase() + t.slice(end);
}

function randomHex(bytes) {
  const a = new Uint8Array(bytes);
  crypto.getRandomValues(a);
  return [...a].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Tags as the app reads them: trimmed, without a leading "#", at most 24
 * characters. Read the same way on both sides, a tag never changes shape
 * (or seems to vanish) on its way between Chrome and a phone.
 */
export function cleanTags(names) {
  return names.map((x) => String(x).trim().replace(/^#+/, '').trim()).filter((t) => t && t.length <= 24);
}

const GONE_COPIES = 'gonecopies';
const READ_CONCURRENCY = 4;

/** Canonical JSON for key-order-independent equality checks on encoded records. */
function canonicalJson(v) {
  if (v === null || v === undefined) return 'null';
  if (Array.isArray(v)) return '[' + v.map(canonicalJson).join(',') + ']';
  if (typeof v === 'object') {
    return '{' + Object.keys(v).sort().map((k) => JSON.stringify(k) + ':' + canonicalJson(v[k])).join(',') + '}';
  }
  return JSON.stringify(v);
}

/** Runs [fn] over [list] with at most [limit] in flight, returning results in order. */
async function mapLimit(list, limit, fn) {
  const out = new Array(list.length);
  let next = 0;
  async function worker() {
    while (next < list.length) {
      const i = next++;
      out[i] = await fn(list[i], i);
    }
  }
  await Promise.all(Array.from({ length: Math.min(limit, list.length) }, worker));
  return out;
}

export class SyncEngine {
  constructor(store, transport, now = () => Date.now(), deviceName = 'Chrome') {
    this.store = store;
    this.transport = transport;
    this.now = now;
    this.deviceName = deviceName; // until the user names this browser
    this.running = null;
    this.lock = Promise.resolve();
  }

  /**
   * Runs [fn] after every earlier change has finished. Edits from the popup
   * and sync rounds share the one queue, so a round can never write back a
   * stale copy over an edit made while it ran.
   */
  exclusive(fn) {
    const run = this.lock.then(fn, fn);
    this.lock = run.catch(() => {});
    return run;
  }

  // ── State ──────────────────────────────────────────────────────────────

  async meta() {
    // State/badge requests can arrive together on a fresh worker.
    if (!this.initializingMeta) {
      this.initializingMeta = this.loadMeta().catch((e) => {
        this.initializingMeta = null;
        throw e;
      });
    }
    await this.initializingMeta;
    return this.loadMeta();
  }

  async loadMeta() {
    const got = await this.store.get([META]);
    const m = got[META] ?? {};
    let changed = false;
    if (!m.deviceId) { m.deviceId = randomHex(8); changed = true; }
    if (!m.deviceName) { m.deviceName = this.deviceName; changed = true; }
    m.clock ??= 0;
    // A computer isn't short of battery: check every 15 minutes, so a choice
    // made on a phone (or one waiting here) shows up soon.
    m.interval ??= 'MINUTES_15';
    m.seenMd5 ??= {};
    m.devices ??= {};
    m.dirty ??= [];
    m.lastSyncAt ??= 0;
    m.lastError ??= '';
    m.account ??= '';
    m.lang ??= '';
    m.theme ??= 'system';
    if (changed) await this.store.set({ [META]: m });
    return m;
  }

  async saveMeta(m) {
    await this.store.set({ [META]: m });
  }

  /**
   * Starting sync (again) in this browser: forget what was read, note Drive
   * afresh, and re-upload this browser's whole copy, since Drive may have
   * been emptied (a reset, or this browser's files removed).
   */
  restart() {
    return this.exclusive(async () => {
      const m = await this.meta();
      const held = new Set([...(await this.records()).values()].map((r) => shardOf(r.id)));
      m.stopped = false;
      m.signedOut = false;
      m.knownReset = null;
      m.seenMd5 = {};
      m.dirty = [...held];
      m.lastError = '';
      m.needs = null;
      await this.saveMeta(m);
    });
  }

  /** Records from a subset of shard numbers: Map "kind:id" -> record. */
  async recordsInShards(shardNums) {
    const keys = [...new Set(shardNums)].map(shardKey);
    if (!keys.length) return new Map();
    const got = await this.store.get(keys);
    const out = new Map();
    for (const key of keys) {
      for (const [k, o] of Object.entries(got[key] ?? {})) {
        try { out.set(k, decodeRecord(o)); } catch { /* skip a damaged entry */ }
      }
    }
    return out;
  }

  /** One record by kind and id, reading only its own shard. */
  async record(kind, id) {
    const key = shardKey(shardOf(id));
    const got = await this.store.get([key]);
    const o = got[key]?.[recKey(kind, id)];
    if (!o) return null;
    try { return decodeRecord(o); } catch { return null; }
  }

  /** Every record this browser holds: Map "kind:id" -> record. */
  async records() {
    const got = await this.store.get(SHARD_KEYS);
    const out = new Map();
    for (const key of SHARD_KEYS) {
      for (const [k, o] of Object.entries(got[key] ?? {})) {
        try { out.set(k, decodeRecord(o)); } catch { /* skip a damaged entry */ }
      }
    }
    return out;
  }

  /** Content hashes referenced by any live, trashed, or restorable save. */
  async referencedFileHashes() {
    const keep = new Set();
    const collect = (r) => {
      if (!r || r.kind !== KIND_ITEM) return;
      const thumb = value(r, F.THUMB);
      const main = value(r, F.MAIN);
      if (thumb) keep.add(thumb);
      if (main) keep.add(main);
      for (const sha of Object.keys(presentFiles(r))) keep.add(sha);
    };
    for (const r of (await this.records()).values()) {
      if (!isGone(r)) collect(r);
    }
    for (const o of Object.values(await this.goneCopies())) {
      try { collect(decodeRecord(o)); } catch { /* ignore damaged copy */ }
    }
    return keep;
  }

  /** Writes records back, one storage key per shard touched. Returns the shards. */
  async putRecords(list, m) {
    const byShard = new Map();
    for (const r of list) {
      const n = shardOf(r.id);
      if (!byShard.has(n)) byShard.set(n, []);
      byShard.get(n).push(r);
    }
    const keys = [...byShard.keys()].map(shardKey);
    const got = await this.store.get(keys);
    const out = {};
    for (const [n, recs] of byShard) {
      const shard = { ...(got[shardKey(n)] ?? {}) };
      for (const r of recs) shard[recKey(r.kind, r.id)] = encodeRecord(r);
      out[shardKey(n)] = shard;
    }
    // Persist records with their upload intent and clock in one storage write.
    // A worker restart must never leave a saved edit marked as already synced.
    if (m) {
      m.dirty = [...new Set([...m.dirty, ...byShard.keys()])];
      for (const r of list) m.clock = Math.max(m.clock, maxTs(r));
      out[META] = m;
    }
    await this.store.set(out);
    return [...byShard.keys()];
  }

  // ── The library as the popup shows it ──────────────────────────────────

  /**
   * Saves and collections to show: live saves (or Recently deleted with
   * [trash]), never any in a locked collection or a locked collection
   * itself. The browser has no way to unlock, so those stay out.
   */
  async library({ trash = false } = {}) {
    const recs = await this.records();
    const collections = [];
    const locked = new Set();
    for (const r of recs.values()) {
      if (r.kind !== KIND_COLLECTION || isGone(r)) continue;
      if (value(r, F.LOCKED) === true) { locked.add(r.id); continue; }
      collections.push({
        id: r.id, name: value(r, F.NAME) ?? 'Collection', emoji: value(r, F.EMOJI) ?? '📦',
        color: value(r, F.COLOR) ?? 0xff8b5cf6, order: value(r, F.ORDER) ?? 0,
      });
    }
    collections.sort((a, b) => a.name.localeCompare(b.name));
    const known = new Set(collections.map((c) => c.id));
    const items = [];
    // Saves removed for good on another device show in Recently deleted for
    // this browser's own 30 days, as on a phone, so they can be restored.
    const goneAt = trash ? ((await this.meta()).goneAt ?? {}) : {};
    const copies = trash ? await this.goneCopies() : {};
    const cutoff = this.now() - GONE_KEEP_MS;
    for (const r of recs.values()) {
      if (r.kind !== KIND_ITEM) continue;
      const cat = value(r, F.CAT);
      if (cat && locked.has(cat)) continue;
      if (isGone(r)) {
        if (trash && (goneAt[r.id] ?? 0) > cutoff) {
          const copy = copies[r.id] ? decodeRecord(copies[r.id]) : r;
          items.push({ ...SyncEngine.itemView(copy, known), trashed: true, trashedAt: goneAt[r.id] });
        }
        continue;
      }
      if (isTrashed(r) !== trash) continue;
      items.push(SyncEngine.itemView(r, known));
    }
    // As on the phones: pinned first, then newest; equal times by id, so every device agrees.
    items.sort((a, b) => (b.pin - a.pin) || (b.created - a.created) || (a.id < b.id ? 1 : a.id > b.id ? -1 : 0));
    return { items, collections };
  }

  /** Saves removed for good elsewhere, as they were here: id -> encoded record. */
  async goneCopies() {
    return (await this.store.get([GONE_COPIES]))[GONE_COPIES] ?? {};
  }

  /** What a stripped deletion marker no longer carries, written again from [local] (see the phones' refill). */
  static refill(merged, local, dot) {
    let r = merged;
    for (const [name, v] of Object.entries(local.fields)) {
      if (v != null && !(r.fields[name]?.length)) r = Write.field(r, name, v, dot);
    }
    if (!Object.keys(presentTags(r)).length) for (const [key, name] of Object.entries(local.tags)) r = Write.addTag(r, key, name, dot);
    if (!Object.keys(presentFiles(r)).length) for (const [sha, f] of Object.entries(local.files)) r = Write.addFile(r, sha, f.kind, f.order, dot);
    return r;
  }

  /** One save as the popup shows it. [known]: collection ids that may be shown. */
  static itemView(r, known) {
    const cat = value(r, F.CAT);
    const files = Object.entries(presentFiles(r))
      .sort(([, a], [, b]) => a.order - b.order)
      .map(([sha, f]) => ({ sha, kind: f.kind }));
    const main = value(r, F.MAIN);
    return {
      id: r.id,
      title: value(r, F.TITLE) ?? 'Untitled',
      url: value(r, F.URL),
      notes: value(r, F.NOTES),
      ocr: value(r, F.OCR),
      cat: cat && known.has(cat) ? cat : null,
      type: value(r, F.TYPE),
      fav: value(r, F.FAV) === true,
      pin: value(r, F.PIN) === true,
      arch: value(r, F.ARCH) === true,
      tags: Object.values(presentTags(r)),
      created: r.created,
      updated: maxTs(r),
      trashed: isTrashed(r),
      trashedAt: trashedAt(r),
      // Pictures and files live in Drive by content hash; the popup fetches them on demand.
      thumb: value(r, F.THUMB),
      main,
      // As in the app: a save with a file list shows exactly that list (its
      // main file may still name one removed from it); otherwise its one file.
      files: files.length ? files : main ? [{ sha: main, kind: value(r, F.TYPE) ?? 'FILE' }] : [],
      conflicts: [F.TITLE, F.NOTES, F.URL]
        .map((f) => ({ field: f, shown: value(r, f), others: alternatives(r, f).map((h) => h.value) }))
        .filter((c) => c.others.length > 0),
    };
  }

  /** Saves edited on two devices that are waiting for someone to pick a version (any one device will do). */
  async needingChoice() {
    const recs = await this.records();
    const locked = new Set();
    for (const r of recs.values()) {
      if (r.kind === KIND_COLLECTION && !isGone(r) && value(r, F.LOCKED) === true) locked.add(r.id);
    }
    let count = 0;
    for (const r of recs.values()) {
      if (r.kind !== KIND_ITEM || isGone(r) || isTrashed(r)) continue;
      const cat = value(r, F.CAT);
      if (cat && locked.has(cat)) continue;
      if ([F.TITLE, F.NOTES, F.URL].some((f) => alternatives(r, f).length > 0)) count++;
    }
    return count;
  }

  /** The save holding this link, as the popup shows it (null if none, or it's in a locked collection). */
  async savedPage(url) {
    const r = await this.findByUrl(url);
    if (!r) return null;
    const cat = value(r, F.CAT);
    const known = new Set();
    if (cat) {
      const col = await this.record(KIND_COLLECTION, cat);
      if (col && !isGone(col)) {
        if (value(col, F.LOCKED) === true) return null;
        known.add(cat);
      }
    }
    return SyncEngine.itemView(r, known);
  }

  // ── Edits made in the browser ──────────────────────────────────────────

  /** What this browser shows for a record, as plain values (input for diff). */
  static localOf(r) {
    const fields = {};
    for (const name of Object.keys(r.fields)) fields[name] = name === F.TRASH ? trashedAt(r) : value(r, name);
    if (!(F.TRASH in fields)) fields[F.TRASH] = null;
    const files = {};
    for (const [sha, f] of Object.entries(presentFiles(r))) files[sha] = { kind: f.kind, order: f.order };
    return { kind: r.kind, id: r.id, created: r.created, fields, tags: presentTags(r), files };
  }

  /** Applies one local edit to a record (creating it if [create]). Returns the new record. */
  edit(kind, id, change, create = null) {
    return this.exclusive(() => this.editNow(kind, id, change, create));
  }

  async editNow(kind, id, change, create) {
    const m = await this.meta();
    const clock = new HybridClock(m.clock, this.now);
    const current = await this.record(kind, id);
    // Restoring a save removed for good elsewhere: from this browser's own copy.
    const copy = current && isGone(current) ? (await this.goneCopies())[id] : null;
    let local = copy ? SyncEngine.localOf(decodeRecord(copy)) : current ? SyncEngine.localOf(current) : create;
    if (!local) throw new Error('no such save');
    local = change(structuredClone(local));
    const next = diff(current, local, { dev: m.deviceId, ts: clock.next() });
    if (!next) return current;
    if (m.goneAt && !isGone(next)) delete m.goneAt[next.id]; // restored
    const shards = await this.putRecords([next], m);
    m.clock = clock.last;
    m.dirty = [...new Set([...m.dirty, ...shards])];
    await this.saveMeta(m);
    return next;
  }

  /** The save already holding this link, if any (live or in Recently deleted). */
  /**
   * The save holding this link. Saves in a locked collection are skipped, as
   * the phone's duplicate check skips them: the browser can't show them, so
   * saving the link again makes a new save instead of hinting at the hidden one.
   */
  async findByUrl(url) {
    const k = urlKey(url);
    const recs = await this.records();
    const locked = new Set();
    for (const r of recs.values()) {
      if (r.kind === KIND_COLLECTION && !isGone(r) && value(r, F.LOCKED) === true) locked.add(r.id);
    }
    for (const r of recs.values()) {
      if (r.kind !== KIND_ITEM || isGone(r)) continue;
      const cat = value(r, F.CAT);
      if (cat && locked.has(cat)) continue;
      const u = value(r, F.URL);
      if (u && urlKey(u) === k) return r;
    }
    return null;
  }

  /** Saves a link, or returns the save that already has it. Queued whole, so a double click saves once. */
  saveLink(args) {
    return this.exclusive(() => this.saveLinkNow(args));
  }

  async saveLinkNow({ url, title, cat = null, tags = [], notes = null }) {
    const existing = await this.findByUrl(url);
    if (existing && !isTrashed(existing)) return { id: existing.id, existed: true };
    if (existing) {
      // Saving a link that's in Recently deleted brings that save back.
      await this.editNow(KIND_ITEM, existing.id, (l) => { l.fields[F.TRASH] = null; return l; }, null);
      return { id: existing.id, existed: true };
    }
    const id = randomHex(16);
    const now = this.now();
    const tagMap = {};
    for (const t of cleanTags(tags)) tagMap[t.toLowerCase()] ??= t;
    await this.editNow(KIND_ITEM, id, (l) => l, {
      kind: KIND_ITEM, id, created: now,
      fields: {
        [F.TITLE]: title?.trim() || url, [F.URL]: url, [F.NOTES]: notes?.trim() || null, [F.OCR]: null,
        [F.META]: null, [F.CAT]: cat, [F.TYPE]: 'LINK', [F.SRC]: 'CHROME', [F.FAV]: false, [F.PIN]: false,
        [F.ARCH]: false, [F.REMIND]: null, [F.OPENED]: null, [F.TRASH]: null, [F.MAIN]: null,
      },
      tags: tagMap, files: {},
    });
    return { id, existed: false };
  }

  /** Saves a standalone note (or clipped selection) from Chrome. */
  saveNote(args) {
    return this.exclusive(() => this.saveNoteNow(args));
  }

  async saveNoteNow({ title, notes = '', cat = null, tags = [], url = null }) {
    const text = String(notes ?? '').trim();
    const heading = String(title ?? '').trim() || text.split(/\r?\n/)[0].slice(0, 80) || 'Note';
    const id = randomHex(16);
    const now = this.now();
    const tagMap = {};
    for (const t of cleanTags(tags)) tagMap[t.toLowerCase()] ??= t;
    await this.editNow(KIND_ITEM, id, (l) => l, {
      kind: KIND_ITEM, id, created: now,
      fields: {
        [F.TITLE]: heading, [F.URL]: url?.trim() || null, [F.NOTES]: text || null, [F.OCR]: null,
        [F.META]: null, [F.CAT]: cat, [F.TYPE]: 'NOTE', [F.SRC]: 'CHROME', [F.FAV]: false, [F.PIN]: false,
        [F.ARCH]: false, [F.REMIND]: null, [F.OPENED]: null, [F.TRASH]: null, [F.MAIN]: null,
      },
      tags: tagMap, files: {},
    });
    return { id, existed: false };
  }

  /**
   * The collection with this name (any case), made if there's none. Made
   * here, it's a collection like any other: every device gets it.
   */
  collectionNamed(name) {
    return this.exclusive(async () => {
      const wanted = name.trim();
      if (!wanted) return null;
      const recs = await this.records();
      let order = 0;
      for (const r of recs.values()) {
        if (r.kind !== KIND_COLLECTION || isGone(r)) continue;
        order = Math.max(order, (value(r, F.ORDER) ?? 0) + 1);
        if (value(r, F.LOCKED) !== true && (value(r, F.NAME) ?? '').toLowerCase() === wanted.toLowerCase()) return r.id;
      }
      const id = 'user_' + randomHex(4);
      await this.editNow(KIND_COLLECTION, id, (l) => l, {
        kind: KIND_COLLECTION, id, created: this.now(),
        fields: {
          [F.NAME]: wanted.slice(0, 28), [F.EMOJI]: '📦', [F.COLOR]: 0xff8b5cf6, [F.ORDER]: order,
          [F.PARENT]: null, [F.USER]: true, [F.LOCKED]: false,
        },
        tags: {}, files: {},
      });
      return id;
    });
  }

  /** Changes to a save: any of title, url, notes, cat, fav, pin, arch, tags (array of names). */
  async updateItem(id, changes) {
    return this.edit(KIND_ITEM, id, (l) => {
      for (const f of ['title', 'url', 'notes', 'cat', 'fav', 'pin', 'arch']) {
        if (f in changes) l.fields[f] = changes[f] === '' && f !== 'title' ? null : changes[f];
      }
      if (changes.tags) {
        l.tags = {};
        for (const t of cleanTags(changes.tags)) l.tags[t.toLowerCase()] ??= t;
      }
      return l;
    });
  }

  async trash(id) {
    const at = this.now();
    return this.edit(KIND_ITEM, id, (l) => { l.fields[F.TRASH] = at; return l; });
  }

  async restore(id) {
    return this.edit(KIND_ITEM, id, (l) => { l.fields[F.TRASH] = null; return l; });
  }

  /** "Edited on 2 devices": keep what's shown (other versions dropped everywhere). */
  keepShown(id, field) {
    return this.exclusive(() => this.keepShownNow(id, field));
  }

  async keepShownNow(id, field) {
    const m = await this.meta();
    const clock = new HybridClock(m.clock, this.now);
    const r = await this.record(KIND_ITEM, id);
    if (!r || alternatives(r, field).length === 0) return;
    const next = Write.field(r, field, value(r, field), { dev: m.deviceId, ts: clock.next() });
    const shards = await this.putRecords([next], m);
    m.clock = clock.last;
    m.dirty = [...new Set([...m.dirty, ...shards])];
    await this.saveMeta(m);
  }

  // ── A sync round ───────────────────────────────────────────────────────

  /** One round at a time; a second call joins the running one. */
  round() {
    if (!this.running) this.running = this.exclusive(() => this.roundOnce()).finally(() => { this.running = null; });
    return this.running;
  }

  async roundOnce() {
    const m = await this.meta();
    if (m.signedOut) return this.fail(m, 'Sign in to Google to sync', false, 'signin');
    let session;
    try {
      session = await this.transport.open();
    } catch (e) {
      if (e?.status === 401) return this.fail(m, 'Sign in to Google again to sync', false, 'signin');
      return this.fail(m, 'Couldn\'t reach Google Drive', true);
    }
    if (!session) return this.fail(m, 'Sign in to Google to sync', false, 'signin');
    if (m.stopped) return this.fail(m, m.lastError || 'Sync is off. Sign in again to start over.', false, 'reset');
    try {
      // A retained library belongs to its original account. Never silently
      // upload it into a different account after reconnecting Chrome.
      // Unknown means "try later", never "go ahead".
      const account = await session.accountEmail();
      if (!account) return this.fail(m, 'Couldn\'t tell which Google account is signed in. Trying again soon.', true);
      if (m.account && m.account.toLowerCase() !== account.toLowerCase()) {
        return this.fail(m, 'This library belongs to another Google account. Sign back into that account, or sign out and remove this browser’s library before switching.', false, 'account');
      }
      if (account) m.account = account;
      await this.saveMeta(m);
      // Synced data deleted from Drive since this browser signed in? Stop
      // rather than upload everything again; what's here stays.
      const marker = (await session.resetMarker?.()) ?? '';
      if (m.knownReset == null) {
        m.knownReset = marker;
      } else if (marker !== m.knownReset) {
        m.stopped = true;
        return this.fail(m, 'Sync was turned off because the synced data was deleted from Google Drive. Your library is still here; sign in again to start over.', false, 'reset');
      }
      const clock = new HybridClock(m.clock, this.now);
      const now = this.now();
      const files = await session.list();
      const ours = {};
      const received = new Map();
      const newSeen = { ...m.seenMd5 };
      let damaged = 0;
      let newer = 0;
      const toRead = [];
      for (const f of files) {
        const dev = deviceOf(f.name);
        if (!dev) continue;
        if (dev === m.deviceId) { ours[f.name] = f.id; continue; }
        if (f.md5 && m.seenMd5[f.name] === f.md5) continue;
        toRead.push({ f, dev });
      }
      const fetched = await mapLimit(toRead, READ_CONCURRENCY, async ({ f, dev }) => {
        try {
          return { f, dev, shard: decodeShard(await session.read(f), now) };
        } catch (e) {
          if (e instanceof SyncFormatError) return { f, dev, damaged: true };
          throw e;
        }
      });
      for (const { f, dev, shard, damaged: isDamaged } of fetched) {
        if (isDamaged) { damaged++; continue; }
        if (!shard) { newer++; continue; } // newer format: leave it for a newer version
        if (shard.device !== dev || shard.shard !== shardOfName(f.name)) { damaged++; continue; }
        // Every record must be in the file its id belongs to.
        if (shard.records.some((r) => shardOf(r.id) !== shard.shard)) { damaged++; continue; }
        // Written before the last "Delete synced data" (a writer that hadn't
        // noticed yet): not part of this library any more.
        if (shard.epoch !== (m.knownReset ?? '')) { newSeen[f.name] = f.md5; continue; }
        m.devices[dev] = { name: shard.name, seen: Math.max(f.modifiedAt ?? 0, m.devices[dev]?.seen ?? 0) };
        for (const r of shard.records) {
          const k = recKey(r.kind, r.id);
          received.set(k, received.has(k) ? merge(received.get(k), r) : r);
        }
        newSeen[f.name] = f.md5;
      }

      // Merge in (state-based: everything we have is kept, plus what's new).
      const mine = await this.records();
      // This browser's own files that Drive no longer has (removed by hand,
      // say): send them again. A reset was ruled out above.
      const held = new Set([...mine.values()].map((r) => shardOf(r.id)));
      for (const n of held) if (!ours[shardName(m.deviceId, n)]) m.dirty = [...new Set([...m.dirty, n])];
      const changed = [];
      const removals = []; // [before, merged] for saves this round would take off the shelf
      for (const [k, r] of received) {
        clock.observe(maxTs(r));
        const cur = mine.get(k);
        let merged = cur ? merge(cur, r) : r;
        // Brought back by this browser's own edit over a deletion that was
        // stripped to its marker: refill what the marker no longer carries.
        if (cur && !isGone(cur) && merged.gone && !isGone(merged) &&
            userDotsOf(merged, m.deviceId).some((d) => !coversDot(merged.gone, d))) {
          merged = SyncEngine.refill(merged, SyncEngine.localOf(cur), { dev: m.deviceId, ts: clock.next() });
        }
        if (cur && canonicalJson(encodeRecord(merged)) === canonicalJson(encodeRecord(cur))) continue;
        if (cur && onShelf(cur) && !onShelf(merged)) removals.push([cur, merged]);
        changed.push(merged);
      }

      // Like the phones: many removals at once (a wiped device, a mistake)
      // wait for the user. Nothing from this round is applied or marked as
      // read until then, so the same files come down again after the choice.
      const live = [...mine.values()].filter(onShelf).length;
      const big = removals.length > MASS_LIMIT || (removals.length >= MASS_MIN && removals.length * 2 > live);
      // A choice holds only for the saves it was shown for: if more removals
      // arrived since, ask again.
      const key = reviewKey(removals.map(([cur]) => cur.id));
      const decision = m.reviewDecision && m.reviewKey === key ? m.reviewDecision : null;
      if (big && !decision) {
        m.pendingReview = removals.length;
        m.reviewKey = key;
        m.reviewDecision = null;
        m.clock = Math.max(m.clock, clock.last);
        await this.saveMeta(m);
        // Nothing incoming is applied, but this browser's own changes still go out.
        if ((await this.upload(session, m, ours, now)) < 0) {
          m.stopped = true;
          return this.fail(m, 'Sync was turned off because the synced data was deleted from Google Drive. Your library is still here; sign in again to start over.', false, 'reset');
        }
        return this.fail(m, `Another device wants to remove or archive ${removals.length} saves. Choose Keep mine or Apply.`, false, 'review');
      }
      m.reviewDecision = null;
      m.reviewKey = null;
      m.pendingReview = 0;
      if (big && decision === 'keep') {
        // Keep mine: put them back for every device, as a new edit here.
        const dot = { dev: m.deviceId, ts: clock.next() };
        const restored = new Map();
        for (const [, merged] of removals) {
          const local = SyncEngine.localOf(merged);
          local.fields[F.TRASH] = null;
          if (F.ARCH in local.fields) local.fields[F.ARCH] = false;
          restored.set(recKey(merged.kind, merged.id), diff(merged, local, dot) ?? merged);
        }
        for (let i = 0; i < changed.length; i++) {
          changed[i] = restored.get(recKey(changed[i].kind, changed[i].id)) ?? changed[i];
        }
      }
      // Removed for good elsewhere: keep it restorable here for 30 days, like
      // a phone's Recently deleted. One already in Recently deleted here is
      // removed for good here too, as on the phones.
      m.goneAt ??= {};
      const copies = await this.goneCopies();
      let copiesDirty = false;
      for (const r of changed) {
        const cur = mine.get(recKey(r.kind, r.id));
        if (r.kind === KIND_ITEM && cur && !isGone(cur) && !isTrashed(cur) && isGone(r)) {
          m.goneAt[r.id] = this.now();
          // Kept here for the 30 days, as a phone keeps its own copy: the
          // synced marker may be stripped of the save's content meanwhile.
          copies[r.id] = encodeRecord(cur);
          copiesDirty = true;
        }
      }
      const cutoff = this.now() - GONE_KEEP_MS;
      for (const [id, at] of Object.entries(m.goneAt)) {
        if (at <= cutoff) {
          delete m.goneAt[id];
          if (id in copies) { delete copies[id]; copiesDirty = true; }
        }
      }
      if (copiesDirty) await this.store.set({ [GONE_COPIES]: copies });
      if (changed.length) {
        const shards = await this.putRecords(changed, m);
        m.dirty = [...new Set([...m.dirty, ...shards])];
        for (const r of changed) mine.set(recKey(r.kind, r.id), r);
      }

      // The same link saved here and on another device before they synced:
      // fold the newer save into the older, as the phones do.
      const plan = foldPlan([...mine.values()], urlKey);
      if (plan.length) {
        const folded = [];
        for (const [keep0, others] of plan) {
          const dot = { dev: m.deviceId, ts: clock.next() };
          let keep = keep0;
          for (const other of others) {
            const [k, removed] = fold(keep, other, dot);
            keep = k;
            folded.push(removed);
          }
          folded.push(keep);
        }
        const shards = await this.putRecords(folded, m);
        m.dirty = [...new Set([...m.dirty, ...shards])];
      }
      m.seenMd5 = newSeen;
      m.clock = Math.max(m.clock, clock.last);
      await this.saveMeta(m);

      const sent = await this.upload(session, m, ours, now);
      if (sent < 0) {
        m.stopped = true;
        return this.fail(m, 'Sync was turned off because the synced data was deleted from Google Drive. Your library is still here; sign in again to start over.', false, 'reset');
      }
      m.lastSyncAt = this.now();
      m.lastError = damaged ? `Skipped ${damaged} damaged file(s) from another device; nothing from them was applied`
        : newer ? 'Another device uses a newer PettiBox. Update this extension to see everything it saved.' : '';
      m.needs = null;
      await this.saveMeta(m);
      return { ok: true, received: changed.length, sent, damaged };
    } catch (e) {
      if (e?.status === 401) return this.fail(m, 'Sign in to Google again to sync', false, 'signin');
      if (e?.status === 403) {
        if (e.reason === 'storageQuotaExceeded') {
          return this.fail(m, 'Your Google Drive storage is full. Free up space to resume syncing.', false);
        }
        if (e.reason === 'insufficientPermissions' || e.reason === 'insufficientFilePermissions' || e.reason === 'authError') {
          return this.fail(m, 'Sign in to Google again to grant Drive access', false, 'signin');
        }
        if (e.reason === 'rateLimitExceeded' || e.reason === 'userRateLimitExceeded') {
          return this.fail(m, 'Google Drive is busy; trying again soon', true);
        }
      }
      const transient = !e?.status || e.status === 403 || e.status === 429 || e.status >= 500;
      return this.fail(m, e?.status ? `Google Drive had a problem (${e.status})` : 'Couldn\'t reach Google Drive', transient);
    }
  }

  /**
   * Sends this browser's changed files, each stamped with the reset epoch.
   * Before each one it checks the reset marker again, so a "Delete synced
   * data" made meanwhile isn't undone; returns -1 if one was. Readers skip
   * files from another epoch, which covers the moment between check and send.
   */
  async upload(session, m, ours, now) {
    const dirty = [...m.dirty].sort((a, b) => a - b);
    if (!dirty.length) return 0;
    let sent = 0;
    const held = await this.recordsInShards(dirty);
    for (const n of dirty) {
      const marker = (await session.resetMarker?.()) ?? '';
      if (marker !== (m.knownReset ?? '')) return -1;
      const recs = [...held.values()].filter((r) => shardOf(r.id) === n);
      const name = shardName(m.deviceId, n);
      await session.write(name, encodeShard(m.deviceId, m.deviceName, n, now, recs, m.knownReset ?? ''), ours[name] ?? null);
      m.dirty = m.dirty.filter((x) => x !== n);
      await this.saveMeta(m);
      sent++;
    }
    return sent;
  }

  async fail(m, message, retry, needs = null) {
    m.lastError = message;
    m.needs = needs;
    await this.saveMeta(m);
    return { ok: false, message, retry, needs };
  }
}

/** An in-memory store with chrome.storage.local's shape (tests, and a fallback). */
export function memoryStore() {
  const data = new Map();
  return {
    async get(keys) {
      const out = {};
      for (const k of keys) if (data.has(k)) out[k] = structuredClone(data.get(k));
      return out;
    },
    async set(items) {
      for (const [k, v] of Object.entries(items)) data.set(k, structuredClone(v));
    },
  };
}
