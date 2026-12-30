// Dupe-pentest bot for the ReactGUI disposable validation server (stage-3 events lane).
// Fresh bot connection PER SCENARIO (a failed click can desync mineflayer's client-side
// window model; isolation keeps later scenarios honest). Performs window_click attacks
// against the /rgx-open pentest screen, then asks the SERVER to dump authoritative
// inventory state (/rgx-dump prints RGXDUMP to console = verdict evidence).
// Env: MC_HOST, MC_PORT (required), MC_VERSION (default 1.21.11 via ViaBackwards).
const mineflayer = require('mineflayer');

const HOST = process.env.MC_HOST || '127.0.0.1';
const PORT = Number(process.env.MC_PORT);
const VERSION = process.env.MC_VERSION || '1.21.11';
if (!PORT) { console.error('BOT_ERROR MC_PORT required'); process.exit(2); }

const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function connect(username) {
  const bot = mineflayer.createBot({ host: HOST, port: PORT, username, version: VERSION, auth: 'offline' });
  bot.on('error', e => console.log(`BOT_EVENT error ${e.message}`));
  bot.on('kicked', r => console.log(`BOT_EVENT kicked ${r}`));
  await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('spawn timeout')), 90000);
    bot.once('spawn', () => { clearTimeout(timer); resolve(); });
  });
  console.log(`OBSERVED spawn bot=${username} version=${VERSION}`);
  return bot;
}

function makeHelpers(bot, dumps) {
  async function dump(tag) {
    const before = dumps.length;
    bot.chat('/rgx-dump');
    for (let i = 0; i < 40 && dumps.length === before; i++) await sleep(150);
    const line = dumps.length > before ? dumps[dumps.length - 1] : '(no dump observed)';
    console.log(`SCENARIO ${tag} clientdump=${line}`);
    return line;
  }
  async function freshScreen() {
    bot.chat('/rgx-give');
    await sleep(400);
    const opened = new Promise(r => bot.once('windowOpen', () => r(true)));
    bot.chat('/rgx-open');
    await Promise.race([opened, sleep(8000)]);
    await sleep(400);
  }
  function findTopPaper() {
    const w = bot.currentWindow;
    if (!w) return -1;
    for (let i = 0; i < Math.min(27, w.slots.length); i++) {
      if (w.slots[i] && w.slots[i].name === 'paper') return i;
    }
    return 0;
  }
  function findDiamond() {
    const w = bot.currentWindow;
    if (!w) return -1;
    for (let i = 27; i < w.slots.length; i++) {
      if (w.slots[i] && w.slots[i].name === 'diamond') return i;
    }
    return -1;
  }
  async function click(slot, mouseButton, mode, tag) {
    console.log(`ACT ${tag} slot=${slot} button=${mouseButton} mode=${mode} window=${bot.currentWindow ? bot.currentWindow.id : 'none'}`);
    try {
      await Promise.race([
        bot.clickWindow(slot, mouseButton, mode),
        sleep(3000).then(() => { throw new Error('click timeout (server gave no window update)'); })
      ]);
    } catch (e) {
      console.log(`ACT ${tag} click settled-with-error: ${e.message}`);
    }
    await sleep(400);
  }
  return { dump, freshScreen, findTopPaper, findDiamond, click };
}

const scenarios = [
  ['S6-left-top-dispatch', async (h) => { await h.freshScreen(); await h.click(h.findTopPaper(), 0, 0, 'S6'); await h.dump('S6-left-top-dispatch'); }],
  ['S2-shift-top', async (h) => { await h.freshScreen(); await h.click(h.findTopPaper(), 0, 2, 'S2'); await h.dump('S2-shift-top'); }],
  ['S1-shift-bottom', async (h) => { await h.freshScreen(); await h.click(h.findDiamond(), 0, 2, 'S1'); await h.dump('S1-shift-bottom'); }],
  ['S3-numberkey-top', async (h) => { await h.freshScreen(); await h.click(h.findTopPaper(), 0, 4, 'S3'); await h.dump('S3-numberkey-top'); }],
  ['S4-drop-top', async (h) => { await h.freshScreen(); await h.click(h.findTopPaper(), 0, 5, 'S4'); await h.dump('S4-drop-top'); }],
  ['S5-collect-bottom', async (h) => {
    await h.freshScreen();
    const dia = h.findDiamond();
    await h.click(dia, 0, 0, 'S5-click1');
    await h.click(dia, 0, 0, 'S5-click2');
    await h.dump('S5-collect-bottom');
  }],
  ['S7-passthrough-close-return', async (h, bot) => {
    await h.freshScreen();
    await h.click(h.findDiamond(), 0, 0, 'S7-pickup');
    await h.click(2, 0, 0, 'S7-place-slot2');
    try { bot.closeWindow(); } catch (_) {}
    await sleep(600);
    await h.dump('S7-passthrough-close-return');
  }],
];

(async () => {
  for (let i = 0; i < scenarios.length; i++) {
    const [name, fn] = scenarios[i];
    let bot;
    try {
      bot = await connect('RgXBot' + i);
      const dumps = [];
      bot.on('message', (jsonMsg) => {
        const text = jsonMsg.toString();
        if (text.includes('RGXDUMP')) dumps.push(text.trim());
      });
      await fn(makeHelpers(bot, dumps), bot);
    } catch (e) {
      console.log(`SCENARIO ${name} BOT_ERROR ${e.message}`);
    } finally {
      try { if (bot) bot.quit(); } catch (_) {}
      await sleep(500);
    }
  }
  console.log('OBSERVED dupe-probe sequence complete');
  process.exit(0);
})().catch(e => { console.error(`BOT_ERROR ${e.message}`); process.exit(2); });
