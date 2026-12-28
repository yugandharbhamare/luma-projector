// Checks the phone page in a browser against a stand-in for the projector.
// Run: NODE_PATH=$(npm root -g) CHROME=<path to Chrome> node home/tests/page.js
const { chromium } = require('playwright');
const http = require('http');
const fs = require('fs');
const path = require('path');
const assert = require('assert');

const page = fs.readFileSync(path.join(__dirname, '../phone.html'), 'utf8').replace('{{version}}', '1');
const photo = fs.readFileSync(path.join(__dirname, '../res/drawable-nodpi/landscape.jpg'));
const icon = fs.readFileSync(path.join(__dirname, '../icon.png'));
const out = path.join(__dirname, '../../build/home');
const apps = names => names.map(name => ({ action: 'open/tv.' + name, name, video: name !== 'Browser' && name !== 'Files' }));
const log = [];
const paired = [];
let delay = 400;
const now = { front: '', media: '', volume: 40, screen: false, tiles: [], on: -1 };

const server = http.createServer((q, s) => {
  let body = '';
  q.on('data', d => { body += d; });
  q.on('end', () => {
    const send = (status, type, data) => s.writeHead(status, { 'Content-Type': type, 'X-Luma-Ms': 100 }).end(data);
    if (q.url === '/' || q.url.startsWith('/?')) return send(200, 'text/html; charset=utf-8', page);
    if (q.url === '/icon.png') return send(200, 'image/png', icon);
    if (q.url === '/pair' && body.includes('111111')) return send(403, 'text/plain', 'That code is not right.');
    if (q.url === '/pair') paired.push(body);
    if (q.url === '/pair' && paired.length === 2) return s.destroy(); // The Wi-Fi loses this answer.
    if (q.url === '/pair') return send(200, 'application/json', '{"key":"testkey"}');
    if (q.headers.authorization !== 'Bearer testkey') return send(401, 'text/plain', 'Add this phone again.');
    if (q.url === '/state') {
      return send(200, 'application/json', JSON.stringify({ version: '1', keys: true, volume: 40, screen: false, kept: false, now,
        place: { file: 'a.jpg', name: 'Mount Example', credit: 'Photo: A. Person, CC BY 4.0' },
        apps: apps(['YouTube', 'Prime Video', 'JioHotstar', 'Sony LIV']), all_apps: apps(['Browser', 'Files', 'YouTube']) }));
    }
    if (q.url === '/now') return send(200, 'application/json', JSON.stringify(now));
    if (q.url === '/look') return send(200, 'application/json', JSON.stringify(now));
    if (q.url === '/photo') return send(200, 'image/jpeg', photo);
    if (q.url.startsWith('/art/')) return send(200, 'image/png', icon);
    log.push({ url: q.url, body });
    if (q.url === '/do/point') return setTimeout(() => send(200, 'text/plain', ''), 100);
    if (q.url === '/do/keys') return setTimeout(() => send(200, 'text/plain', ''), delay);
    send(200, 'text/plain', 'Volume 6 of 15.');
  });
});

server.listen(0, async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROME, args: ['--no-sandbox'] });
  try {
    const url = 'http://127.0.0.1:' + server.address().port + '/';
    const phone = { viewport: { width: 402, height: 874 }, deviceScaleFactor: 2, hasTouch: true };
    const tab = await (await browser.newContext(phone)).newPage();
    tab.setDefaultTimeout(5000);
    const errors = [];
    tab.on('pageerror', e => errors.push(e.message));
    await tab.goto(url);
    assert.ok(await tab.isVisible('#pair ol') && !(await tab.isVisible('#code')), 'a new phone is asked to scan');
    await tab.screenshot({ path: out + '/page-new.png' });
    await tab.click('#type');
    await tab.fill('#code', '123456');
    await tab.fill('#name', 'Test phone');
    await tab.click('#typing button');
    await tab.waitForSelector('#apps button');
    await tab.waitForFunction(() => document.querySelectorAll('#apps [aria-label]').length === 6);
    await tab.waitForFunction(() => localStorage.getItem('luma-soft-file') === 'a.jpg');
    const pressed = () => log.filter(l => l.url === '/do/keys').flatMap(l => JSON.parse(l.body).keys).join(' ');
    const key = k => tab.click(`#remote [data-key=${k}]`);
    const scanned = await (await browser.newContext(phone)).newPage();
    await scanned.goto(url + '?1#654321');
    await scanned.waitForSelector('#apps button');
    const sent = paired.slice(1).map(p => JSON.parse(p));
    assert.equal(sent[0].attempt, sent[1].attempt, 'a lost answer is asked for again, as the same attempt');
    assert.ok(sent[1].attempt.length >= 16);
    assert.deepEqual({ ...sent[1], attempt: 0 }, { code: '654321', name: 'iPhone', scan: true, attempt: 0 }, 'scanning adds the phone without typing');
    assert.ok(!scanned.url().includes('654321'), 'and the code leaves the address');
    await scanned.goto(url + '?1#654322');
    await scanned.waitForTimeout(500);
    assert.equal(paired.length, 3, 'an added phone is not added again');
    await scanned.context().close();
    const late = await (await browser.newContext(phone)).newPage();
    await late.goto(url + '?1#111111');
    await late.waitForFunction(() => document.querySelector('#said').textContent.includes('QR code has changed'));
    assert.ok(!await late.isVisible('#code'), 'scanning never asks for a code');
    await late.context().close();
    assert.ok(await tab.isVisible('#arrows') && await tab.isVisible('#pad') && await tab.isVisible('#ask'), 'arrows on Home too');
    assert.equal(await tab.textContent('#said'), 'This phone is added.');
    await tab.screenshot({ path: out + '/page-home.png' });
    const started = Date.now();
    for (const k of ['down', 'right', 'right', 'ok']) await key(k);
    await tab.waitForTimeout(100);
    assert.equal(pressed(), 'down right right ok', 'every tap leaves at once');
    assert.ok(Date.now() - started < 900, 'and does not wait for the reply to the one before');
    assert.deepEqual(log.filter(l => l.url === '/do/keys').map(l => JSON.parse(l.body).n), [1, 2, 3, 4]);
    await tab.waitForTimeout(500);
    log.length = 0;
    const right = await tab.locator('#arrows .right').boundingBox();
    await tab.mouse.move(right.x + 20, right.y + 20);
    await tab.mouse.down();
    await tab.waitForTimeout(850);
    await tab.mouse.up();
    const held = pressed().split(' ').length;
    assert.ok(held >= 2 && held <= 3, 'holding an arrow repeats it');
    await tab.waitForTimeout(600);
    assert.equal(pressed().split(' ').length, held, 'and letting go stops it');

    log.length = 0;
    await tab.click('#apps button:nth-child(3)');
    now.front = 'tv.JioHotstar';
    assert.equal(await tab.getAttribute('#words', 'placeholder'), 'Search JioHotstar', 'the choice shows at once');
    assert.equal(log[0].url, '/do/open/tv.JioHotstar');
    await tab.waitForTimeout(600);
    log.length = 0;
    delay = 50;
    const pad = await tab.locator('#pad').boundingBox();
    assert.ok(Math.abs(pad.width / pad.height - 16 / 9) < .02, 'the pad has the shape of the screen');
    await tab.mouse.move(pad.x + 60, pad.y + 60);
    await tab.mouse.down();
    await tab.mouse.move(pad.x + 100, pad.y + 60);
    await tab.mouse.move(pad.x + 165, pad.y + 62);
    await tab.mouse.up();
    await tab.waitForTimeout(300);
    assert.equal(pressed(), 'right right', 'without tiles a longer slide moves two steps and does not also press OK');
    log.length = 0;
    await tab.touchscreen.tap(pad.x + 30, pad.y + 30);
    await tab.waitForTimeout(300);
    assert.equal(pressed(), 'ok', 'a tap anywhere is OK');
    log.length = 0;
    await tab.keyboard.press('ArrowDown');
    await tab.waitForTimeout(200);
    assert.equal(pressed(), 'down', 'a computer keyboard works as the remote');
    for (const [width, height] of [[375, 560], [375, 667], [402, 780]]) {
      const small = await (await browser.newContext({ viewport: { width, height } })).newPage();
      await small.goto(url + '#key=testkey');
      await small.waitForSelector('#apps button');
      for (const step of ['find', 'video']) {
        const fits = await small.evaluate(() => {
          const bottom = document.querySelector('#remote').lastElementChild.getBoundingClientRect().bottom;
          return bottom <= innerHeight && document.querySelector('#arrows .up').offsetHeight >= 30;
        });
        assert.ok(fits, `${step} fits ${width} by ${height}`);
        if (height === 560) await small.screenshot({ path: out + `/page-small-${step}.png` });
        await small.click('#step');
      }
    }
    // From the Home Screen of a 874 high iPhone: an icon from before 0.23, and a new one below the 62 high status bar.
    for (const [icon, height, top, visible] of [['old', 874, 62, 812], ['new', 812, 0, 812]]) {
      const context = await browser.newContext({ viewport: { width: 402, height }, screen: { width: 402, height: 874 } });
      await context.addInitScript(() => Object.defineProperty(navigator, 'standalone', { value: true }));
      const app = await context.newPage();
      await (await context.newCDPSession(app)).send('Emulation.setSafeAreaInsetsOverride', { insets: { top, bottom: 34 } });
      await app.goto(url + '#key=testkey');
      await app.waitForSelector('#apps button');
      for (const step of ['find', 'video']) {
        const at = await app.evaluate(() => ({ title: document.querySelector('header').getBoundingClientRect().top,
          bottom: document.querySelector('#remote').lastElementChild.getBoundingClientRect().bottom,
          arrow: document.querySelector('#arrows .up').offsetHeight }));
        assert.equal(at.title, top + 6, `${icon} icon, title`);
        assert.ok(at.bottom <= visible - 34 && at.arrow >= 40, `${icon} icon, ${step} fits: ${JSON.stringify(at)}`);
        if (step === 'find') await app.screenshot({ path: out + `/page-icon-${icon}.png` });
        await app.click('#step');
      }
    }
    assert.ok(await tab.isVisible('#need'), 'says what is missing before anyone types');
    now.screen = true;
    // An app that shows its tiles: three in a row.
    Object.assign(now, { tiles: [[50, 400, 300, 700], [350, 400, 600, 700], [650, 400, 900, 700]], on: 0 });
    await key('up');
    await tab.waitForFunction(() => document.querySelectorAll('#tiles i').length === 3);
    assert.ok(!(await tab.isVisible('#need')));
    const lit = () => tab.evaluate(() => [...document.querySelectorAll('#tiles i')].findIndex(i => i.className === 'on'));
    await tab.waitForTimeout(700);
    await key('right');
    assert.equal(await lit(), 1, 'an arrow moves the mark before the projector answers');
    await tab.waitForTimeout(1200);
    assert.equal(await lit(), 0, 'and the projector has the last word');
    log.length = 0;
    const area = await tab.locator('#pad').boundingBox();
    await tab.mouse.move(area.x + area.width * .2, area.y + area.height * .5);
    await tab.mouse.down();
    await tab.mouse.move(area.x + area.width * .5, area.y + area.height * .5);
    await tab.mouse.move(area.x + area.width * .8, area.y + area.height * .5);
    assert.equal(await lit(), 2, 'at once');
    await tab.screenshot({ path: out + '/page-tiles.png' });
    await tab.mouse.up();
    await tab.mouse.click(area.x + 20, area.y + 20);
    await tab.waitForTimeout(500);
    const order = log.filter(l => l.url !== '/look').map(l => [l.url, JSON.parse(l.body).n]);
    assert.deepEqual(order.map(o => o[0]).join(' '), '/do/point /do/point /do/keys', 'places first, then OK');
    assert.ok(order[0][1] < order[1][1] && order[1][1] < order[2][1], 'numbered in order');
    const last = JSON.parse(log[1].body);
    assert.deepEqual([last.x, last.y], [775, 550]);
    log.length = 0;
    await tab.fill('#words', 'arijit singh');
    await tab.keyboard.press('Enter');
    await tab.waitForTimeout(200);
    assert.deepEqual(JSON.parse(log.find(l => l.url === '/do/search').body), { text: 'arijit singh', app: 'tv.JioHotstar' });
    now.media = 'playing';
    await tab.waitForSelector('#video', { state: 'visible' });
    assert.ok(!(await tab.isVisible('#ask')) && await tab.isVisible('#arrows'), 'video controls and arrows while it plays');
    await tab.waitForTimeout(5200);
    await tab.screenshot({ path: out + '/page-video.png' });
    await tab.click('#step');
    assert.ok(await tab.isVisible('#ask'), 'search can be called back');
    await tab.click('#step');
    log.length = 0;
    const bar = await tab.locator('#volume').boundingBox();
    await tab.mouse.click(bar.x + bar.width - 20, bar.y + 20);
    assert.ok(!log.some(l => l.url === '/do/volume'), 'a touch without a drag never changes the volume');
    await tab.mouse.move(bar.x + 100, bar.y + 20);
    await tab.mouse.down();
    await tab.mouse.move(bar.x + 100 + bar.width * 0.2, bar.y + 20, { steps: 5 });
    await tab.mouse.up();
    await tab.waitForTimeout(400);
    assert.equal(JSON.parse(log.filter(l => l.url === '/do/volume').pop().body).percent, 60, 'the last volume arrives');
    await tab.click('[data-do=play-pause]');
    await tab.waitForFunction(() => document.getElementById('said').textContent === 'Volume 6 of 15.');
    await key('home');
    Object.assign(now, { front: '', media: '', tiles: [], on: -1 });
    assert.ok(await tab.isVisible('#pad') && await tab.isVisible('#arrows'), 'Home keeps the arrows');
    await tab.click('#apps [data-action="settings"]');
    assert.ok(!(await tab.isVisible('#ask')) && await tab.isVisible('#pad'), 'no search outside streaming apps');
    await tab.click('#power');
    await tab.waitForTimeout(100);
    assert.equal(log[log.length - 1].url, '/do/power-menu', 'the power button only opens the menu');
    assert.ok(await tab.isVisible('#remote [data-key=ok]'), 'with the arrows at hand');
    await tab.click('#mac-open');
    await tab.waitForTimeout(200);
    await tab.screenshot({ path: out + '/page-mac.png' });
    await tab.click('#mac [data-close]');
    await tab.click('#wall-open');
    await tab.click('#photo-next');
    await tab.waitForFunction(() => document.getElementById('place').textContent.startsWith('Mount Example'));
    assert.ok(log.some(l => l.url === '/do/photo-next'));
    await tab.click('#wall [data-close]');
    await tab.click('#setup-open');
    await tab.click('#copy-description');
    assert.equal(await tab.textContent('#copied'), 'Copied the description.');
    await tab.click('#copy-link');
    assert.equal(await tab.textContent('#copied'), 'Copied your private link.');
    await tab.click('#icon');
    await tab.screenshot({ path: out + '/page-setup.png' });

    const fromIcon = await (await browser.newContext(phone)).newPage();
    await fromIcon.goto(tab.url());
    await fromIcon.waitForSelector('#apps button');
    assert.deepEqual(errors, []);
    console.log('Phone page OK');
  } catch (e) {
    console.error(e);
    process.exitCode = 1;
  } finally {
    await browser.close();
    server.close();
  }
});
