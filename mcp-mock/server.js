import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';
import { Server } from '@modelcontextprotocol/sdk/server/index.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js';
import { CallToolRequestSchema, ListToolsRequestSchema } from '@modelcontextprotocol/sdk/types.js';
import { contract, EXPOSED, MockProjector } from './router.js';

export function createMock(projector = new MockProjector()) {
  const server = new Server({ name: 'luma-mock', version: contract.version }, { capabilities: { tools: {} } });

  server.setRequestHandler(ListToolsRequestSchema, async () => ({
    tools: EXPOSED.map((name) => {
      const { description, args, read_only: readOnly } = contract.commands[name];
      const saved = name === 'play_video' ? ` Saved videos: ${projector.savedIds().join(', ')}.` : '';
      return {
        name,
        description: `${description}${saved} This is a mock and controls nothing.`,
        inputSchema: args,
        annotations: { readOnlyHint: readOnly, destructiveHint: false, idempotentHint: readOnly, openWorldHint: false },
      };
    }),
  }));

  server.setRequestHandler(CallToolRequestSchema, async ({ params }) => {
    const result = projector.handle(params.name, params.arguments ?? {});
    // stderr, because stdout carries the protocol in stdio mode.
    console.error(JSON.stringify({ at: new Date().toISOString(), tool: params.name, state: result.state, reason: result.reason }));
    return { content: [{ type: 'text', text: JSON.stringify(result) }], isError: result.state === 'failed' };
  });
  return server;
}

/** Loopback only. There is no sign-in, so this must never be exposed through a tunnel. */
export function createHttp(projector = new MockProjector()) {
  return createServer(async (req, res) => {
    const host = (req.headers.host ?? '').replace(/:\d+$/, '');
    if (!['127.0.0.1', 'localhost'].includes(host) || req.headers.origin) return res.writeHead(403).end();
    if (req.url !== '/mcp') return res.writeHead(404).end();
    if (req.method !== 'POST') return res.writeHead(405, { Allow: 'POST' }).end();
    const server = createMock(projector);
    const transport = new StreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
    res.on('close', () => {
      transport.close();
      server.close();
    });
    await server.connect(transport);
    await transport.handleRequest(req, res);
  });
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  if (process.argv.includes('--http')) {
    const port = Number(process.env.PORT ?? 8788);
    createHttp().listen(port, '127.0.0.1', () => console.error(`Luma mock on http://127.0.0.1:${port}/mcp`));
  } else {
    await createMock().connect(new StdioServerTransport());
  }
}
