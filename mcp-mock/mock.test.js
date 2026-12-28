import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { request } from 'node:http';
import { fileURLToPath } from 'node:url';
import { after, before, describe, test } from 'node:test';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js';
import { MockProjector } from './router.js';
import { createHttp } from './server.js';

const read = (name) => JSON.parse(readFileSync(new URL(`../contract/${name}`, import.meta.url), 'utf8'));

describe('shared command cases', () => {
  const cases = read('cases.json').cases.filter((c) => c.mock);
  assert.ok(cases.length > 5);
  for (const c of cases) {
    test(c.name, () => {
      const result = new MockProjector(read('test-videos.json')).handle(c.request.command, c.request.args);
      assert.equal(result.simulated, true);
      assert.equal(result.state, c.expect.state);
      assert.equal(result.reason, c.expect.reason);
    });
  }
});

async function exercise(client) {
  const { tools } = await client.listTools();
  assert.deepEqual(tools.map((t) => t.name), ['get_status', 'play_video']);
  assert.equal(tools[0].annotations.readOnlyHint, true);
  assert.equal(tools[1].annotations.readOnlyHint, false);
  const call = async (name, args) => JSON.parse((await client.callTool({ name, arguments: args })).content[0].text);

  const played = await call('play_video', { saved_id: 'sample-part-6' });
  assert.equal(played.simulated, true);
  assert.equal(played.state, 'launched');
  const status = await call('get_status', {});
  assert.equal(status.simulated, true);
  assert.equal(status.playback.requested, 'sample-part-6');
  assert.equal(status.playback.state, 'unknown');
  assert.equal((await call('navigate', { action: 'ok' })).reason, 'unknown_command');
}

test('works over stdio', async () => {
  const client = new Client({ name: 'test', version: '0' });
  await client.connect(new StdioClientTransport({
    command: process.execPath, args: [fileURLToPath(new URL('server.js', import.meta.url))], stderr: 'ignore',
  }));
  try {
    await exercise(client);
  } finally {
    await client.close();
  }
});

describe('HTTP', () => {
  const server = createHttp();
  let url;
  before(() => new Promise((done) => server.listen(0, '127.0.0.1', () => {
    url = new URL(`http://127.0.0.1:${server.address().port}/mcp`);
    done();
  })));
  after(() => server.close());

  test('works over streamable HTTP', async () => {
    const client = new Client({ name: 'test', version: '0' });
    await client.connect(new StreamableHTTPClientTransport(url));
    await exercise(client);
    await client.close();
  });

  const status = (headers) => new Promise((done, fail) => {
    request(url, { method: 'POST', headers }, (res) => { res.resume(); done(res.statusCode); }).on('error', fail).end('{}');
  });
  test('refuses a web page', async () => assert.equal(await status({ origin: 'https://evil.example' }), 403));
  test('refuses another host name', async () => assert.equal(await status({ host: 'evil.example' }), 403));
});
