import { DurableObject } from 'cloudflare:workers';
import { AuthorizationError, OAuthProvider } from '@cloudflare/workers-oauth-provider';
import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js';
import { Luma, LumaError } from '../luma.js';
import { createServer } from '../tools.js';
import { signInPage, textPage } from './page.js';

/** Sign-ins may only be sent back to these assistants, so no other site can collect one. */
const ASSISTANTS = { 'claude.ai': 'Claude', 'claude.com': 'Claude', 'chatgpt.com': 'ChatGPT' };
const REPLY_MS = 25_000;
const MAX_BODY = 64 * 1024;
const MAX_WRONG_CODES = 5;
const WRONG_CODES_MS = 10 * 60_000;
const DAY = 24 * 60 * 60;

const projector = (env) => env.PROJECTOR.get(env.PROJECTOR.idFromName(env.OWNER_SLOT));

/** Holds the one connection that Luma opens to the relay, and passes requests over it. Stores no commands. */
export class Projector extends DurableObject {
  waiting = new Map();

  constructor(ctx, env) {
    super(ctx, env);
    // Answered without waking this object, so an idle projector costs nothing.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
  }

  /** The first projector to connect claims the relay with its own random key. Only its hash is kept. */
  async fetch(request) {
    const key = request.headers.get('authorization')?.match(/^Bearer ([\w-]{32,})$/)?.[1];
    if (!key || request.headers.get('upgrade') !== 'websocket') return new Response('Not found', { status: 404 });
    const hash = await sha256(key);
    const owner = await this.ctx.storage.get('owner');
    if (owner && owner !== hash) return new Response('Another projector uses this relay.', { status: 403 });
    if (!owner) await this.ctx.storage.put('owner', hash);

    for (const old of this.ctx.getWebSockets()) old.close(1000, 'Replaced');
    const { 0: client, 1: server } = new WebSocketPair();
    this.ctx.acceptWebSocket(server);
    return new Response(null, { status: 101, webSocket: client });
  }

  /** Sends one request to Luma. Resolves to { status, body }, or { offline } or { timeout }. */
  async ask(request) {
    const socket = this.ctx.getWebSockets().find((each) => each.readyState === WebSocket.OPEN);
    if (!socket) return { offline: true };
    const id = crypto.randomUUID();
    return new Promise((resolve) => {
      const timer = setTimeout(() => this.#finish(id, { timeout: true }), REPLY_MS);
      this.waiting.set(id, { resolve, timer, socket });
      try {
        socket.send(JSON.stringify({ id, ...request }));
      } catch {
        this.#finish(id, { offline: true });
      }
    });
  }

  /** Pairs with the code on the projector. Guessing is limited here as well as in Luma. */
  async pair(code, name) {
    const now = Date.now();
    const wrong = ((await this.ctx.storage.get('wrong')) ?? []).filter((at) => now - at < WRONG_CODES_MS);
    if (wrong.length >= MAX_WRONG_CODES) return { limited: true };
    // Counted before asking, so guesses sent at the same time cannot slip past the limit.
    await this.ctx.storage.put('wrong', [...wrong, now]);
    const reply = await this.ask({ method: 'POST', path: '/pair', body: JSON.stringify({ code, name }) });
    if (reply.status === 200) await this.ctx.storage.delete('wrong');
    return reply;
  }

  webSocketMessage(socket, message) {
    let reply;
    try {
      reply = JSON.parse(message);
    } catch {
      return;
    }
    if (Number.isInteger(reply?.status)) this.#finish(reply.id, { status: reply.status, body: String(reply.body ?? '') });
  }

  webSocketClose(socket) {
    this.#lost(socket);
  }

  webSocketError(socket) {
    this.#lost(socket);
  }

  #lost(socket) {
    // The command may have run before the connection broke, so this is not "offline".
    for (const [id, { socket: used }] of this.waiting) if (used === socket) this.#finish(id, { timeout: true });
  }

  #finish(id, result) {
    const wait = this.waiting.get(id);
    if (!wait) return;
    clearTimeout(wait.timer);
    this.waiting.delete(id);
    wait.resolve(result);
  }
}

class RelayLuma extends Luma {
  lost = 'The projector has removed this connection. Ask the user to disconnect and reconnect Luma in the connector settings, with Connections open on the projector.';

  constructor(env, key) {
    super();
    this.env = env;
    this.phoneKey = key;
  }

  key() {
    return this.phoneKey;
  }

  async send(method, path, args, key) {
    const reply = await projector(this.env).ask({ method, path, key, body: args ? JSON.stringify(args) : '' });
    if (reply.offline) throw new LumaError('The projector is not connected. It must be on and online. After it is switched on, this can take a few minutes.', { code: 'projector_offline', retry: true });
    if (reply.timeout) throw new LumaError('The projector did not answer in time. The command may still have worked, so check with get_status before repeating it.', { code: 'no_reply' });
    return reply;
  }
}

const mcp = {
  async fetch(request, env, ctx) {
    if (request.method !== 'POST') return new Response(null, { status: 405, headers: { allow: 'POST' } });
    if (Number(request.headers.get('content-length')) > MAX_BODY) return new Response(null, { status: 413 });
    const server = createServer(new RelayLuma(env, ctx.props.key), { youtubeKey: env.YOUTUBE_API_KEY });
    const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
    await server.connect(transport);
    return transport.handleRequest(request);
  },
};

function assistantFor(redirectUri) {
  const url = new URL(redirectUri);
  return url.protocol === 'https:' && Object.hasOwn(ASSISTANTS, url.host) ? ASSISTANTS[url.host] : null;
}

async function showSignIn(request, env, problem) {
  const oauth = env.OAUTH_PROVIDER;
  const asked = await oauth.parseAuthRequest(new Request(request.url));
  const assistant = assistantFor(asked.redirectUri);
  if (!assistant) return textPage('Only Claude and ChatGPT can connect to this projector.', 403);
  const { handle, headers } = await oauth.beginConsent(asked);
  return signInPage({ assistant, host: new URL(asked.redirectUri).host, handle, problem }, headers);
}

async function signIn(request, env) {
  const form = await request.formData();
  const oauth = env.OAUTH_PROVIDER;
  const handle = String(form.get('handle'));
  if (form.get('decision') === 'deny') {
    const { headers } = await oauth.denyConsent(request, handle);
    return new Response(null, { status: 302, headers });
  }
  const code = String(form.get('code')).replace(/\s/g, '');
  if (!/^\d{6}$/.test(code)) return showSignIn(request, env, 'Type the six digits from the projector.');

  // First, because this proves that the form was opened in this browser. It works once.
  const { request: asked, headers } = await oauth.approveConsent(request, handle);
  const assistant = assistantFor(asked.redirectUri);
  if (!assistant) return textPage('Only Claude and ChatGPT can connect to this projector.', 403);
  const reply = await projector(env).pair(code, `${assistant} (internet)`);
  if (reply.status !== 200) {
    return showSignIn(request, env, reply.limited ? 'Too many wrong codes. Wait 10 minutes, then try again.'
      : reply.offline ? 'The projector is not connected. Check that it is on and online, then try again.'
        : reply.timeout ? 'The projector did not answer. Try again.'
          : 'That code did not work. Check that Connections is open on the projector, and type the code it shows now.');
  }
  const { redirectTo } = await oauth.completeAuthorization({
    request: asked, userId: 'owner', metadata: { assistant }, scope: asked.scope, props: { key: JSON.parse(reply.body).key },
    revokeExistingGrants: false, // The other phone's owner may use the same assistant.
  });
  headers.set('location', redirectTo);
  return new Response(null, { status: 302, headers });
}

const pages = {
  async fetch(request, env) {
    const { pathname } = new URL(request.url);
    if (pathname === '/projector') return projector(env).fetch(request);
    if (pathname !== '/authorize') return new Response('Not found', { status: 404 });
    try {
      if (request.method === 'GET') return await showSignIn(request, env);
      if (request.method === 'POST') return await signIn(request, env);
      return new Response(null, { status: 405 });
    } catch (error) {
      if (error instanceof AuthorizationError) return textPage('This page has expired. Go back to the app and connect again.', 400);
      throw error;
    }
  },
};

function provider(origin) {
  return new OAuthProvider({
    apiRoute: '/mcp',
    apiHandler: mcp,
    defaultHandler: pages,
    authorizeEndpoint: '/authorize',
    tokenEndpoint: '/token',
    clientRegistrationEndpoint: '/register',
    clientRegistrationCallback: ({ clientMetadata }) => {
      const uris = clientMetadata.redirect_uris;
      if (!Array.isArray(uris) || !uris.length || !uris.every((uri) => URL.canParse(uri) && assistantFor(uri))) {
        return { code: 'invalid_redirect_uri', description: 'Only Claude and ChatGPT can connect.' };
      }
    },
    resourceMetadata: { resource: `${origin}/mcp`, authorization_servers: [origin] },
    accessTokenTTL: DAY,
    refreshTokenTTL: 90 * DAY,
    refreshTokenIdleTTL: 90 * DAY,
  });
}

async function sha256(text) {
  const bytes = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)));
  return btoa(String.fromCharCode(...bytes));
}

export default {
  fetch: (request, env, ctx) => provider(new URL(request.url).origin).fetch(request, env, ctx),
};
