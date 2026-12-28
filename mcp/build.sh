#!/usr/bin/env bash
# Makes dist/luma-projector.mcpb for Claude, and dist/luma-projector.mjs, the same server as one file for ChatGPT.
set -euo pipefail
cd "$(dirname "$0")"
rm -rf dist && mkdir -p dist/bundle
npx esbuild server.js --bundle --platform=node --target=node20 --format=esm --outfile=dist/bundle/server.mjs \
    --banner:js="import { createRequire } from 'node:module'; const require = createRequire(import.meta.url);" --log-level=warning
cp manifest.json icon.png dist/bundle/
npx mcpb validate dist/bundle/manifest.json
npx mcpb pack dist/bundle dist/luma-projector.mcpb
cp dist/bundle/server.mjs dist/luma-projector.mjs
