import { readFileSync } from 'node:fs';
import Ajv from 'ajv';

const read = (name) => JSON.parse(readFileSync(new URL(`../contract/${name}`, import.meta.url), 'utf8'));

export const contract = read('commands.json');
export const EXPOSED = ['get_status', 'play_video'];

const ajv = new Ajv();
const validators = Object.fromEntries(EXPOSED.map((name) => [name, ajv.compile(contract.commands[name].args)]));

/** Pretends to be a projector with Luma on screen. Nothing leaves this process. */
export class MockProjector {
  constructor(videos = read('videos.json'), clock = Date.now) {
    this.videos = new Map(videos.map((video) => [video.id, video]));
    this.clock = clock;
    this.requested = null;
  }

  savedIds() {
    return [...this.videos.keys()];
  }

  handle(command, args) {
    return { simulated: true, ...this.#decide(command, args) };
  }

  #decide(command, args) {
    if (!EXPOSED.includes(command)) return { state: 'failed', reason: 'unknown_command' };
    if (!validators[command](args)) return { state: 'failed', reason: 'invalid_arguments' };
    return command === 'get_status' ? this.#status() : this.#play(args.saved_id);
  }

  #status() {
    return {
      state: 'accepted',
      device_time_ms: this.clock(),
      connectivity: 'online',
      screen_revision: 0,
      supported_actions: ['play_video'],
      // The mock never says "playing": nothing here can observe playback.
      playback: {
        ...(this.requested && { requested: this.requested.id }),
        state: 'unknown',
        identity: 'unavailable',
      },
    };
  }

  #play(savedId) {
    const video = this.videos.get(savedId);
    if (!video) return { state: 'failed', reason: 'unknown_video' };
    if (!video.verified || !video.youtube_id) return { state: 'failed', reason: 'unverified_video' };
    this.requested = video;
    return {
      state: 'launched',
      saved_id: video.id,
      title: video.title,
      message: 'Simulated. No projector was contacted and nothing is playing.',
    };
  }
}
