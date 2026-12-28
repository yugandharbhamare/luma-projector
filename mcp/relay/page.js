const escape = (text) => text.replace(/[&<>"']/g, (char) => `&#${char.charCodeAt(0)};`);

const page = (body) => `<!doctype html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>Connect to Luma</title>
<style>
  :root { color-scheme: dark; }
  body { margin: 0; min-height: 100dvh; display: grid; place-items: center; background: #10141c; color: #f3f1ec;
    font: 17px/1.5 system-ui, sans-serif; }
  main { width: min(340px, 100vw - 48px); padding: 24px 0; }
  h1 { font-size: 26px; line-height: 1.2; margin: 0 0 12px; font-weight: 600; }
  p { margin: 0 0 20px; color: #b9bcc4; }
  label { display: block; margin-bottom: 8px; }
  input { box-sizing: border-box; width: 100%; padding: 14px; border: 1px solid #596073; border-radius: 12px;
    background: #1a202c; color: inherit; font: 600 28px/1.2 ui-monospace, monospace; letter-spacing: .3em; text-align: center; }
  button { width: 100%; min-height: 50px; margin-top: 12px; border: 0; border-radius: 12px; font: inherit; font-weight: 600;
    background: #f0c987; color: #1c1508; cursor: pointer; }
  button.plain { background: none; color: #b9bcc4; font-weight: 400; }
  :focus-visible { outline: 3px solid #f0c987; outline-offset: 2px; }
  .problem { color: #ffb4a4; }
</style>
<main>${body}</main>
</html>`;

const respond = (body, status, headers = new Headers()) => {
  headers.set('content-type', 'text/html; charset=utf-8');
  headers.set('cache-control', 'no-store');
  headers.set('referrer-policy', 'no-referrer');
  headers.set('x-content-type-options', 'nosniff');
  return new Response(page(body), { status, headers });
};

export const textPage = (text, status) => respond(`<h1>${escape(text)}</h1>`, status);

export const signInPage = ({ assistant, host, handle, problem }, headers) => respond(`
<h1>Let ${escape(assistant)} control your projector?</h1>
<p>It can open apps, search, play videos and change the volume, from anywhere. Access goes to ${escape(host)}. Continue only if you just started this yourself.</p>
<form method="post">
  <input type="hidden" name="handle" value="${escape(handle)}">
  <label for="code">On the projector, open Luma, then Connections. Type the code it shows.</label>
  ${problem ? `<p class="problem" role="alert">${escape(problem)}</p>` : ''}
  <input id="code" name="code" inputmode="numeric" autocomplete="off" maxlength="7" required autofocus>
  <button name="decision" value="approve">Connect</button>
  <button class="plain" name="decision" value="deny" formnovalidate>Cancel</button>
</form>`, 200, headers);
