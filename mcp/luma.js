/** A failure with a message the user can act on. The codes are the same as in Luma's own replies. */
export class LumaError extends Error {
  constructor(message, { code = 'invalid_value', retry = false } = {}) {
    super(message);
    this.code = code;
    this.retry = retry;
  }
}

/**
 * Luma's commands, whichever way they travel. A subclass gives `key()`, `send(method, path, args, key)`, which
 * resolves to { status, body }, and `lost`, the advice for when the projector no longer knows this connection.
 */
export class Luma {
  async state() {
    return JSON.parse(await this.#ask('GET', '/state'));
  }

  /** Runs one command and returns Luma's own sentence about it. */
  run(action, args = {}) {
    return this.#ask('POST', `/do/${action}`, args);
  }

  /**
   * Runs one command through Luma's control layer and returns its checked reply, or null when this Luma is older than
   * 0.21 and has none. The request ID lets Luma recognise the same request, so it never acts twice.
   */
  async control(name, args = {}) {
    const request = { ...args, request_id: crypto.randomUUID() };
    const { status, body } = await this.send('POST', `/control/${name}`, request, await this.key());
    if (status === 404) return null;
    return JSON.parse(this.#checked(status, body));
  }

  async #ask(method, path, args) {
    const { status, body } = await this.send(method, path, args, await this.key());
    return this.#checked(status, body);
  }

  #checked(status, body) {
    if (status === 401) throw new LumaError(this.lost, { code: 'permission_missing', retry: true });
    if (status !== 200) throw new LumaError(body || `The projector answered with error ${status}.`, { code: 'no_reply' });
    return body;
  }
}
