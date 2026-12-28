#!/usr/bin/env node
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { HomeWifiLuma } from './home-wifi.js';
import { createServer } from './tools.js';

await createServer(new HomeWifiLuma(), { youtubeKey: process.env.YOUTUBE_API_KEY }).connect(new StdioServerTransport());
