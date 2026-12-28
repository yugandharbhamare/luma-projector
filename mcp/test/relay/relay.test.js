// Runs the real relay in Cloudflare's local runtime against the real RelayLink. Set JSON_JAR to an org.json jar.
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { createHash, randomBytes } from 'node:crypto';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, before, test } from 'node:test';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js';

const root = new URL('../../', import.meta.url).pathname;
const PORT = 8799, BASE = `http://localhost:${PORT}`;
const CALLBACK = 'https://claude.ai/api/mcp/auth_callback';
const KEY = randomBytes(32).toString('base64url');
const scratch = mkdtempSync(join(tmpdir(), 'relay-'));
const log = [];
let worker, luma;

async function until(check, what, ms = 60_000) {
  for (const end = Date.now() + ms; Date.now() < end; await new Promise((r) => setTimeout(r, 50))) if (await check()) return;
  throw new Error(`Timed out: ${what}\n${log.slice(-20).join('')}`);
}

function start(command, args, options = {}) {
  const child = spawn(command, args, { detached: true, ...options });
  child.lines = '';
  for (const stream of [child.stdout, child.stderr]) stream.on('data', (data) => { child.lines += data; log.push(String(data)); });
  return child;
}

const stop = (child) => { try { process.kill(-child.pid); } catch { /* Already stopped. */ } };
const startLuma = (key = KEY) => start('java', ['-cp', `${scratch}:${process.env.JSON_JAR}`, 'dev.luma.home.FakeLuma', `ws://localhost:${PORT}/projector`, key]);

before(async () => {
  execFileSync('javac', ['-d', scratch, '-cp', process.env.JSON_JAR, `${root}luma-app/RelayLink.java`, `${root}test/relay/FakeLuma.java`, `${root}test/relay/android/util/Log.java`]);
  worker = start('npx', ['wrangler', 'dev', '-c', 'relay/wrangler.jsonc', '--port', PORT, '--persist-to', join(scratch, 'state')],
    { cwd: root, env: { ...process.env, WRANGLER_SEND_METRICS: 'false', CI: '1' } });
  await until(() => fetch(`${BASE}/`).then((r) => r.status === 404, () => false), 'relay start');
});

after(() => { stop(worker); if (luma) stop(luma); });

const register = (redirect) => fetch(`${BASE}/register`, {
  method: 'POST', headers: { 'content-type': 'application/json' },
  body: JSON.stringify({ client_name: '<b>x</b>', redirect_uris: [redirect], token_endpoint_auth_method: 'none' }),
});

/** Goes through sign-in like a browser. Returns a function that submits a code, and one that swaps the result for a token. */
async function openSignIn() {
  const client = await (await register(CALLBACK)).json();
  const verifier = randomBytes(32).toString('base64url');
  const url = `${BASE}/authorize?${new URLSearchParams({
    response_type: 'code', client_id: client.client_id, redirect_uri: CALLBACK, state: 's1',
    code_challenge: createHash('sha256').update(verifier).digest('base64url'), code_challenge_method: 'S256', resource: `${BASE}/mcp`,
  })}`;
  let response = await fetch(url), html, cookies;
  const read = async () => {
    html = await response.text();
    cookies = response.headers.getSetCookie().map((cookie) => cookie.split(';')[0]).join('; ');
  };
  await read();
  return {
    status: response.status, headers: response.headers, html: () => html,
    async submit(code, { withCookies = true } = {}) {
      response = await fetch(url, {
        method: 'POST', redirect: 'manual', headers: withCookies ? { cookie: cookies } : {},
        body: new URLSearchParams({ handle: html.match(/name="handle" value="([^"]+)"/)[1], code, decision: 'approve' }),
      });
      if (response.status === 302) return response.headers.get('location');
      const { status } = response;
      if (status === 200) await read();
      return status;
    },
    async token(location) {
      const answer = await fetch(`${BASE}/token`, {
        method: 'POST',
        body: new URLSearchParams({
          grant_type: 'authorization_code', code: new URL(location).searchParams.get('code'), redirect_uri: CALLBACK,
          client_id: client.client_id, code_verifier: verifier, resource: `${BASE}/mcp`,
        }),
      });
      return (await answer.json()).access_token;
    },
  };
}

let client;
const call = async (name, args = {}) => {
  const { content, isError } = await client.callTool({ name, arguments: args });
  return { text: content[0].text, failed: Boolean(isError) };
};

test('refuses strangers', async () => {
  assert.equal((await fetch(`${BASE}/mcp`, { method: 'POST', body: '{}' })).status, 401);
  assert.equal((await fetch(`${BASE}/projector`)).status, 404);
  for (const bad of ['https://evil.example/cb', 'http://localhost:1234/cb', 'https://claude.ai.evil.example/', 'http://claude.ai/cb']) {
    assert.equal((await register(bad)).status, 400, bad);
  }
});

test('explains that the projector is not connected', async () => {
  const page = await openSignIn();
  assert.equal(page.status, 200);
  assert.match(page.headers.get('content-security-policy') + page.headers.get('x-frame-options'), /frame-ancestors|DENY/);
  assert.doesNotMatch(page.html(), /<b>x/);
  assert.equal(await page.submit('123456'), 200);
  assert.match(page.html(), /not connected/);
});

test('signs in with the code on the projector', async () => {
  luma = startLuma();
  await until(() => luma.lines.includes('CONNECTED'), 'projector connection');
  const page = await openSignIn();
  assert.equal(await page.submit('123456', { withCookies: false }), 400);
  assert.equal(await page.submit('000000'), 200);
  assert.match(page.html(), /did not work/);
  const location = await page.submit('123 456');
  assert.ok(String(location).startsWith(CALLBACK), String(location));
  const token = await page.token(location);
  client = new Client({ name: 'test', version: '1' });
  await client.connect(new StreamableHTTPClientTransport(new URL(`${BASE}/mcp`), { requestInit: { headers: { authorization: `Bearer ${token}` } } }));
});

test('runs tools on the projector', async () => {
  const { tools } = await client.listTools();
  assert.equal(tools.length, 27);
  assert.ok(!tools.some((tool) => tool.name === 'connect_projector'));
  const status = JSON.parse((await call('get_status')).text);
  assert.equal(status.open_app, 'Sony LIV ₹');
  assert.equal(status.padding.length, 3000);
  assert.equal((await call('play_youtube', { video: 'lqiN98z6Dak' })).text, 'Done /control/watch');
  assert.equal((await call('open_power_menu')).text, 'Done /control/power-menu');
  assert.equal((await call('press_keys', { keys: ['down', 'ok'] })).text, 'Done /control/keys');
  assert.match((await call('get_capabilities')).text, /needs Luma 0.21/);
  assert.match(luma.lines, /POST \/control\/watch \{"id":"lqiN98z6Dak","request_id":"[\w-]{36}"\}/);
});

test('a slow command does not hold up a pause', async () => {
  const done = [];
  await Promise.all([
    call('play_saved_video', { episode: 'part-6' }).then(() => done.push('play')),
    call('control_playback', { action: 'pause' }).then(() => done.push('pause')),
  ]);
  assert.deepEqual(done, ['pause', 'play']);
});

test('stays connected while idle', async () => {
  await new Promise((resolve) => setTimeout(resolve, 5000)); // Five pings here.
  assert.ok(!luma.lines.includes('LOST'));
  assert.equal((await call('set_volume', { percent: 20 })).failed, false);
});

test('another projector cannot take over', async () => {
  const other = startLuma(randomBytes(32).toString('base64url'));
  await new Promise((resolve) => setTimeout(resolve, 3000));
  stop(other);
  assert.ok(!other.lines.includes('CONNECTED'));
  assert.equal((await call('get_status')).failed, false);
});

test('removing the connection on the projector ends access', async () => {
  await call('open', { name: 'home' });
  assert.match((await call('get_status')).text, /removed this connection/);
});

test('limits wrong codes', async () => {
  const page = await openSignIn();
  for (let i = 0; i < 5; i++) await page.submit('000000');
  assert.equal(await page.submit('123456'), 200);
  assert.match(page.html(), /Too many wrong codes/);
});

test('says so when the projector is off, and Luma connects again by itself', async () => {
  stop(luma);
  await until(async () => /not connected/.test((await call('get_status')).text), 'offline message', 10_000);
  luma = startLuma();
  await until(() => luma.lines.includes('CONNECTED'), 'second connection');
});

test('allows only the listed requests', () => {
  // The same list is in RelayLink.allowed. Luma refuses anything else even if the relay were taken over.
  const source = execFileSync('grep', ['-A8', 'static boolean allowed', `${root}luma-app/RelayLink.java`], { encoding: 'utf8' });
  assert.match(source, /\/control\/\(\?:status\|capabilities\|/); // Control checks the owner's permission for each assistant.
  assert.doesNotMatch(source, /do\/[^"]*(keys|point|photo|ask)|sleep|wake|look|tiles|siri/);
});
