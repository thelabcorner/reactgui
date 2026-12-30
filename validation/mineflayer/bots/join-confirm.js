// Join-confirmed two-bot sequencing for the ReactGUI validation vehicle (scaffold task).
// Sequential: bot A joins -> spawn -> /rgx-ping -> chat round-trip observed -> quit;
// then bot B repeats. Prints OBSERVED lines only — no PASS claims (verdicts require
// server-side readback per implementation-status rule; this helper proves transport
// + join + chat round-trip, nothing more).
//
// Env: MC_HOST (127.0.0.1), MC_PORT (required), MC_VERSION (default 1.21.11 —
// primary column: 1.21.11 via ViaBackwards; secondary: 26.1 stock via ViaVersion).
const mineflayer = require('mineflayer');

const HOST = process.env.MC_HOST || '127.0.0.1';
const PORT = Number(process.env.MC_PORT);
const VERSION = process.env.MC_VERSION || '1.21.11';

if (!PORT) {
  console.error('BOT_ERROR MC_PORT is required');
  process.exit(2);
}

function runBot(username) {
  return new Promise((resolve, reject) => {
    const bot = mineflayer.createBot({
      host: HOST,
      port: PORT,
      username,
      version: VERSION,
      auth: 'offline',
    });
    const timer = setTimeout(() => {
      cleanup();
      reject(new Error(`timeout waiting for ${username} spawn/chat`));
    }, 90000);

    function cleanup() {
      clearTimeout(timer);
      try { bot.quit(); } catch (_) { /* already gone */ }
    }
    function onChat(jsonMsg) {
      const text = jsonMsg.toString();
      if (text.includes('pong')) {
        console.log(`OBSERVED join-confirmed bot=${username} version=${VERSION} chat="${text.trim()}"`);
        cleanup();
        resolve();
      }
    }
    bot.once('spawn', () => {
      console.log(`OBSERVED spawn bot=${username} version=${VERSION} pos=${bot.entity.position}`);
      bot.on('message', onChat);
      bot.on('chat', (_u, message) => { if (message.includes('pong')) onChat({ toString: () => message }); });
      bot.chat('/rgx-ping');
    });
    bot.once('error', (err) => { cleanup(); reject(err); });
    bot.once('kicked', (reason) => { cleanup(); reject(new Error(`kicked: ${reason}`)); });
    bot.once('end', (reason) => {
      if (reason && !String(reason).includes('socketClosed')) {
        // quit() after success also ends the socket; only reject if unresolved.
        // (Promise already resolved on pong; late rejects are ignored by JS.)
        reject(new Error(`ended: ${reason}`));
      }
    });
  });
}

(async () => {
  try {
    await runBot('RgXBotA');
    await runBot('RgXBotB');
    console.log('OBSERVED both bots completed join-confirmed sequence');
    process.exit(0);
  } catch (err) {
    console.error(`BOT_ERROR ${err && err.message ? err.message : err}`);
    process.exit(2);
  }
})();
