import { chmod, mkdir, readFile, writeFile } from 'node:fs/promises';
import http from 'node:http';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { Luma, LumaError } from './luma.js';

const NOT_SENT = new Set(['ENOTFOUND', 'EAI_AGAIN', 'ECONNREFUSED', 'EHOSTUNREACH', 'ENETUNREACH', 'EHOSTDOWN']);
/** Luma can take 12 seconds to confirm that a video plays. */
const TIMEOUT_MS = 25_000;

/** Talks to Luma on the projector over the home network, as one more paired phone. */
export class HomeWifiLuma extends Luma {
  lost = 'The projector no longer knows this computer. Pair it again with connect_projector.';

  constructor({
    address = process.env.LUMA_URL ?? 'http://luma.local:8765',
    keyFile = process.env.LUMA_KEY_FILE ?? join(homedir(), '.config', 'luma', 'key.json'),
    timeoutMs = TIMEOUT_MS,
  } = {}) {
    super();
    this.address = address;
    this.keyFile = keyFile;
    this.timeoutMs = timeoutMs;
  }

  async pair(code, name) {
    const { status, body } = await this.send('POST', '/pair', { code, name });
    if (status !== 200) throw new LumaError(body);
    await mkdir(dirname(this.keyFile), { recursive: true, mode: 0o700 });
    await writeFile(this.keyFile, JSON.stringify({ key: JSON.parse(body).key }), { mode: 0o600 });
    await chmod(this.keyFile, 0o600); // The mode above only applies to a new file.
  }

  async key() {
    try {
      // Read every time, because Claude and ChatGPT share this file and either may pair.
      return JSON.parse(await readFile(this.keyFile, 'utf8')).key;
    } catch {
      throw new LumaError('This computer is not paired with the projector yet. Ask the user to open Connections in Luma on the projector and read out the six-digit code, then call connect_projector.', { code: 'permission_missing', retry: true });
    }
  }

  async send(method, path, args, key) {
    try {
      return await this.#request(method, path, args, key);
    } catch (error) {
      if (!NOT_SENT.has(error.code)) throw this.#explain(error);
    }
    // Nothing reached the projector, so a second try cannot repeat a command.
    try {
      return await this.#request(method, path, args, key);
    } catch (error) {
      throw this.#explain(error);
    }
  }

  #explain(error) {
    if (error.code === 'TIMEOUT') {
      return new LumaError('The projector did not answer in time. The command may still have worked, so check with get_status before repeating it.', { code: 'no_reply' });
    }
    if (!NOT_SENT.has(error.code)) {
      return new LumaError('The connection to the projector broke. The command may still have worked, so check with get_status before repeating it.', { code: 'no_reply' });
    }
    return new LumaError(`Could not reach the projector (${error.code}). It must be on, with this computer on the same Wi-Fi. On a Mac, this app also needs to be allowed under System Settings, Privacy & Security, Local Network.`,
      { code: 'projector_offline', retry: true });
  }

  #request(method, path, args, key) {
    return new Promise((resolve, reject) => {
      const body = args && JSON.stringify(args);
      const request = http.request(new URL(path, this.address), {
        method,
        family: 4, // Luma has no IPv6 address, and looking for one on .local names is slow.
        agent: false,
        headers: {
          ...(key && { authorization: `Bearer ${key}` }),
          ...(body && { 'content-type': 'application/json', 'content-length': Buffer.byteLength(body) }),
        },
      }, (response) => {
        const parts = [];
        response.on('data', (part) => parts.push(part));
        response.on('error', reject);
        response.on('end', () => {
          clearTimeout(timer);
          resolve({ status: response.statusCode, body: Buffer.concat(parts).toString('utf8') });
        });
      });
      const timer = setTimeout(
        () => request.destroy(Object.assign(new Error('timeout'), { code: 'TIMEOUT' })), this.timeoutMs);
      request.on('error', (error) => {
        clearTimeout(timer);
        reject(error);
      });
      request.end(body);
    });
  }
}
