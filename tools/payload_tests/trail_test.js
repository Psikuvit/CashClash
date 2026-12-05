// Two bots play a payload round; counts the defense trail particles each one is sent during the
// defenders' setup time and after the attackers are released.
const mineflayer = require('mineflayer');
const { execFileSync } = require('child_process');
const path = require('path');

const RCON = path.join(__dirname, 'rcon.py');
const rcon = (...cmds) => execFileSync('python', [RCON, ...cmds]).toString().trim();
const sleep = ms => new Promise(r => setTimeout(r, ms));

// Each bot goes by its own chat: the release message reaches one bot a little before the other
const phase = {};
const counts = {};

function onTrail(p) {
  const x = Number(p.x), y = Number(p.y), z = Number(p.z);
  return x >= 6 && x <= 13 && z >= 15 && z <= 21 && y >= -60 && y <= -59.5;
}

function join(name) {
  return new Promise(resolve => {
    const bot = mineflayer.createBot({ host: '127.0.0.1', port: 25572, username: name, auth: 'offline' });
    counts[name] = { waiting: 0, setup: 0, released: 0, any: 0 };
    phase[name] = 'waiting';
    bot._client.on('world_particles', p => {
      counts[name].any++;
      if (onTrail(p)) counts[name][phase[name]]++;
    });
    bot.on('messagestr', m => {
      if (m.includes('to set up before')) phase[name] = 'setup';
      if (m.includes('have been released')) phase[name] = 'released';
    });
    bot.once('spawn', () => resolve(bot));
  });
}

(async () => {
  const a = await join('BotA');
  await sleep(5000);
  const b = await join('BotB');
  await sleep(4000);
  a.chat('/cc join');
  await sleep(1000);
  b.chat('/cc join');
  const start = Date.now();
  while (Object.values(phase).some(p => p !== 'released') && Date.now() - start < 200000) await sleep(500);
  await sleep(4000);
  for (const n of ['BotA', 'BotB']) {
    console.log(n, JSON.stringify(counts[n]), rcon(`execute as ${n} run data get entity ${n} Pos`).slice(-40));
  }
  process.exit(0);
})();
