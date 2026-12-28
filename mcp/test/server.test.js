import assert from 'node:assert/strict';
import { mkdtemp, stat } from 'node:fs/promises';
import http from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, test } from 'node:test';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { createServer, youtubeId } from '../tools.js';
import { length } from '../youtube.js';

/** Stands in for Luma's PhoneServer, with the same paths, replies and checks. */
const APPS = [
  { action: 'open/com.google.android.youtube.tv', name: 'YouTube' },
  { action: 'open/com.google.android.youtube.tvmusic', name: 'YouTube Music' },
  { action: 'open/com.amazon.amazonvideo.livingroom', name: 'Prime Video' },
  { action: 'open/com.sonyliv', name: 'Sony LIV' },
];
let projector, client, calls, watch, keyFile, mode, control;

beforeEach(async () => {
  calls = [];
  watch = true;
  mode = 'normal';
  control = null; // As in Luma 0.20.
  projector = http.createServer(async (req, res) => {
    let body = '';
    for await (const part of req) body += part;
    const reply = (status, text) => res.writeHead(status).end(text);
    if (req.headers.origin) return reply(403, 'Open Luma\'s own address.');
    if (req.url === '/pair') {
      return JSON.parse(body).code === '123456' ? reply(200, '{"key":"secret"}') : reply(403, 'That code is not right.');
    }
    if (req.headers.authorization !== 'Bearer secret' || mode === 'removed') return reply(401, 'Not added');
    if (req.url === '/state') {
      return reply(200, JSON.stringify({ all_apps: APPS, watch: watch || undefined, now: { front: 'com.sonyliv', media: 'paused', volume: 40 } }));
    }
    if (req.url.startsWith('/control/') && !control) return reply(404, 'Not found');
    calls.push([req.method, req.url, JSON.parse(body)]);
    if (mode === 'drop') return req.socket.destroy();
    if (control) {
      const { request_id, ...args } = JSON.parse(body);
      return reply(200, JSON.stringify({ action: req.url.slice(9), request_id, took_ms: 5, ...control(req.url.slice(9), args) }));
    }
    reply(200, 'Done.');
  });
  await new Promise((resolve) => projector.listen(0, '127.0.0.1', resolve));
  keyFile = join(await mkdtemp(join(tmpdir(), 'luma-')), 'luma', 'key.json');
  await connect(`http://127.0.0.1:${projector.address().port}`);
});

afterEach(async () => {
  await client.close();
  projector.closeAllConnections();
  projector.close();
});

async function connect(address) {
  client = new Client({ name: 'test', version: '1' });
  await client.connect(new StdioClientTransport({
    command: process.execPath, args: [process.env.SERVER ?? new URL('../server.js', import.meta.url).pathname],
    env: { ...process.env, LUMA_URL: address, LUMA_KEY_FILE: keyFile },
  }));
}

async function call(name, args = {}) {
  const { content, isError } = await client.callTool({ name, arguments: args });
  return { text: content[0].text, failed: Boolean(isError) };
}

const pair = () => call('connect_projector', { code: '123 456' });

test('only opens the power menu', async () => {
  await pair();
  const { tools } = await client.listTools();
  assert.deepEqual(tools.map((tool) => tool.name).filter((name) => /power|turn/.test(name)), ['open_power_menu']);
  assert.equal((await call('open', { name: 'sleep' })).failed, true);
  assert.deepEqual(calls, []);
  await call('open_power_menu');
  assert.deepEqual(calls.map(([, url]) => url), ['/do/power-menu']);
});

test('asks for pairing first, then stores a private key', async () => {
  assert.match((await call('get_status')).text, /not paired/);
  assert.equal((await call('connect_projector', { code: '000000' })).failed, true);
  assert.equal((await pair()).failed, false);
  assert.equal((await stat(keyFile)).mode & 0o777, 0o600);
  assert.deepEqual(JSON.parse((await call('get_status')).text), {
    open_app: 'Sony LIV', playback: 'paused', volume_percent: 40, apps: APPS.map((app) => app.name),
  });
});

test('only looking things up is marked read-only', async () => {
  const { tools } = await client.listTools();
  assert.equal(tools.length, 28);
  assert.deepEqual(tools.filter((tool) => tool.annotations.readOnlyHint).map((tool) => tool.name), ['get_status', 'get_capabilities', 'get_screen_context', 'list_screen_options', 'get_focused_element', 'verify_screen', 'find_videos', 'get_playback_context']);
});

test('works with Luma 0.20 as before', async () => {
  await pair();
  await call('play_youtube', { video: 'https://youtu.be/lqiN98z6Dak?t=3' });
  await call('play_saved_video', { episode: 'part-6' });
  await call('search', { query: 'arijit singh' });
  await call('search', { query: 'scam 1992', app: 'sony liv' });
  await call('open', { name: 'Prime' });
  await call('open', { name: 'youtube' });
  await call('open', { name: 'HDMI' });
  await call('control_playback', { action: 'back_10_seconds' });
  await call('set_volume', { percent: 30 });
  assert.deepEqual(calls, [
    ['POST', '/do/watch', { id: 'lqiN98z6Dak' }],
    ['POST', '/do/play/sample-part-6', {}],
    ['POST', '/do/search', { app: '', text: 'arijit singh' }],
    ['POST', '/do/search', { app: 'com.sonyliv', text: 'scam 1992' }],
    ['POST', '/do/open/com.amazon.amazonvideo.livingroom', {}],
    ['POST', '/do/open/com.google.android.youtube.tv', {}],
    ['POST', '/do/stock-home', {}],
    ['POST', '/do/skip-back', {}],
    ['POST', '/do/volume', { percent: 30 }],
  ]);
});

const confirmed = (message, more) => ({ ok: true, status: 'confirmed', message, verified_by: 'read_back', ...more });

test('each tool goes through the control layer', async () => {
  await pair();
  control = (name) => confirmed(`Did ${name}.`);
  await call('get_capabilities', { area: 'sound' });
  await call('play_youtube', { video: 'lqiN98z6Dak' });
  await call('play_saved_video', { episode: 'part-6' });
  await call('search', { query: 'scam 1992', app: 'sony liv' });
  await call('open', { name: 'Prime' });
  await call('open', { name: 'HDMI' });
  await call('open', { name: 'Wi-Fi settings' });
  await call('open', { name: 'input list' });
  await call('open', { name: 'Aspect ratio' });
  await call('open', { name: 'Settings' });
  await call('open', { name: 'Projector settings' }); // Its name before Luma 0.22.
  await call('control_playback', { action: 'pause' });
  await call('set_volume', { percent: 30 });
  await call('set_sound', { muted: true });
  await call('press_keys', { keys: ['down', 'down', 'right', 'ok'] });
  await call('scroll', { direction: 'down' });
  await call('type_text', { text: 'sample' });
  await call('set_wallpaper', { source: 'next', keep: true });
  await call('cast_screen', { action: 'start', mode: 'extend' });
  await call('open_power_menu');
  const ids = calls.map(([, , { request_id: id }]) => id);
  assert.ok(ids.every((id) => /^[A-Za-z0-9-]{8,64}$/.test(id)) && new Set(ids).size === ids.length);
  assert.deepEqual(calls.map(([, url, { request_id, ...args }]) => [url.slice(9), args]), [
    ['capabilities', { area: 'sound' }], ['watch', { id: 'lqiN98z6Dak' }], ['play', { id: 'sample-part-6' }],
    ['search', { app: 'com.sonyliv', text: 'scam 1992' }], ['open', { target: 'com.amazon.amazonvideo.livingroom' }],
    ['open', { target: 'stock-home' }], ['open', { target: 'wifi' }], ['open', { target: 'inputs' }], ['open', { target: 'aspect_ratio' }],
    ['open', { target: 'settings' }], ['open', { target: 'settings' }], ['playback', { action: 'pause' }], ['volume', { percent: 30 }], ['sound', { muted: true }],
    ['keys', { keys: ['down', 'down', 'right', 'ok'] }], ['scroll', { direction: 'down', steps: 5 }],
    ['type', { text: 'sample', submit: false }], ['wallpaper', { source: 'next', keep: true }],
    ['cast', { action: 'start', mode: 'extend' }], ['power-menu', {}],
  ]);
});

test('passes on whether it worked, and why not', async () => {
  await pair();
  control = () => ({ ok: false, status: 'sent_unconfirmed', message: 'Pressed ok.', verified_by: 'none', data: { pressed: 1 } });
  let result = await client.callTool({ name: 'press_keys', arguments: { keys: ['ok'] } });
  assert.equal(result.isError, undefined);
  assert.equal(result.structuredContent.ok, false);
  assert.match(result.content[0].text, /Pressed ok\. .*"pressed":1/);
  control = () => ({
    ok: false, status: 'failed', message: 'Not switched on.', verified_by: 'none',
    error: { code: 'not_allowed_for_this_assistant', safe_to_retry: true, how_to_fix: 'Open Connections.' },
  });
  result = await client.callTool({ name: 'scroll', arguments: { direction: 'up' } });
  assert.equal(result.isError, true);
  assert.equal(result.structuredContent.error.code, 'not_allowed_for_this_assistant');
  assert.equal(result.content[0].text, 'Not switched on. Open Connections.');
  control = () => ({ ok: false, status: 'needs_user', message: 'The menu is open.', verified_by: 'none', user_steps: ['Choose Power off.'] });
  assert.deepEqual(await call('open_power_menu'), { text: 'The menu is open. Choose Power off.', failed: false });
  control = () => confirmed('Status.', { data: { open_app: 'YouTube', inputs: [{ name: 'HDMI 1', connection: 'connected' }] } });
  assert.equal(JSON.parse((await call('get_status')).text).inputs[0].name, 'HDMI 1');
});

test('reads the screen, and says what it could not see', async () => {
  await pair();
  assert.match((await call('get_screen_context')).text, /needs Luma 0\.24/);
  control = () => ({ ...confirmed('Here is what the screen shows.', { data: { screen: 'Projection', focused: 'Zoom' } }), verified_by: 'accessibility_tree' });
  for (const name of ['get_screen_context', 'list_screen_options', 'get_focused_element']) {
    assert.deepEqual(JSON.parse((await call(name)).text), { screen: 'Projection', focused: 'Zoom' });
  }
  assert.deepEqual(calls.map(([, url, { part }]) => [url, part]), ['all', 'options', 'focused'].map((part) => ['/control/screen', part]));
  control = () => ({
    ok: false, status: 'unsupported', message: 'YouTube draws this screen itself.', verified_by: 'none',
    data: { app: 'YouTube' }, error: { code: 'unsupported_by_app', safe_to_retry: true, how_to_fix: 'Ask the user what is on screen.' },
  });
  assert.deepEqual(await call('get_screen_context'), {
    text: 'YouTube draws this screen itself. Ask the user what is on screen. {"app":"YouTube"}', failed: true,
  });
});

test('chooses by name in one request', async () => {
  await pair();
  assert.match((await call('navigate_to', { path: ['Reset'] })).text, /needs Luma 0\.25/);
  control = () => confirmed('Chose Manual Keystone Correction.');
  calls.length = 0;
  assert.equal((await call('navigate_to', { start: 'settings', path: ['Manual Keystone'] })).failed, false);
  await call('select_element', { name: '#2' });
  await call('scroll_to_element', { name: 'Zoom' });
  await call('stop_navigation');
  await call('verify_screen', { screen: 'Projection' });
  assert.deepEqual(calls.map(([, url, { request_id: id, ...args }]) => [url, args]), [
    ['/control/go', { path: ['Manual Keystone'], press: true, start: 'settings' }],
    ['/control/go', { path: ['#2'] }],
    ['/control/go', { path: ['Zoom'], press: false }],
    ['/control/stop', {}],
    ['/control/verify', { screen: 'Projection' }],
  ]);
  for (const [name, args] of [['navigate_to', { path: [] }], ['navigate_to', { path: ['a'], start: 'power' }], ['verify_screen', {}]]) {
    assert.equal((await call(name, args)).failed, true);
  }
  assert.equal(calls.length, 5);
});

test('jumps in one request', async () => {
  await pair();
  assert.match((await call('seek_to', { seconds: 720 })).text, /needs Luma 0\.27/);
  control = () => confirmed('YouTube is now at 12:01.');
  calls.length = 0;
  assert.deepEqual(await call('seek_to', { seconds: 720 }), { text: 'YouTube is now at 12:01.', failed: false });
  await call('seek_by', { seconds: -90.5 });
  await call('get_playback_context');
  assert.deepEqual(calls.map(([, url, { request_id: id, ...args }]) => [url, args]),
    [['/control/seek', { position_ms: 720_000 }], ['/control/seek', { by_ms: -90_500 }], ['/control/player', {}]]);
  for (const [name, seconds] of [['seek_to', -1], ['seek_to', 90_000], ['seek_by', 0]]) {
    assert.equal((await call(name, { seconds })).failed, true);
  }
  assert.equal(calls.length, 3);
});

test('refuses what the new tools must not send', async () => {
  await pair();
  control = () => confirmed('Done.');
  for (const [name, args] of [
    ['press_keys', { keys: [] }], ['press_keys', { keys: ['power'] }], ['press_keys', { keys: Array(21).fill('down') }],
    ['scroll', { direction: 'away' }], ['scroll', { direction: 'up', steps: 21 }], ['type_text', { text: '' }], ['type_text', { text: 'a'.repeat(201) }],
    ['set_wallpaper', { source: 'url' }], ['set_wallpaper', { source: 'url', url: 'http://a.example/a.jpg' }], ['set_wallpaper', { source: 'saved' }],
    ['set_wallpaper', { source: 'saved', photo_id: '../x' }], ['set_wallpaper', { source: 'current' }], ['get_capabilities', { area: 'fan' }],
    ['cast_screen', { action: 'share' }], ['cast_screen', { action: 'stop', mode: 'mirror' }],
  ]) {
    assert.equal((await call(name, args)).failed, true, name + JSON.stringify(args));
  }
  assert.deepEqual(calls, []);
});

test('says when a tool needs a newer Luma', async () => {
  await pair();
  for (const [name, args] of [['press_keys', { keys: ['ok'] }], ['set_sound', { muted: true }], ['get_capabilities', {}], ['open', { name: 'wifi' }]]) {
    const { structuredContent } = await client.callTool({ name, arguments: args });
    assert.equal(structuredContent.error.code, 'needs_update', name);
  }
  assert.deepEqual(calls, []);
});

test('refuses bad input without contacting the projector', async () => {
  await pair();
  for (const [name, args] of [
    ['set_volume', { percent: 101 }], ['control_playback', { action: 'buy' }], ['play_saved_video', { episode: '../home' }],
    ['play_youtube', { video: 'https://evil.example/watch?v=lqiN98z6Dak' }], ['open', { name: 'Netflix' }], ['open', { name: 'tube' }],
  ]) {
    assert.equal((await call(name, args)).failed, true, name);
  }
  assert.deepEqual(calls, []);
});

test('says when this Luma cannot open a video by ID', async () => {
  watch = false;
  await pair();
  assert.match((await call('play_youtube', { video: 'lqiN98z6Dak' })).text, /Use search/);
  assert.deepEqual(calls, []);
});

test('never repeats a command that may have arrived', async () => {
  await pair();
  mode = 'drop';
  control = () => confirmed('Done.');
  const { structuredContent } = await client.callTool({ name: 'press_keys', arguments: { keys: ['down'] } });
  assert.deepEqual([structuredContent.error.code, structuredContent.error.safe_to_retry], ['no_reply', false]);
  assert.equal(calls.length, 1);
});

test('explains a removed pairing and a projector that is off', async () => {
  await pair();
  mode = 'removed';
  assert.match((await call('get_status')).text, /Pair it again/);
  await client.close();
  await connect('http://127.0.0.1:1');
  assert.match((await call('get_status')).text, /Could not reach the projector/);
});

test('reads YouTube links', () => {
  for (const link of ['lqiN98z6Dak', 'https://www.youtube.com/watch?v=lqiN98z6Dak&list=x', 'https://m.youtube.com/shorts/lqiN98z6Dak', 'https://youtube.com/live/lqiN98z6Dak?si=1']) {
    assert.equal(youtubeId(link), 'lqiN98z6Dak');
  }
  for (const bad of ['', 'hello', 'https://youtube.com/@someone', 'https://youtube.com.evil.example/watch?v=lqiN98z6Dak']) {
    assert.throws(() => youtubeId(bad));
  }
});

/** Calls find_videos with pretend answers from YouTube. */
async function find(answers, youtubeKey = 'k'.repeat(39)) {
  const asked = [];
  const server = createServer({}, { youtubeKey, fetcher: async (url, { headers }) => {
    asked.push([String(url), headers['x-goog-api-key']]);
    const [status, body] = answers.shift();
    return new Response(JSON.stringify(body), { status });
  } });
  const [ours, theirs] = InMemoryTransport.createLinkedPair();
  const viewer = new Client({ name: 'test', version: '1' });
  await Promise.all([server.connect(ours), viewer.connect(theirs)]);
  const { content, isError } = await viewer.callTool({ name: 'find_videos', arguments: { query: 'Arijit & friends' } });
  return { text: content[0].text, failed: Boolean(isError), asked };
}

test('lists videos to choose from', async () => {
  const snippet = { title: 'Tum Hi Ho &amp; more', channelTitle: 'T-Series', publishedAt: '2026-01-02T03:04:05Z', liveBroadcastContent: 'none' };
  const { text, asked } = await find([
    [200, { items: [{ id: { videoId: 'lqiN98z6Dak' }, snippet }] }],
    [200, { items: [{ id: 'lqiN98z6Dak', contentDetails: { duration: 'PT4M22S' } }] }],
  ]);
  assert.deepEqual(JSON.parse(text), [{ number: 1, id: 'lqiN98z6Dak', title: 'Tum Hi Ho & more', channel: 'T-Series', length: '4:22', published: '2026-01-02' }]);
  assert.match(asked[0][0], /q=Arijit\+%26\+friends/);
  assert.ok(asked.every(([url, key]) => key && !url.includes(key)));
});

test('falls back to web search without a key, or when the day\'s searches are used up', async () => {
  for (const key of ['', '${user_config.youtube_api_key}']) assert.match((await find([], key)).text, /web search/);
  const { text, failed } = await find([[403, { error: { errors: [{ reason: 'quotaExceeded' }] } }]]);
  assert.match(text, /used up/);
  assert.ok(failed);
});

test('writes lengths the usual way', () => {
  assert.deepEqual(['PT4M5S', 'PT1H2M', 'PT45S', 'P1DT1S', 'P0D', undefined].map(length), ['4:05', '1:02:00', '0:45', '24:00:01', undefined, undefined]);
});
