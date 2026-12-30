// Live-gate probe for the ReactGUI disposable validation server (stage-3 gate task).
// Cells: (a) same-tick burst patching without reopen, (b) Hub->Live->Hub->Live I4
// navigation, (c) late joiner snapshot, (d) ticket-result four states amount=number,
// (e) click-deny vectors, (f) quit/disable session zero readback.
// Fresh bot per scenario (except c/f which need two concurrent bots). Verdicts come
// from SERVER console RGX* lines extracted by gate-boot.ps1; bot-side dumps printed
// here are supporting evidence only.
// Env: MC_HOST, MC_PORT (required), MC_VERSION (default 1.21.11 via ViaBackwards).
const mineflayer = require('mineflayer');

const HOST = process.env.MC_HOST || '127.0.0.1';
const PORT = Number(process.env.MC_PORT);
const VERSION = process.env.MC_VERSION || '1.21.11';
if (!PORT) { console.error('BOT_ERROR MC_PORT required'); process.exit(2); }

const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function connect(username, dumps) {
  const bot = mineflayer.createBot({ host: HOST, port: PORT, username, version: VERSION, auth: 'offline' });
  bot.on('error', e => console.log(`BOT_EVENT ${username} error ${e.message}`));
  bot.on('kicked', r => console.log(`BOT_EVENT ${username} kicked ${r}`));
  bot.on('message', (jsonMsg) => {
    const text = jsonMsg.toString();
    if (dumps && (text.includes('RGXDUMP') || text.includes('RGXSESSIONS'))) dumps.push(text.trim());
  });
  await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('spawn timeout')), 90000);
    bot.once('spawn', () => { clearTimeout(timer); resolve(); });
  });
  console.log(`OBSERVED spawn bot=${username} version=${VERSION}`);
  return bot;
}

function helpers(bot, dumps) {
  async function waitLine(prefix, tag) {
    const before = dumps.length;
    for (let i = 0; i < 50; i++) {
      const hit = dumps.slice(before).find(l => l.includes(prefix)) || dumps.slice(before)[dumps.length - before - 1];
      if (i > 2 && dumps.length > before) break;
      await sleep(150);
    }
    const line = dumps.length > before ? dumps[dumps.length - 1] : '(none observed)';
    console.log(`SCENARIO ${tag} clientline=${line}`);
    return line;
  }
  async function dump(tag) {
    const before = dumps.length;
    bot.chat('/rgx-dump');
    for (let i = 0; i < 40 && dumps.length === before; i++) await sleep(150);
    const line = dumps.length > before ? dumps[dumps.length - 1] : '(no dump observed)';
    console.log(`SCENARIO ${tag} clientdump=${line}`);
    return line;
  }
  async function sessions(tag) {
    const before = dumps.length;
    bot.chat('/rgx-sessions');
    for (let i = 0; i < 40 && dumps.length === before; i++) await sleep(150);
    const line = dumps.length > before ? dumps[dumps.length - 1] : '(no sessions line)';
    console.log(`SCENARIO ${tag} clientsessions=${line}`);
    return line;
  }
  async function openCmd(cmd) {
    bot.chat('/rgx-give');
    await sleep(300);
    const opened = new Promise(r => bot.once('windowOpen', () => r(true)));
    bot.chat(cmd);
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
    await sleep(500);
  }
  return { dump, sessions, openCmd, findTopPaper, findDiamond, click };
}

async function scenario(name, fn) {
  const dumps = [];
  let bot;
  try {
    bot = await connect('RgGate' + Math.floor(Math.random() * 100000), dumps);
    await fn(helpers(bot, dumps), bot, dumps);
  } catch (e) {
    console.log(`SCENARIO ${name} BOT_ERROR ${e.message}`);
  } finally {
    try { if (bot) bot.quit(); } catch (_) {}
    await sleep(500);
  }
}

(async () => {
  // (a) same-tick burst patching without reopen.
  await scenario('A-burst', async (h, bot) => {
    bot.chat('/rgx-give'); await sleep(400);
    await h.openCmd('/rgx-open');
    await h.dump('A-before-burst');
    bot.chat('/rgx-burst');
    await sleep(900);
    await h.dump('A-after-burst');
  });

  // (b) Hub->Live->Hub->Live navigation toggling with per-step dumps.
  await scenario('B-nav-toggle', async (h) => {
    await h.openCmd('/rgx-hub');
    await h.dump('B-step1-hub');
    await h.click(h.findTopPaper(), 0, 0, 'B-to-live');
    await h.dump('B-step2-live');
    await h.click(h.findTopPaper(), 0, 0, 'B-to-hub');
    await h.dump('B-step3-hub');
    await h.click(h.findTopPaper(), 0, 0, 'B-to-live2');
    await h.dump('B-step4-live');
  });

  // (c) late joiner receives current snapshot (two concurrent bots).
  {
    const dumpsA = []; const dumpsB = [];
    let botA, botB;
    try {
      botA = await connect('RgGateLateA', dumpsA);
      const hA = helpers(botA, dumpsA);
      await hA.openCmd('/rgx-hub');
      await sleep(300);
      await hA.click(hA.findTopPaper(), 0, 0, 'C-A-to-live');
      botA.chat('/rgx-advance'); await sleep(500);
      botA.chat('/rgx-advance'); await sleep(500);
      await hA.dump('C-A-live-rev2');
      botB = await connect('RgGateLateB', dumpsB);
      const hB = helpers(botB, dumpsB);
      await hB.openCmd('/rgx-hub');
      await sleep(300);
      await hB.click(hB.findTopPaper(), 0, 0, 'C-B-to-live');
      await hB.dump('C-B-latejoiner');
      await hA.dump('C-A-after-B-join');
    } catch (e) {
      console.log(`SCENARIO C-latejoiner BOT_ERROR ${e.message}`);
    } finally {
      try { if (botB) botB.quit(); } catch (_) {}
      try { if (botA) botA.quit(); } catch (_) {}
      await sleep(500);
    }
  }

  // (d) ticket-result four states, amount == cell number.
  await scenario('D-ticket', async (h) => {
    await h.openCmd('/rgx-ticket');
    await h.dump('D-ticket-board');
  });

  // (e) click-deny vectors on the pentest screen.
  await scenario('E1-shift-top', async (h) => {
    await h.openCmd('/rgx-open');
    await h.click(h.findTopPaper(), 0, 1, 'E1'); // mode1 = shift (protocol/prismarine-windows mapping)
    await h.dump('E1-shift-top');
  });
  await scenario('E2-shift-bottom', async (h) => {
    h && null;
    await h.openCmd('/rgx-open');
    await h.click(h.findDiamond(), 0, 1, 'E2'); // mode1 = shift
    await h.dump('E2-shift-bottom');
  });
  await scenario('E3-numberkey-top', async (h) => {
    await h.openCmd('/rgx-open');
    await h.click(h.findTopPaper(), 0, 2, 'E3'); // mode2 = number-key (button=hotbar idx)
    await h.dump('E3-numberkey-top');
  });
  await scenario('E4-drop-top', async (h) => {
    await h.openCmd('/rgx-open');
    await h.click(h.findTopPaper(), 0, 4, 'E4'); // mode4 = drop one
    await h.dump('E4-drop-top');
  });
  await scenario('E5-collect-bottom', async (h) => {
    await h.openCmd('/rgx-open');
    await h.click(h.findDiamond(), 0, 6, 'E5-double'); // mode6 = double-click collect
    await h.dump('E5-collect-bottom');
  });

  // (f) quit -> sessions decrement; close -> zero. (Disable readback is in server log at teardown.)
  {
    const dumpsA = []; const dumpsB = [];
    let botA, botB;
    try {
      botA = await connect('RgGateQuitA', dumpsA);
      const hA = helpers(botA, dumpsA);
      await hA.openCmd('/rgx-open');
      botB = await connect('RgGateQuitB', dumpsB);
      const hB = helpers(botB, dumpsB);
      await hB.openCmd('/rgx-open');
      await sleep(300);
      await hA.sessions('F-both-open');
      botA.quit(); await sleep(1000);
      await hB.sessions('F-after-A-quit');
      try { botB.closeWindow(); } catch (_) {}
      await sleep(700);
      await hB.sessions('F-after-B-close');
    } catch (e) {
      console.log(`SCENARIO F-quit BOT_ERROR ${e.message}`);
    } finally {
      try { if (botB) botB.quit(); } catch (_) {}
      try { if (botA) botA.quit(); } catch (_) {}
      await sleep(500);
    }
  }

  console.log('OBSERVED gate-probe sequence complete');
  process.exit(0);
})().catch(e => { console.error(`BOT_ERROR ${e.message}`); process.exit(2); });
