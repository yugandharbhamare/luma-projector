import { LumaError } from './luma.js';

const API = 'https://www.googleapis.com/youtube/v3/';
const RESULTS = 6;
const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', '#39': "'" };

/** YouTube sends titles with HTML escapes. */
const plain = (text) => text.replace(/&(amp|lt|gt|quot|#39);/g, (_, name) => ENTITIES[name]);

/** "PT1H2M3S" becomes "1:02:03". Live streams have no length. */
export function length(iso) {
  const [, days = 0, hours = 0, minutes = 0, seconds = 0] = iso?.match(/^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$/) ?? [];
  const h = Number(days) * 24 + Number(hours);
  if (!h && !Number(minutes) && !Number(seconds)) return undefined;
  return [...(h ? [h] : []), h ? String(minutes).padStart(2, '0') : minutes, String(seconds).padStart(2, '0')].join(':');
}

/** Finds videos through Google's official API. A free key allows 100 searches a day. */
export async function findVideos(query, key, fetcher = fetch) {
  const get = async (path, params) => {
    let response;
    try {
      // The key goes in a header, so it cannot end up in an address or an error message.
      response = await fetcher(`${API}${path}?${new URLSearchParams(params)}`, {
        headers: { 'x-goog-api-key': key }, signal: AbortSignal.timeout(10_000),
      });
    } catch {
      throw new LumaError('Could not reach YouTube. Try again, or find the video with web search.');
    }
    if (response.ok) return response.json();
    const reason = (await response.json().catch(() => null))?.error?.errors?.[0]?.reason;
    throw new LumaError(/quota|rateLimit/i.test(reason)
      ? 'Today\'s 100 free YouTube searches are used up. Find the video with web search instead.'
      : `YouTube refused the search (${reason ?? response.status}). The user may need to check the YouTube key. Until then, use web search.`);
  };
  const { items: found = [] } = await get('search', { part: 'snippet', type: 'video', maxResults: RESULTS, q: query });
  if (!found.length) return [];
  const { items: details = [] } = await get('videos', { part: 'contentDetails', id: found.map((item) => item.id.videoId).join(',') });
  const lengths = new Map(details.map((item) => [item.id, length(item.contentDetails.duration)]));
  return found.map(({ id, snippet }, index) => ({
    number: index + 1, id: id.videoId, title: plain(snippet.title), channel: plain(snippet.channelTitle),
    length: snippet.liveBroadcastContent === 'live' ? 'live' : lengths.get(id.videoId), published: snippet.publishedAt?.slice(0, 10),
  }));
}
