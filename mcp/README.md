# Luma MCP

Lets Claude and ChatGPT control Luma from a computer on the home Wi-Fi. It uses the same requests as the phone page and is paired like a phone. Nothing is public.

- `luma.js` talks to Luma. `tools.js` has the tools. `youtube.js` finds videos to choose from in the chat. `server.js` runs them over stdio.
- `npm ci && npm test && ./build.sh` makes `dist/luma-projector.mcpb` (Claude desktop app) and `dist/luma-projector.mjs` (ChatGPT desktop app, Codex, Claude Code).
- The key is in `~/.config/luma/key.json`, readable only by its owner and shared by every app on that computer. Removing "Claude and ChatGPT" under Connections on the projector makes it useless.
- `play_youtube` needs a Luma version that reports `"watch": true` in `/state`. Older ones get an error that points to search.
- `open_power_menu` needs Luma 0.20 and only opens Android's own menu. The user chooses Power off, and turns the projector on with its remote. Android's sleep froze this projector (0.18, 27 December 2026), so version 0.3.0, which had `turn_projector`, must not be used.
- `find_videos` uses Google's official YouTube Data API with the owner's free key (`YOUTUBE_API_KEY`, 100 searches a day). Without a key, the assistant is told to use its own web search.
- Since 0.5.0 every command goes through Luma's control layer (`/control/<name>`, Luma 0.21), which checks the owner's permission, does it, looks whether it worked and answers with the same fields. With an older Luma the first nine tools work as before, and the new ones say that they need an update.
- Tools: `get_status`, `get_capabilities`, `find_videos`, `play_youtube`, `play_saved_video`, `search`, `open`, `control_playback`, `get_playback_context`, `seek_to`, `seek_by` (these three need Luma 0.27), `set_volume`, `set_sound`, `press_keys`, `scroll`, `type_text`, `set_wallpaper`, `open_power_menu`, `get_screen_context`, `list_screen_options`, `get_focused_element`, `select_element`, `scroll_to_element`, `navigate_to`, `stop_navigation`, `verify_screen` (the last five need Luma 0.25), `cast_screen` (needs Luma 0.26 and the Mac app in `mac/`), and on a computer `connect_projector`.
- Arrows, typing and wallpapers are off for each assistant until the owner switches them on, on the projector under Connections, Added connections. Only Luma decides this.
- ChatGPT keeps the old list of tools until its connection to Luma is refreshed in its settings.
- A request is sent again only when it certainly never reached the projector. Each has an ID, and Luma never acts twice on the same one.

`LUMA_URL` and `LUMA_KEY_FILE` override the address and key file for tests.

## Away from home: the relay
`relay/` is a Cloudflare Worker for the free plan. Claude and ChatGPT connect to `https://<address>/mcp`, and Luma keeps one outgoing WebSocket to `/projector`. Nothing can connect to the projector itself.

- **Sign-in:** the user types the six-digit code from Connections on the projector. Luma pairs the assistant like a phone. The key it returns is stored encrypted with the assistant's sign-in. Removing it under Connections ends access.
- **Limits:** only claude.ai, claude.com and chatgpt.com can receive a sign-in. Five wrong codes stop sign-in for 10 minutes. Luma accepts only the requests in `RelayLink.allowed`, whatever the relay sends.
- **Ownership:** the first projector to connect claims the relay with its own random key. Connect Luma right after the first deployment, and check that it is accepted. If another one got there first, or the app was reinstalled, change `OWNER_SLOT` in `relay/wrangler.jsonc` and deploy again.
- **Stored in Cloudflare:** sign-in records, a hash of the projector's key, and the times of wrong codes. No commands or searches.
- `luma-app/RelayLink.java` is Luma's side. It has no libraries. The app's own copy is the one in `home/`.
- `JSON_JAR=<org.json jar> npm run test:relay` runs the real relay in Cloudflare's local runtime against the real `RelayLink`.
- Deploy with `npx wrangler deploy -c relay/wrangler.jsonc`. Undo with `npx wrangler delete -c relay/wrangler.jsonc`.
